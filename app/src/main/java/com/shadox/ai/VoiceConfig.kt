package com.shadox.ai

import android.content.Context

/**
 * Non-secret voice configuration. Nothing here is an API key.
 *
 * SHADOX voice: an ORIGINAL fictional voice created with Gemini "Voice design" from the text
 * description below. It is inspired by general vocal traits (very deep, rough, dark, calm) and
 * does not copy any actor or film performance. The created voice id is stored in preferences.
 */
object VoiceConfig {
    /** Google's own descriptor for this prebuilt voice is "Gravelly". Used if Voice design is unavailable. */
    const val FALLBACK_VOICE = "Algenib"

    /** Permanent traits of the custom voice (Google advises keeping this to one or two sentences). */
    const val VOICE_DESIGN_PROMPT =
        "An original fictional male voice, extremely deep and very low-pitched, with a rough, raspy, " +
            "gravelly texture and a subtle guttural, creature-like resonance, speaking slowly, calmly and " +
            "confidently like a dark cinematic narrator, with clear natural English and Hindi pronunciation."

    /** Situational delivery, sent with every request (short, as Google recommends). */
    const val STYLE = "low, slow and calm, with a dark raspy growl"

    /** The entertainment greeting (fictional character-style). <short pause> is Gemini's pause tag. */
    const val GREETING_TEXT = "I am Venom. <short pause> Sir, batao aaj kiska sir fodna hai?"

    private const val PREFS = "shadox_config"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- designed voice
    fun designedVoice(c: Context): String? = prefs(c).getString("designed_voice", null)?.takeIf { it.startsWith("voice_") }
    fun setDesignedVoice(c: Context, id: String) { prefs(c).edit().putString("designed_voice", id).apply() }
    fun clearDesigned(c: Context) { prefs(c).edit().remove("designed_voice").apply() }
    fun designRetryAt(c: Context): Long = prefs(c).getLong("design_retry_at", 0L)
    fun setDesignRetryAt(c: Context, t: Long) { prefs(c).edit().putLong("design_retry_at", t).apply() }

    /** Extra on-device pitch lowering (keeps tempo). Deeper for the prebuilt fallback voice. */
    fun pitchFor(voice: String): Float = if (voice.startsWith("voice_")) 0.92f else 0.84f

    // ---- greeting
    fun greetingEnabled(c: Context): Boolean = prefs(c).getBoolean("greeting", true)
    fun setGreetingEnabled(c: Context, on: Boolean) { prefs(c).edit().putBoolean("greeting", on).apply() }

    /** Speech-recognition language tag (en-IN, hi-IN, ...) or "auto" = the phone's own language. */
    fun language(c: Context): String = prefs(c).getString("language", "auto") ?: "auto"
}
