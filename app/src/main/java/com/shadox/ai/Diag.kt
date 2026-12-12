package com.shadox.ai

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Safe diagnostics. Messages carry only stages, codes and lengths - never API keys, and never
 * what you said or what SHADOX answered. Visible in Logcat (tag SHADOX) and, without a PC, in
 * the on-screen panel: long-press the SHADOX title.
 */
object Diag {
    private val main = Handler(Looper.getMainLooper())

    var lines by mutableStateOf(listOf<String>())
        private set

    fun log(msg: String) {
        Log.i("SHADOX", msg)
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        main.post { lines = (lines + "$stamp $msg").takeLast(60) }
    }
}
