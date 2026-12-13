package com.shadox.ai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {

    private lateinit var voice: VoiceController

    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                voice.onOrbTap()
            } else {
                Toast.makeText(this, "SHADOX needs the microphone to hear you.", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        voice = VoiceController(this)
        voice.announceBuild()

        setContent {
            OrbScreen(vc = voice, onOrbTap = ::handleTap)
        }
    }

    private fun handleTap() {
        val hasMic = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) voice.onOrbTap() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    override fun onStart() {
        super.onStart()
        voice.greetIfNeeded() // once per activation
    }

    override fun onStop() {
        super.onStop()
        voice.endSession() // never keep the mic or voice running in the background
    }

    override fun onDestroy() {
        super.onDestroy()
        voice.release()
    }
}
