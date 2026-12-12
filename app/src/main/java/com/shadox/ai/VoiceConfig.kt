package com.shadox.ai

import android.content.Context

/**
 * Non-secret voice configuration. Voice IDs and the model ID were read from ElevenLabs' own
 * voice list / model list (not invented). Values below are defaults; they live in preferences
 * so the Settings screen (Phase 6) can change them without rebuilding the APK.
 */
object VoiceConfig {
    /** Brian - "Deep, Resonant and Comforting". Premade voice, so it works on free ElevenLabs plans. */
    const val DEFAULT_VOICE_ID = "nPczCjzI2devNBz1zQrb"

    /** Ravnoor - "Deep, Calm and Engaging", Hindi-English mixing. Library voice: needs a paid
     *  ElevenLabs plan for API use; the app falls back to DEFAULT_VOICE_ID automatically. */
    const val HINDI_VOICE_ID = "1Bb2eR8H6Jao7nDcKFPc"

    /** Low-latency multilingual model (includes Hindi). */
    const val MODEL_ID = "eleven_flash_v2_5"

    private const val PREFS = "shadox_config"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun voiceId(c: Context): String = prefs(c).getString("voice_id", DEFAULT_VOICE_ID) ?: DEFAULT_VOICE_ID
    fun hindiVoiceId(c: Context): String = prefs(c).getString("hindi_voice_id", HINDI_VOICE_ID) ?: HINDI_VOICE_ID
    fun setVoiceId(c: Context, id: String) { prefs(c).edit().putString("voice_id", id).apply() }

    /** 0.7 .. 1.2 (ElevenLabs range). */
    fun speed(c: Context): Float = prefs(c).getFloat("speed", 1.0f).coerceIn(0.7f, 1.2f)

    /** Speech-recognition language tag (en-IN, hi-IN, ...) or "auto" = the phone's own language. */
    fun language(c: Context): String = prefs(c).getString("language", "auto") ?: "auto"
}
