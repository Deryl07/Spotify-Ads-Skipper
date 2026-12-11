package com.example.careq

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

class SystemEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            Log.d("SystemEventReceiver", "HP selesai restart -> Menyalakan 33-Band EQ otomatis")
            try {
                val serviceIntent = Intent(context, EqForegroundService::class.java).apply {
                    this.action = EqForegroundService.ACTION_START
                }
                ContextCompat.startForegroundService(context, serviceIntent)
            } catch (e: Exception) {
                Log.e("SystemEventReceiver", "Gagal auto-start EQ saat boot: ${e.message}")
            }
        }
    }
}
