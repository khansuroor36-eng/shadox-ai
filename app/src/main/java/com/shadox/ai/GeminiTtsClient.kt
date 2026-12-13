package com.shadox.ai

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Gemini text-to-speech (same Gemini API key, no extra service).
 *
 * Model IDs, voice names and field names come from Google's official docs:
 *  - models: gemini-3.8-flash-tts, gemini-3.8-flash-lite-tts
 *  - prebuilt voice "Algenib" is described by Google as "Gravelly"
 *  - Voice design: POST /v1beta/voices with type "prompted" creates a persistent custom voice
 *    (voice_... id) from a text description; that id is passed as speechConfig.voiceConfig.voice
 * The key travels only in the x-goog-api-key header over HTTPS.
 */
object GeminiTtsClient {

    enum class Kind { KEY, QUOTA, MODEL, NETWORK, EMPTY, OTHER }

    class TtsException(val kind: Kind, detail: String) : Exception(detail) {
        val spoken: String
            get() = when (kind) {
                Kind.KEY -> "Gemini rejected the key for voice generation. Run change API dot S H in Termux."
                Kind.QUOTA -> "The Gemini voice quota is used up. I'll use the phone's own voice."
                Kind.MODEL -> "The Gemini voice model is not available for this key. I'll use the phone's own voice."
                Kind.NETWORK -> "I can't reach Gemini voice right now."
                Kind.EMPTY -> "Gemini returned no audio this time."
                Kind.OTHER -> "The Gemini voice service had a problem."
            }
    }

    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/"

    // Tried in order (both listed as current in Google's docs).
    private val MODELS = listOf("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts")

    // ---------------------------------------------------------------- speech

    /** Returns a complete WAV file for [text]. [voice] is a prebuilt name or a voice_... id. */
    @Throws(TtsException::class)
    fun synthesize(apiKey: String, voice: String, text: String, style: String?): ByteArray {
        var last: TtsException? = null
        for (model in MODELS) {
            // A custom voice belongs to the model it was designed with.
            if (voice.startsWith("voice_") && model != MODELS[0]) break
            try {
                return callModel(apiKey, model, voice, text, style)
            } catch (e: TtsException) {
                if (e.kind == Kind.KEY || e.kind == Kind.NETWORK) throw e
                last = e
            }
        }
        throw last ?: TtsException(Kind.OTHER, "no model answered")
    }

    private fun callModel(apiKey: String, model: String, voice: String, text: String, style: String?): ByteArray {
        var attempt = 0
        var legacy = false
        while (true) {
            attempt++
            Diag.log("gemini tts request model=$model voice=${if (voice.startsWith("voice_")) "custom" else voice} chars=${text.length}")
            val (code, body) = post(apiKey, "models/$model:generateContent", requestBody(voice, text, style, legacy), 60000)
            if (code in 200..299) {
                val wav = try {
                    extractAudio(body)
                } catch (e: Exception) {
                    null
                }
                if (wav != null) {
                    Diag.log("gemini tts audio received bytes=${wav.size}")
                    return wav
                }
                // The TTS models occasionally answer with no audio; one retry usually fixes it.
                Diag.log("gemini tts returned no audio (attempt $attempt)")
                if (attempt >= 2) throw TtsException(Kind.EMPTY, "no audio")
                continue
            }
            val ex = classify(code, body)
            Diag.log("gemini tts error http=$code kind=${ex.kind}")
            // 400 on the first try can mean this API generation uses the older field names.
            if (code == 400 && !legacy && !voice.startsWith("voice_") && ex.kind == Kind.OTHER) {
                legacy = true
                continue
            }
            throw ex
        }
    }

    private fun requestBody(voice: String, text: String, style: String?, legacy: Boolean): JSONObject {
        val part = JSONObject()
        val voiceCfg = JSONObject()
        if (legacy) {
            part.put("text", if (style.isNullOrBlank()) text else "Say in a $style voice: $text")
            voiceCfg.put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))
        } else {
            part.put("text", text)
            if (!style.isNullOrBlank()) part.put("speech_metadata", JSONObject().put("style", style))
            voiceCfg.put("voice", voice)
        }
        return JSONObject()
            .put(
                "contents",
                JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(part)))
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", JSONObject().put("voiceConfig", voiceCfg))
            )
    }

    private fun extractAudio(raw: String): ByteArray? {
        val parts = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        for (i in 0 until parts.length()) {
            val inline = parts.optJSONObject(i)?.let { it.optJSONObject("inlineData") ?: it.optJSONObject("inline_data") }
                ?: continue
            val data = inline.optString("data", "")
            if (data.isEmpty()) continue
            val bytes = Base64.decode(data, Base64.DEFAULT)
            if (bytes.size < 64) continue
            val mime = inline.optString("mimeType", inline.optString("mime_type", ""))
            return if (bytes.size > 4 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte()) {
                bytes // already a WAV file
            } else {
                val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                pcmToWav(bytes, rate)
            }
        }
        return null
    }

    /** 16-bit mono PCM -> WAV file bytes (for models that return headerless audio). */
    private fun pcmToWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val out = ByteArrayOutputStream(pcm.size + 44)
        fun int(v: Int) { for (s in 0..3) out.write((v shr (8 * s)) and 0xFF) }
        fun short(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
        out.write("RIFF".toByteArray()); int(36 + pcm.size); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); int(16); short(1); short(1); int(sampleRate); int(sampleRate * 2); short(2); short(16)
        out.write("data".toByteArray()); int(pcm.size); out.write(pcm)
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- voice design

    /**
     * The voice SHADOX speaks with. Creates the custom "dark" voice once (Voice design) and
     * remembers its id. If Voice design is not available for this key, uses the prebuilt
     * "Algenib" voice (Google's "Gravelly") and tries designing again after a few hours.
     */
    fun resolveVoice(context: Context, apiKey: String): String {
        VoiceConfig.designedVoice(context)?.let { return it }
        if (System.currentTimeMillis() < VoiceConfig.designRetryAt(context)) return VoiceConfig.FALLBACK_VOICE
        return try {
            val id = designVoice(apiKey)
            VoiceConfig.setDesignedVoice(context, id)
            Diag.log("custom voice created")
            id
        } catch (e: TtsException) {
            Diag.log("voice design unavailable (${e.kind}); using prebuilt ${VoiceConfig.FALLBACK_VOICE}")
            VoiceConfig.setDesignRetryAt(context, System.currentTimeMillis() + 6L * 60 * 60 * 1000)
            VoiceConfig.FALLBACK_VOICE
        }
    }

    @Throws(TtsException::class)
    private fun designVoice(apiKey: String): String {
        Diag.log("voice design request")
        val body = JSONObject()
            .put("store", true)
            .put(
                "voice",
                JSONObject()
                    .put("model", MODELS[0])
                    .put("type", "prompted")
                    .put("display_name", "SHADOX Dark Voice")
                    .put("gender", "male")
                    .put("language_code", "en-IN")
                    .put("prompted", JSONObject().put("input", VoiceConfig.VOICE_DESIGN_PROMPT))
            )
        val (code, resp) = post(apiKey, "voices", body, 90000)
        if (code !in 200..299) throw classify(code, resp)
        val id = try {
            JSONObject(resp).optString("id", "")
        } catch (e: Exception) {
            ""
        }
        if (!id.startsWith("voice_")) throw TtsException(Kind.OTHER, "no voice id")
        return id
    }

    // ---------------------------------------------------------------- http

    private fun post(apiKey: String, path: String, body: JSONObject, readTimeoutMs: Int): Pair<Int, String> {
        val conn = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 12000
            conn.readTimeout = readTimeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            return code to stream.bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            throw TtsException(Kind.NETWORK, "network")
        } finally {
            conn.disconnect()
        }
    }

    private fun classify(code: Int, body: String): TtsException {
        val low = body.lowercase(Locale.ROOT)
        return when {
            code == 401 || low.contains("api key not valid") || low.contains("api_key_invalid") ->
                TtsException(Kind.KEY, "key rejected ($code)")
            code == 429 || low.contains("resource_exhausted") -> TtsException(Kind.QUOTA, "quota")
            code == 403 || code == 404 -> TtsException(Kind.MODEL, "unavailable ($code)")
            code >= 500 -> TtsException(Kind.OTHER, "server $code")
            else -> TtsException(Kind.OTHER, "http $code")
        }
    }
}
