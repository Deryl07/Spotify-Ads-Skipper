package com.example.careq

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.RemoteInput

class AdbPairingReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_PAIR_REPLY = "com.example.careq.ACTION_PAIR_REPLY"
        const val ACTION_REFRESH_DISCOVERY = "com.example.careq.ACTION_REFRESH_DISCOVERY"
        const val KEY_PAIRING_CODE = "key_pairing_code"
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        val appContext = context.applicationContext

        when (intent.action) {
            ACTION_REFRESH_DISCOVERY -> {
                BuiltInAdbHelper.restartDiscovery(appContext)
                BuiltInAdbHelper.verifyConnectionAsync(appContext)
                Toast.makeText(appContext, "Memindai ulang port Wireless Debugging...", Toast.LENGTH_SHORT).show()
            }
            ACTION_PAIR_REPLY -> {
                val bundle = RemoteInput.getResultsFromIntent(intent) ?: return
                val rawInput = bundle.getCharSequence(KEY_PAIRING_CODE)?.toString()?.trim().orEmpty()
                if (rawInput.isEmpty()) return

                // Mendukung input "188197" saja (port otomatis) ATAU "36785 188197" (port + kode)
                val tokens = rawInput.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }
                var manualPort: Int? = null
                var code = ""

                if (tokens.size >= 2) {
                    val sixDigit = tokens.lastOrNull { it.length == 6 }
                    val portToken = tokens.firstOrNull { it != sixDigit && it.length in 4..5 }
                    code = sixDigit.orEmpty()
                    manualPort = portToken?.toIntOrNull()
                } else if (tokens.size == 1) {
                    code = tokens[0]
                }

                BuiltInAdbHelper.showPairingNotification(appContext)
                BuiltInAdbHelper.pairAndConnect(appContext, code, manualPort) { _, msg ->
                    Toast.makeText(appContext, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
