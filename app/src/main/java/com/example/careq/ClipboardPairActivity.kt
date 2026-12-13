package com.example.careq

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

class ClipboardPairActivity : Activity() {

    private var handled = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true

        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()

        val tokens = clipText.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }
        val sixDigit = tokens.lastOrNull { it.length == 6 }
        val portToken = tokens.firstOrNull { it != sixDigit && it.length in 4..5 }?.toIntOrNull()

        if (sixDigit != null) {
            Toast.makeText(applicationContext, "Kode terdeteksi: $sixDigit • Menghubungkan...", Toast.LENGTH_SHORT).show()
            BuiltInAdbHelper.pairAndConnect(applicationContext, sixDigit, portToken) { _, msg ->
                Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(applicationContext, "Salin kode 6 digit dulu, lalu ketuk Paste & Pair.", Toast.LENGTH_SHORT).show()
        }

        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
