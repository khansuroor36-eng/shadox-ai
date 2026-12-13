package com.shadox.ai

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** ElevenLabs text-to-speech over HTTPS. The key goes only in the xi-api-key header. */
object ElevenLabsClient {

    enum class Kind { KEY, PERMISSION, BLOCKED, QUOTA, VOICE, NETWORK, OTHER }

    class ElevenException(val kind: Kind, detail: String) : Exception(detail) {
        val spoken: String
            get() = when (kind) {
                Kind.KEY -> "ElevenLabs rejected the API key. Run change API dot S H in Termux."
                Kind.PERMISSION -> "Your ElevenLabs key is not allowed to use text to speech. Create a key with that permission."
                Kind.BLOCKED -> "ElevenLabs blocked free use from this network. Turn off any VPN, or use a paid plan."
                Kind.QUOTA -> "The ElevenLabs voice quota is used up. I'll use the phone's own voice."
                Kind.VOICE -> "That ElevenLabs voice is not available on your plan."
                Kind.NETWORK -> "I can't reach ElevenLabs right now."
                Kind.OTHER -> "The voice service had a problem."
            }
    }

    private const val BASE = "https://api.elevenlabs.io/v1/text-to-speech/"

    /** Returns MP3 bytes for [text]. */
    @Throws(ElevenException::class)
    fun synthesize(apiKey: String, voiceId: String, text: String, speed: Float): ByteArray {
        val settings = JSONObject()
            .put("stability", 0.5)
            .put("similarity_boost", 0.75)
            .put("speed", speed.toDouble())
        val body = JSONObject()
            .put("text", text)
            .put("model_id", VoiceConfig.MODEL_ID)
            .put("voice_settings", settings)

        Diag.log("elevenlabs request voice=${voiceId.take(6)}.. chars=${text.length}")
        val conn = URL("$BASE$voiceId?output_format=mp3_44100_64").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 12000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "audio/mpeg")
            conn.setRequestProperty("xi-api-key", apiKey)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code in 200..299) {
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.isEmpty()) throw ElevenException(Kind.OTHER, "empty audio")
                Diag.log("elevenlabs audio received bytes=${bytes.size}")
                return bytes
            }
            val err = (conn.errorStream ?: conn.inputStream).bufferedReader().use { it.readText() }
            throw classify(code, err)
        } catch (e: ElevenException) {
            throw e
        } catch (e: IOException) {
            throw ElevenException(Kind.NETWORK, "network")
        } finally {
            conn.disconnect()
        }
    }

    private fun classify(code: Int, body: String): ElevenException {
        val low = body.lowercase(Locale.ROOT)
        val status = Regex("\"status\"\\s*:\\s*\"([a-z_]+)\"").find(low)?.groupValues?.get(1) ?: "none"
        Diag.log("elevenlabs error http=$code status=$status")
        return when {
            status == "quota_exceeded" || code == 429 -> ElevenException(Kind.QUOTA, "quota")
            status == "missing_permissions" -> ElevenException(Kind.PERMISSION, "permission")
            status == "detected_unusual_activity" || low.contains("unusual activity") ->
                ElevenException(Kind.BLOCKED, "blocked")
            low.contains("paid_plan_required") || low.contains("payment_required") ||
                low.contains("voice_not_found") || low.contains("library voices") ||
                code == 402 || code == 404 -> ElevenException(Kind.VOICE, "voice unavailable ($code)")
            code == 401 || code == 403 || status == "invalid_api_key" ->
                ElevenException(Kind.KEY, "key rejected ($code)")
            code >= 500 -> ElevenException(Kind.OTHER, "server $code")
            else -> ElevenException(Kind.OTHER, "http $code")
        }
    }
}
