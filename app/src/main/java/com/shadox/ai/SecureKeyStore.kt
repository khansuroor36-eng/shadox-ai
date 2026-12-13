package com.shadox.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores API keys encrypted with a non-exportable AES-256-GCM key that lives in the Android
 * Keystore. Keys are never compiled into the APK, never logged, and never shown.
 */
object SecureKeyStore {
    enum class Slot(val pref: String) {
        GEMINI("blob")           // same slot name as the first release, so existing installs keep working
    }

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "shadox_gemini_key_v1"
    private const val PREFS = "shadox_secure"
    private const val TRANSFORM = "AES/GCM/NoPadding"

    private val SHAPE = Regex("^[A-Za-z0-9_.\\-]{20,200}$")

    fun looksValid(key: String): Boolean = SHAPE.matches(key)

    fun mask(key: String): String =
        if (key.length <= 8) "••••" else key.take(4) + "••••••••" + key.takeLast(4)

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun save(context: Context, apiKey: String, slot: Slot = Slot.GEMINI): Boolean {
        return try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(apiKey.toByteArray(Charsets.UTF_8))
            val blob = Base64.encodeToString(iv + ct, Base64.NO_WRAP)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(slot.pref, blob).commit()
        } catch (e: Exception) {
            false
        }
    }

    fun load(context: Context, slot: Slot = Slot.GEMINI): String? {
        return try {
            val blob = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(slot.pref, null) ?: return null
            val raw = Base64.decode(blob, Base64.NO_WRAP)
            if (raw.size <= 12) return null
            val iv = raw.copyOfRange(0, 12)
            val ct = raw.copyOfRange(12, raw.size)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /** Removes anything a previous version stored for a service SHADOX no longer uses. */
    fun purgeLegacy(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("blob_eleven").apply()
    }

    fun clear(context: Context, slot: Slot) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(slot.pref).commit()
    }
}
