package com.shadox.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.os.Handler
import java.io.File
import kotlin.math.sqrt

/**
 * Speaks text with Gemini TTS. Chunks are fetched one after another on a background thread
 * while earlier ones already play. Everything that touches state runs on the main thread.
 * stop() cancels instantly. The deep voice gets an extra on-device pitch drop (tempo unchanged).
 */
class SpeechPlayer(
    private val context: Context,
    private val main: Handler,
    private val onLevel: (Float) -> Unit
) {
    interface Listener {
        fun onFirstAudio()
        fun onFinished()
        fun onFailed(error: GeminiTtsClient.TtsException, startedSpeaking: Boolean)
    }

    private class Item(val file: File, val keep: Boolean, val pitch: Float)

    private class Session {
        @Volatile var cancelled = false
        val ready = ArrayDeque<Item>()
        var producerDone = false
        var playing = false
        var started = false
    }

    private var session: Session? = null
    private var player: MediaPlayer? = null
    private var visualizer: Visualizer? = null

    /**
     * [cacheName]: if given, the first chunk is stored on the phone and reused next time
     * (used for the greeting so it costs one API call, ever).
     */
    fun speak(
        texts: List<String>,
        apiKey: String,
        style: String?,
        cacheName: String?,
        listener: Listener
    ) {
        stop()
        val s = Session()
        session = s

        Thread {
            try {
                var voice = GeminiTtsClient.resolveVoice(context, apiKey)
                for ((i, text) in texts.withIndex()) {
                    if (s.cancelled) return@Thread
                    val cacheFile = if (cacheName != null && i == 0) {
                        File(context.filesDir, "${cacheName}_${voice.hashCode()}.wav")
                    } else {
                        null
                    }
                    val item: Item
                    if (cacheFile != null && cacheFile.length() > 1000) {
                        Diag.log("using cached audio")
                        item = Item(cacheFile, true, VoiceConfig.pitchFor(voice))
                    } else {
                        val wav = try {
                            GeminiTtsClient.synthesize(apiKey, voice, text, style)
                        } catch (e: GeminiTtsClient.TtsException) {
                            if (e.kind == GeminiTtsClient.Kind.MODEL && voice.startsWith("voice_")) {
                                // the custom voice is gone or unusable: forget it and use the prebuilt one
                                VoiceConfig.clearDesigned(context)
                                voice = VoiceConfig.FALLBACK_VOICE
                                GeminiTtsClient.synthesize(apiKey, voice, text, style)
                            } else {
                                throw e
                            }
                        }
                        if (s.cancelled) return@Thread
                        if (cacheFile != null) {
                            cacheFile.writeBytes(wav)
                            item = Item(cacheFile, true, VoiceConfig.pitchFor(voice))
                        } else {
                            val f = File.createTempFile("shadox_tts", ".wav", context.cacheDir)
                            f.writeBytes(wav)
                            item = Item(f, false, VoiceConfig.pitchFor(voice))
                        }
                    }
                    main.post {
                        if (s.cancelled) {
                            if (!item.keep) item.file.delete()
                        } else {
                            s.ready.addLast(item)
                            if (!s.playing) playNext(s, listener)
                        }
                    }
                }
                main.post {
                    if (!s.cancelled) {
                        s.producerDone = true
                        if (!s.playing && s.ready.isEmpty()) finish(s, listener)
                    }
                }
            } catch (e: GeminiTtsClient.TtsException) {
                main.post {
                    if (!s.cancelled) {
                        val started = s.started
                        stop()
                        listener.onFailed(e, started)
                    }
                }
            } catch (e: Exception) {
                main.post {
                    if (!s.cancelled) {
                        val started = s.started
                        stop()
                        listener.onFailed(GeminiTtsClient.TtsException(GeminiTtsClient.Kind.OTHER, "unexpected"), started)
                    }
                }
            }
        }.start()
    }

    /** Stops speaking immediately and throws away anything queued. */
    fun stop() {
        session?.let { s ->
            s.cancelled = true
            s.ready.forEach { if (!it.keep) it.file.delete() }
            s.ready.clear()
        }
        session = null
        releasePlayer()
        onLevel(0f)
    }

    // ---------------------------------------------------------------- internals

    private fun playNext(s: Session, l: Listener) {
        val item = s.ready.removeFirstOrNull()
        if (item == null) {
            s.playing = false
            if (s.producerDone) finish(s, l)
            return
        }
        s.playing = true
        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(item.file.absolutePath)
            mp.setOnPreparedListener {
                if (s.cancelled) return@setOnPreparedListener
                it.start()
                try {
                    // deeper voice, same tempo
                    it.playbackParams = it.playbackParams.setPitch(item.pitch).setSpeed(1.0f)
                } catch (e: Exception) {
                    Diag.log("pitch shift unavailable on this phone")
                }
                Diag.log("audio playback started")
                if (!s.started) {
                    s.started = true
                    l.onFirstAudio()
                }
                attachVisualizer(it.audioSessionId)
            }
            mp.setOnCompletionListener {
                releasePlayer()
                if (!item.keep) item.file.delete()
                if (!s.cancelled) playNext(s, l)
            }
            mp.setOnErrorListener { _, what, extra ->
                Diag.log("audio playback error what=$what extra=$extra")
                releasePlayer()
                if (!item.keep) item.file.delete()
                if (!s.cancelled) playNext(s, l)
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            releasePlayer()
            if (!item.keep) item.file.delete()
            if (!s.cancelled) playNext(s, l)
        }
    }

    private fun finish(s: Session, l: Listener) {
        Diag.log("audio playback finished")
        if (session === s) session = null
        releasePlayer()
        onLevel(0f)
        l.onFinished()
    }

    private fun releasePlayer() {
        releaseVisualizer()
        player?.let {
            try {
                it.setOnCompletionListener(null)
                it.setOnPreparedListener(null)
                it.setOnErrorListener(null)
                it.reset()
                it.release()
            } catch (e: Exception) {
                // ignore
            }
        }
        player = null
    }

    /** Audio-reactive orb: measure the loudness of what is actually playing. */
    private fun attachVisualizer(sessionId: Int) {
        releaseVisualizer()
        try {
            val v = Visualizer(sessionId)
            v.captureSize = Visualizer.getCaptureSizeRange()[0]
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(vis: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                        if (waveform == null || waveform.isEmpty()) return
                        var sum = 0.0
                        for (b in waveform) {
                            val x = ((b.toInt() and 0xFF) - 128) / 128.0
                            sum += x * x
                        }
                        val rms = sqrt(sum / waveform.size).toFloat()
                        main.post { onLevel((rms * 3.2f).coerceIn(0f, 1f)) }
                    }

                    override fun onFftDataCapture(vis: Visualizer?, fft: ByteArray?, samplingRate: Int) {}
                },
                Visualizer.getMaxCaptureRate() / 2,
                true,
                false
            )
            v.enabled = true
            visualizer = v
        } catch (e: Exception) {
            visualizer = null // the orb falls back to its built-in speaking pulse
        }
    }

    private fun releaseVisualizer() {
        visualizer?.let {
            try {
                it.enabled = false
                it.release()
            } catch (e: Exception) {
                // ignore
            }
        }
        visualizer = null
    }
}
