package com.shadox.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Minimal Gemini REST client. The key travels only in the x-goog-api-key header over HTTPS. */
object GeminiClient {

    enum class Kind { KEY, QUOTA, NETWORK, OVERLOAD, OTHER }

    class GeminiException(val kind: Kind, detail: String) : Exception(detail) {
        val spoken: String
            get() = when (kind) {
                Kind.KEY -> "Gemini rejected the API key. Run setup dot S H in Termux to enter a new one."
                Kind.QUOTA -> "Gemini says the quota is used up. Please try again in a minute."
                Kind.NETWORK -> "I can't reach Gemini. Please check your internet connection."
                Kind.OVERLOAD -> "Gemini is busy right now. Please try again shortly."
                Kind.OTHER -> "Something went wrong while talking to Gemini."
            }
    }

    // Tried in order; the first that works is remembered for the session.
    private val MODELS = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
    @Volatile private var preferred = 0

    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"

    private fun systemPrompt(): String {
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.UK).format(Date())
        return "You are SHADOX, a calm, intelligent, professional voice assistant in the spirit of a " +
            "refined AI butler. Your replies are spoken aloud, so: plain spoken sentences only, no " +
            "markdown, no lists, no asterisks, no emoji, no URLs read out. Keep answers to one to " +
            "three short sentences unless asked for more. Be confident, precise and helpful. " +
            "Language: answer in the language the user spoke. If they speak English, reply in English. " +
            "If they speak Hindi, reply in Hindi written in Devanagari script. If they mix Hindi and " +
            "English (Hinglish), reply in natural Hinglish written in Roman letters. The speech " +
            "recogniser may write Hindi words in either script, so understand both. " +
            "Use the earlier turns of this conversation to understand follow-up questions. " +
            "You have no live internet access yet, so never present your own knowledge as live " +
            "information; if asked for current facts, say you cannot check them yet. " +
            "If you are unsure, say so briefly. The current date and time is $now."
    }

    /** history: ordered (role, text) pairs where role is "user" or "model"; last one is the new question. */
    @Throws(GeminiException::class)
    fun ask(apiKey: String, history: List<Pair<String, String>>): String {
        var last: GeminiException? = null
        val order = MODELS.indices.map { (preferred + it) % MODELS.size }
        for (idx in order) {
            try {
                val text = call(apiKey, MODELS[idx], history)
                preferred = idx
                return text
            } catch (e: GeminiException) {
                if (e.kind == Kind.KEY || e.kind == Kind.NETWORK) throw e
                last = e
            }
        }
        throw last ?: GeminiException(Kind.OTHER, "no model answered")
    }

    private fun call(apiKey: String, model: String, history: List<Pair<String, String>>): String {
        val contents = JSONArray()
        for ((role, text) in history) {
            contents.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", text)))
            )
        }
        val body = JSONObject()
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt())))
            )
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject().put("maxOutputTokens", 1024).put("temperature", 0.8)
            )

        Diag.log("gemini request model=$model turns=${history.size}")
        val conn = URL("${BASE}${model}:generateContent").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 12000
            conn.readTimeout = 40000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code in 200..299) {
                val raw = conn.inputStream.bufferedReader().use { it.readText() }
                val text = extractText(raw)
                if (text.isBlank()) throw GeminiException(Kind.OTHER, "empty reply")
                Diag.log("gemini response received chars=${text.length}")
                return text
            }
            val err = (conn.errorStream ?: conn.inputStream).bufferedReader().use { it.readText() }
            val ex = classify(code, err)
            Diag.log("gemini error http=$code kind=${ex.kind}")
            throw ex
        } catch (e: GeminiException) {
            throw e
        } catch (e: IOException) {
            throw GeminiException(Kind.NETWORK, "network")
        } finally {
            conn.disconnect()
        }
    }

    private fun extractText(raw: String): String {
        val parts = JSONObject(raw)
            .optJSONArray("candidates")?.optJSONObject(0)
            ?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (p.optBoolean("thought", false)) continue
            sb.append(p.optString("text", ""))
        }
        return sb.toString().trim()
    }

    private fun classify(code: Int, errBody: String): GeminiException {
        val msg = try {
            JSONObject(errBody).optJSONObject("error")?.optString("message", "") ?: ""
        } catch (e: Exception) {
            ""
        }
        val low = msg.lowercase(Locale.ROOT)
        return when {
            code == 401 || code == 403 || low.contains("api key not valid") ||
                low.contains("api_key_invalid") || low.contains("permission denied") ->
                GeminiException(Kind.KEY, "key rejected ($code)")
            code == 429 -> GeminiException(Kind.QUOTA, "quota ($code)")
            code == 404 -> GeminiException(Kind.OTHER, "model not found")
            code >= 500 -> GeminiException(Kind.OVERLOAD, "server $code")
            else -> GeminiException(Kind.OTHER, "http $code")
        }
    }
}
