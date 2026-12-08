package com.shadox.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Target of `bash setup.sh` in Termux:
 *   am start -n com.shadox.ai/.ImportKeyActivity --es gemini "<key>" --es eleven "<key>"
 * ("key" is accepted as an alias of "gemini" for older scripts.)
 * Because any app could fire this intent, nothing is stored until the user taps Save on a
 * dialog that shows only masked versions of the keys.
 */
class ImportKeyActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gemini = (intent?.getStringExtra("gemini") ?: intent?.getStringExtra("key"))?.trim()
        val eleven = intent?.getStringExtra("eleven")?.trim()
        intent = Intent() // drop the extras so keys do not linger in the activity

        val g = gemini?.takeIf { it.isNotEmpty() }
        val e = eleven?.takeIf { it.isNotEmpty() }

        if ((g == null && e == null) ||
            (g != null && !SecureKeyStore.looksValid(g)) ||
            (e != null && !SecureKeyStore.looksValid(e))
        ) {
            Toast.makeText(this, "That does not look like valid API keys.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val lines = StringBuilder("Termux wants to give SHADOX AI:\n")
        if (g != null) lines.append("\nGemini:  ").append(SecureKeyStore.mask(g))
        if (e != null) lines.append("\nElevenLabs:  ").append(SecureKeyStore.mask(e))
        lines.append("\n\nThey will be stored encrypted on this phone.")

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Save API keys?")
            .setMessage(lines.toString())
            .setPositiveButton("Save") { _, _ ->
                var ok = true
                if (g != null) ok = SecureKeyStore.save(applicationContext, g, SecureKeyStore.Slot.GEMINI) && ok
                if (e != null) ok = SecureKeyStore.save(applicationContext, e, SecureKeyStore.Slot.ELEVEN) && ok
                Toast.makeText(
                    this,
                    if (ok) "SHADOX keys saved." else "Could not save the keys.",
                    Toast.LENGTH_LONG
                ).show()
                if (ok) {
                    startActivity(
                        Intent(this, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    )
                }
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { finish() }
            .show()
    }
}
