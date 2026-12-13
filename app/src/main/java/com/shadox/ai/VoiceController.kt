package com.shadox.ai

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Owns the whole voice loop: SpeechRecognizer -> Gemini -> TextToSpeech.
 * All public methods must be called on the main thread.
 */
class VoiceController(context: Context) {

    enum class State { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

    var state by mutableStateOf(State.IDLE)
        private set
    var level by mutableFloatStateOf(0f)
        private set

    /** Short, human-readable status shown under the orb only when something needs saying. */
    var notice by mutableStateOf("")
        private set
    private var noticeToken = 0

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool()
    private val player = SpeechPlayer(app, main) { level = it }
    private var greeted = false

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null

    private val history = ArrayList<Pair<String, String>>()
    private var turn = 0
    private var lastUtterance = ""

    init {
        SecureKeyStore.purgeLegacy(app)
        tts = TextToSpeech(app) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) {
                    configureVoice()
                    ttsReady = true
                }
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                main.post {
                    if (utteranceId != null && utteranceId.startsWith("r$turn-") && state == State.THINKING) {
                        state = State.SPEAKING
                    }
                }
            }

            override fun onDone(utteranceId: String?) = finished(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId)

            override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId)
        })
    }

    private fun finished(id: String?) {
        main.post {
            if (id != null && id == lastUtterance &&
                (state == State.SPEAKING || state == State.ERROR || state == State.THINKING)
            ) {
                state = State.IDLE
            }
        }
    }

    // ---------------------------------------------------------------- tap handling

    /** One tap on the orb. Behaviour depends on what the assistant is doing right now. */
    fun onOrbTap() {
        when (state) {
            State.IDLE, State.ERROR -> startListening()
            State.LISTENING -> recognizer?.stopListening() // submit what was heard so far
            State.THINKING -> cancelAll()
            State.SPEAKING -> { // interrupt, then listen straight away
                silence()
                startListening()
            }
        }
    }

    /** Called when the app leaves the foreground: stop the mic and the voice. */
    fun cancelAll() {
        turn++
        destroyRecognizer()
        silence()
        level = 0f
        state = State.IDLE
    }

    fun release() {
        cancelAll()
        tts?.shutdown()
        tts = null
        worker.shutdownNow()
    }

    private fun silence() {
        lastUtterance = ""
        tts?.stop()
        player.stop()
    }

    // ---------------------------------------------------------------- listening

    private var retriesLeft = 0
    private var readyFired = false
    private var useLanguageHint = true
    private var useDefaultService = false

    private fun showNotice(msg: String) {
        notice = msg
        val t = ++noticeToken
        main.postDelayed({ if (t == noticeToken) notice = "" }, 7000)
    }

    /** The Google speech service, if installed. Vendor default services are often the broken part. */
    private fun googleService(): ComponentName? {
        return try {
            app.packageManager
                .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                .firstOrNull { it.serviceInfo.packageName == "com.google.android.googlequicksearchbox" }
                ?.let { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
        } catch (e: Exception) {
            null
        }
    }

    private fun startListening(fresh: Boolean = true) {
        if (fresh) {
            retriesLeft = 2
            useLanguageHint = true
            useDefaultService = false
            notice = ""
        }
        val anyService = try {
            app.packageManager
                .queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).isNotEmpty()
        } catch (e: Exception) {
            true
        }
        if (!anyService && !SpeechRecognizer.isRecognitionAvailable(app)) {
            fail("No speech recognition service found. Install or enable the Google app, or Speech Services by Google.")
            return
        }
        turn++
        destroyRecognizer()
        val comp = if (useDefaultService) null else googleService()
        val rec = try {
            if (comp != null) SpeechRecognizer.createSpeechRecognizer(app, comp)
            else SpeechRecognizer.createSpeechRecognizer(app)
        } catch (e: Exception) {
            null
        }
        if (rec == null) {
            fail("Speech recognition could not start. Make sure the Google app is installed and enabled.")
            return
        }
        rec.setRecognitionListener(listener)
        recognizer = rec
        val lang = VoiceConfig.language(app)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (useLanguageHint && lang != "auto") putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
        }
        level = 0f
        readyFired = false
        state = State.LISTENING
        val myListen = turn
        Diag.log("recognition started service=${if (comp != null) "google" else "default"} lang=${if (useLanguageHint) lang else "auto"} try=${3 - retriesLeft}")
        // Watchdog: some phones never call back at all when the speech service cannot bind.
        main.postDelayed({
            if (myListen == turn && state == State.LISTENING && !readyFired) {
                Diag.log("recognizer gave no response within 5s")
                handleRecognizerError(SpeechRecognizer.ERROR_CLIENT)
            }
        }, 5000)
        try {
            rec.startListening(intent)
        } catch (e: Exception) {
            Log.w("SHADOX", "startListening threw ${e.javaClass.simpleName}")
            handleRecognizerError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    private fun errorName(code: Int): String = when (code) {
        1 -> "NETWORK_TIMEOUT"; 2 -> "NETWORK"; 3 -> "AUDIO"; 4 -> "SERVER"; 5 -> "CLIENT"
        6 -> "SPEECH_TIMEOUT"; 7 -> "NO_MATCH"; 8 -> "RECOGNIZER_BUSY"; 9 -> "INSUFFICIENT_PERMISSIONS"
        10 -> "TOO_MANY_REQUESTS"; 11 -> "SERVER_DISCONNECTED"; 12 -> "LANGUAGE_NOT_SUPPORTED"
        13 -> "LANGUAGE_UNAVAILABLE"; 14 -> "CANNOT_CHECK_SUPPORT"; else -> "UNKNOWN"
    }

    private fun handleRecognizerError(error: Int) {
        level = 0f
        Diag.log("recognition error $error ${errorName(error)}")
        val tag = " (error $error)"
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                state = State.IDLE
                showNotice("I didn't catch that. Tap and try again.")
            }
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> {
                if (useLanguageHint && VoiceConfig.language(app) != "auto") {
                    useLanguageHint = false // retry with the phone's own language
                    retry(0L)
                } else {
                    fail("That speech language isn't available. Open the Google app > Settings > Voice and download it$tag")
                }
            }
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                fail("I need microphone permission. Allow it in Android Settings > Apps > SHADOX AI > Permissions$tag")
            SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
            SpeechRecognizer.ERROR_SERVER -> {
                if (retriesLeft > 0) {
                    retriesLeft--
                    if (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED) {
                        useDefaultService = true // the Google service failed to bind: try the system default
                    }
                    retry(450L)
                } else {
                    fail(
                        when (error) {
                            SpeechRecognizer.ERROR_AUDIO ->
                                "I can't use the microphone. Another app or a Bluetooth device may be using it$tag"
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                                "The speech recognizer is busy. Please try again in a moment$tag"
                            SpeechRecognizer.ERROR_CLIENT ->
                                "Speech recognition could not start. Check the Google app is installed and enabled$tag"
                            else -> "Google's speech service had a problem. Please try again$tag"
                        }
                    )
                }
            }
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                fail("I can't reach Google's speech service. Check your internet connection$tag")
            else -> fail("Speech recognition failed$tag")
        }
    }

    private fun retry(delayMs: Long) {
        val t = turn
        destroyRecognizer()
        main.postDelayed({
            if (t == turn && state == State.LISTENING) startListening(false)
        }, delayMs)
    }

    private fun destroyRecognizer() {
        recognizer?.let {
            try {
                it.setRecognitionListener(null)
                it.cancel()
                it.destroy()
            } catch (e: Exception) {
                // ignore
            }
        }
        recognizer = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            readyFired = true
            Diag.log("microphone ready - speak now")
        }

        override fun onBeginningOfSpeech() {
            Diag.log("speech detected")
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            Diag.log("end of speech, waiting for text")
            val t = turn
            main.postDelayed({
                if (t == turn && state == State.LISTENING) {
                    Diag.log("no text 10s after speech ended")
                    handleRecognizerError(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                }
            }, 10000)
        }
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onRmsChanged(rmsdB: Float) {
            // rmsdB is roughly -2 .. 10
            level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }

        override fun onResults(results: Bundle?) {
            level = 0f
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim()
            if (text.isNullOrEmpty()) {
                Diag.log("recognition returned empty text")
                state = State.IDLE
            } else {
                Diag.log("recognized text received chars=${text.length}")
                ask(text)
            }
        }

        override fun onError(error: Int) = handleRecognizerError(error)
    }

    // ---------------------------------------------------------------- thinking

    private fun ask(text: String) {
        val key = SecureKeyStore.load(app, SecureKeyStore.Slot.GEMINI)
        if (key == null) {
            fail("I need a Gemini key. Run setup dot S H in Termux, then try again.")
            return
        }
        state = State.THINKING
        Diag.log("sending text to gemini")
        val my = ++turn
        history.add("user" to text)
        while (history.size > 20) history.removeAt(0)
        val snapshot = ArrayList(history)

        worker.execute {
            try {
                val reply = GeminiClient.ask(key, snapshot)
                main.post {
                    if (my == turn) {
                        history.add("model" to reply)
                        speak(reply, my)
                    }
                }
            } catch (e: GeminiClient.GeminiException) {
                main.post {
                    if (my == turn) {
                        dropLastUserMessage()
                        fail(e.spoken)
                    }
                }
            } catch (e: Exception) {
                main.post {
                    if (my == turn) {
                        dropLastUserMessage()
                        fail("Something went wrong. Please try again.")
                    }
                }
            }
        }
    }

    private fun dropLastUserMessage() {
        if (history.isNotEmpty() && history[history.size - 1].first == "user") {
            history.removeAt(history.size - 1)
        }
    }

    // ---------------------------------------------------------------- speaking

    /** Gemini voice (dark custom voice) - or the phone's own voice if that fails. */
    private fun speak(raw: String, my: Int) {
        val clean = raw.replace(Regex("[*#`_~>]+"), "").replace(Regex("\\s+"), " ").trim()
        val sentences = splitSentences(clean)
        if (sentences.isEmpty()) {
            state = State.IDLE
            return
        }
        val key = SecureKeyStore.load(app, SecureKeyStore.Slot.GEMINI)
        if (key == null) {
            speakAndroid(sentences, my)
            return
        }
        player.speak(chunk(sentences), key, VoiceConfig.STYLE, null, object : SpeechPlayer.Listener {
            override fun onFirstAudio() {
                if (my == turn && state == State.THINKING) state = State.SPEAKING
            }

            override fun onFinished() {
                if (my == turn && (state == State.SPEAKING || state == State.THINKING)) state = State.IDLE
            }

            override fun onFailed(error: GeminiTtsClient.TtsException, startedSpeaking: Boolean) {
                if (my != turn) return
                // Never lose the answer: show the voice problem, and still speak with the phone's voice.
                showNotice(error.spoken)
                if (startedSpeaking) state = State.IDLE else speakAndroid(sentences, my)
            }
        })
    }

    /** Groups sentences into few requests (each Gemini TTS call counts against rate limits). */
    private fun chunk(sentences: List<String>): List<String> {
        val out = ArrayList<String>()
        val buf = StringBuilder()
        for (s in sentences) {
            if (buf.isNotEmpty() && buf.length + s.length > 320) {
                out.add(buf.toString().trim())
                buf.setLength(0)
            }
            buf.append(s).append(' ')
        }
        if (buf.isNotBlank()) out.add(buf.toString().trim())
        return out
    }

    // ---------------------------------------------------------------- greeting

    fun greetingEnabled(): Boolean = VoiceConfig.greetingEnabled(app)
    fun setGreetingEnabled(on: Boolean) = VoiceConfig.setGreetingEnabled(app, on)

    /** Speaks the entertainment greeting once per activation (each time the app comes to the front). */
    fun greetIfNeeded() {
        if (greeted || !VoiceConfig.greetingEnabled(app) || state != State.IDLE) return
        val key = SecureKeyStore.load(app, SecureKeyStore.Slot.GEMINI) ?: return
        greeted = true
        val my = ++turn
        state = State.THINKING
        Diag.log("greeting started")
        player.speak(listOf(VoiceConfig.GREETING_TEXT), key, VoiceConfig.STYLE, "greeting_v1", object : SpeechPlayer.Listener {
            override fun onFirstAudio() {
                if (my == turn && state == State.THINKING) state = State.SPEAKING
            }

            override fun onFinished() {
                if (my == turn && (state == State.SPEAKING || state == State.THINKING)) state = State.IDLE
            }

            override fun onFailed(error: GeminiTtsClient.TtsException, startedSpeaking: Boolean) {
                if (my != turn) return
                showNotice(error.spoken)
                state = State.IDLE
            }
        })
    }

    /** The app left the foreground: the next time it opens counts as a new activation. */
    fun endSession() {
        greeted = false
        cancelAll()
    }

    private fun speakAndroid(sentences: List<String>, my: Int) {
        val t = tts
        if (t == null || !ttsReady) {
            state = State.IDLE
            return
        }
        // Remember the last id first so a very quick onDone cannot be missed.
        lastUtterance = "r$my-${sentences.size - 1}"
        sentences.forEachIndexed { i, s ->
            t.speak(s, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "r$my-$i")
        }
    }

    private fun splitSentences(text: String): List<String> {
        val out = ArrayList<String>()
        val buf = StringBuilder()
        for (ch in text) {
            buf.append(ch)
            if (ch == '.' || ch == '!' || ch == '?') {
                val s = buf.toString().trim()
                // keep short abbreviations such as "Dr." or "e.g." attached to the next sentence
                if (s.length > 12 || ch != '.') {
                    out.add(s)
                    buf.setLength(0)
                }
            }
        }
        val rest = buf.toString().trim()
        if (rest.isNotEmpty()) out.add(rest)
        return out.filter { it.isNotBlank() }
    }

    /** Show the error state; speak the message, then settle back to idle. */
    private fun fail(message: String) {
        val my = ++turn
        destroyRecognizer()
        showNotice(message)
        state = State.ERROR
        val t = tts
        if (t != null && ttsReady) {
            lastUtterance = "e$my"
            t.speak(message, TextToSpeech.QUEUE_FLUSH, null, "e$my")
        }
        main.postDelayed({
            if (my == turn && state == State.ERROR) state = State.IDLE
        }, 6000)
    }

    // ---------------------------------------------------------------- diagnostics

    fun announceBuild() {
        val v = try {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName
        } catch (e: Exception) {
            "?"
        }
        Diag.log("SHADOX build $v")
        showNotice("build $v")
    }

    /** Tests each stage in order and stops at the first failure. Results appear in the panel. */
    fun runSelfTest() {
        cancelAll()
        Diag.log("--- self-test ---")
        val mic = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        Diag.log("1 microphone permission: ${if (mic) "granted" else "MISSING"}")
        if (!mic) return
        val pkgs = try {
            app.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                .map { it.serviceInfo.packageName }
        } catch (e: Exception) {
            emptyList()
        }
        val avail = SpeechRecognizer.isRecognitionAvailable(app)
        Diag.log("2 recognition services: ${if (pkgs.isEmpty()) "NONE" else pkgs.joinToString()} available=$avail")
        if (pkgs.isEmpty() && !avail) return
        val gKey = SecureKeyStore.load(app, SecureKeyStore.Slot.GEMINI)
        if (gKey == null) {
            Diag.log("3 gemini: no key saved - run bash setup.sh")
            return
        }
        worker.execute {
            try {
                val r = GeminiClient.ask(gKey, listOf("user" to "Reply with the single word OK."))
                Diag.log("3 gemini OK (${r.length} chars)")
            } catch (e: GeminiClient.GeminiException) {
                Diag.log("3 gemini FAILED ${e.kind}")
                return@execute
            } catch (e: Exception) {
                Diag.log("3 gemini FAILED ${e.javaClass.simpleName}")
                return@execute
            }
            main.post {
                Diag.log("4 gemini voice request")
                player.speak(
                    listOf("Systems online."), gKey, VoiceConfig.STYLE, null,
                    object : SpeechPlayer.Listener {
                        override fun onFirstAudio() { Diag.log("5 audio playing - did you hear it?") }
                        override fun onFinished() { Diag.log("6 now tap the orb and speak a sentence") }
                        override fun onFailed(error: GeminiTtsClient.TtsException, startedSpeaking: Boolean) {
                            Diag.log("4 gemini voice FAILED ${error.kind}")
                        }
                    }
                )
            }
        }
    }

    // ---------------------------------------------------------------- voice choice

    private fun configureVoice() {
        val t = tts ?: return
        var r = t.setLanguage(Locale.UK)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            r = t.setLanguage(Locale.US)
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                t.setLanguage(Locale.getDefault())
            }
        }
        t.setPitch(0.6f)           // deeper
        t.setSpeechRate(0.95f)     // slightly measured
        try {
            val lang = t.voice?.locale?.language ?: "en"
            val best = t.voices
                ?.filter { it.locale.language == lang }
                ?.maxByOrNull { score(it) }
            if (best != null && score(best) > 0) t.voice = best
        } catch (e: Exception) {
            // keep the engine's default voice
        }
    }

    /** Heuristic: prefer male, British, installed voices. Engines rarely label gender reliably. */
    private fun score(v: Voice): Int {
        val n = v.name.lowercase(Locale.ROOT)
        var s = 1
        if (n.contains("female")) s -= 100
        if (n.contains("male") && !n.contains("female")) s += 60
        // Google TTS male codenames (en-GB: gbd, rjs; en-US: iom, tpd, iol)
        if (Regex("-(gbd|rjs|iom|tpd|iol)\\b").containsMatchIn(n) || Regex("-x-(gbd|rjs|iom|tpd|iol)").containsMatchIn(n)) s += 50
        if (v.locale.country.equals("GB", ignoreCase = true)) s += 20
        if (v.locale.country.equals("US", ignoreCase = true)) s += 5
        if (v.features?.contains("notInstalled") == true) s -= 40
        return s
    }
}
