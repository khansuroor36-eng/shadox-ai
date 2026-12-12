package com.shadox.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.os.Handler
import java.io.File
import kotlin.math.sqrt

/**
 * Speaks a list of sentences with ElevenLabs. Sentences are fetched one after another on a
 * background thread while earlier ones are already playing, so the first words start quickly.
 * Everything that touches state runs on the main thread. stop() cancels instantly.
 */
class SpeechPlayer(
    private val context: Context,
    private val main: Handler,
    private val onLevel: (Float) -> Unit
) {
    interface Listener {
        fun onFirstAudio()
        fun onFinished()
        fun onFailed(error: ElevenLabsClient.ElevenException, startedSpeaking: Boolean)
    }

    private class Session {
        @Volatile var cancelled = false
        val ready = ArrayDeque<File>()
        var producerDone = false
        var playing = false
        var started = false
    }

    private var session: Session? = null
    private var player: MediaPlayer? = null
    private var visualizer: Visualizer? = null

    fun speak(
        sentences: List<String>,
        apiKey: String,
        voiceFor: (String) -> String,
        speed: Float,
        listener: Listener
    ) {
        stop()
        val s = Session()
        session = s

        Thread {
            var defaultOnly = false
            try {
                for (text in sentences) {
                    if (s.cancelled) return@Thread
                    var voice = if (defaultOnly) VoiceConfig.voiceId(context) else voiceFor(text)
                    val bytes = try {
                        ElevenLabsClient.synthesize(apiKey, voice, text, speed)
                    } catch (e: ElevenLabsClient.ElevenException) {
                        if (e.kind == ElevenLabsClient.Kind.VOICE && voice != VoiceConfig.voiceId(context)) {
                            // e.g. a library voice on a free plan: use the default voice from now on
                            defaultOnly = true
                            voice = VoiceConfig.voiceId(context)
                            ElevenLabsClient.synthesize(apiKey, voice, text, speed)
                        } else {
                            throw e
                        }
                    }
                    if (s.cancelled) return@Thread
                    val f = File.createTempFile("shadox_tts", ".mp3", context.cacheDir)
                    f.writeBytes(bytes)
                    main.post {
                        if (s.cancelled) {
                            f.delete()
                        } else {
                            s.ready.addLast(f)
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
            } catch (e: ElevenLabsClient.ElevenException) {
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
                        listener.onFailed(
                            ElevenLabsClient.ElevenException(ElevenLabsClient.Kind.OTHER, "unexpected"),
                            started
                        )
                    }
                }
            }
        }.start()
    }

    /** Stops speaking immediately and throws away anything queued. */
    fun stop() {
        session?.let { s ->
            s.cancelled = true
            s.ready.forEach { it.delete() }
            s.ready.clear()
        }
        session = null
        releasePlayer()
        onLevel(0f)
    }

    // ---------------------------------------------------------------- internals

    private fun playNext(s: Session, l: Listener) {
        val f = s.ready.removeFirstOrNull()
        if (f == null) {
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
            mp.setDataSource(f.absolutePath)
            mp.setOnPreparedListener {
                if (s.cancelled) return@setOnPreparedListener
                it.start()
                Diag.log("audio playback started")
                if (!s.started) {
                    s.started = true
                    l.onFirstAudio()
                }
                attachVisualizer(it.audioSessionId)
            }
            mp.setOnCompletionListener {
                releasePlayer()
                f.delete()
                if (!s.cancelled) playNext(s, l)
            }
            mp.setOnErrorListener { _, what, extra ->
                Diag.log("audio playback error what=$what extra=$extra")
                releasePlayer()
                f.delete()
                if (!s.cancelled) playNext(s, l)
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            releasePlayer()
            f.delete()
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
