package com.shadox.ai

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Target of `bash setup.sh` in Termux:
 *   am start -n com.shadox.ai/.ImportKeyActivity --es key "<key>"
 * Because any app could fire this intent, nothing is stored until the user taps Save on a
 * dialog that shows only a masked version of the key.
 */
class ImportKeyActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = intent?.getStringExtra("key")?.trim()
        intent = Intent() // drop the extra so the key does not linger in the activity

        if (key.isNullOrEmpty() || !SecureKeyStore.looksValid(key)) {
            Toast.makeText(this, "That does not look like a Gemini API key.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Save Gemini key?")
            .setMessage(
                "Termux wants to give SHADOX AI this key:\n\n" +
                    SecureKeyStore.mask(key) +
                    "\n\nIt will be stored encrypted on this phone."
            )
            .setPositiveButton("Save") { _, _ ->
                val ok = SecureKeyStore.save(applicationContext, key)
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
