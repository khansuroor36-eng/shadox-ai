package com.shadox.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Target of `bash setup.sh` in Termux:
 *   am start -n com.shadox.ai/.ImportKeyActivity --es gemini "<key>"
 * ("key" is accepted as an alias of "gemini" for older scripts.)
 * Because any app could fire this intent, nothing is stored until the user taps Save on a
 * dialog that shows only masked versions of the keys.
 */
class ImportKeyActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val gemini = (intent?.getStringExtra("gemini") ?: intent?.getStringExtra("key"))?.trim()
        intent = Intent() // drop the extras so keys do not linger in the activity

        val g = gemini?.takeIf { it.isNotEmpty() }

        if (g == null || !SecureKeyStore.looksValid(g)) {
            Toast.makeText(this, "That does not look like a valid Gemini API key.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val lines = "Termux wants to give SHADOX AI this Gemini key:\n\n" + SecureKeyStore.mask(g) +
            "\n\nIt will be stored encrypted on this phone."

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Save Gemini key?")
            .setMessage(lines)
            .setPositiveButton("Save") { _, _ ->
                val ok = SecureKeyStore.save(applicationContext, g, SecureKeyStore.Slot.GEMINI)
                Toast.makeText(
                    this,
                    if (ok) "SHADOX key saved." else "Could not save the key.",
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
