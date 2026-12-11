package com.example.careq

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var eqStatusText: TextView
    private lateinit var eqToggleButton: Button
    private lateinit var loudnessToggleButton: Button
    private lateinit var notifStatusText: TextView
    private lateinit var notifPermButton: Button
    private lateinit var forceStopStatusText: TextView
    private lateinit var forceStopPermButton: Button
    private var isEqActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }

        eqStatusText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }

        eqToggleButton = Button(this).apply {
            setOnClickListener {
                if (isEqActive) stopEqService() else startEqService()
            }
        }

        loudnessToggleButton = Button(this).apply {
            setOnClickListener {
                CarEqManager.setLoudness(!CarEqManager.isLoudnessEnabled)
                updateUi()
            }
        }

        notifStatusText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 40, 0, 12)
        }

        notifPermButton = Button(this).apply {
            text = "1. Aktifkan Detektor Notifikasi Spotify"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        forceStopStatusText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 40, 0, 12)
        }

        forceStopPermButton = Button(this).apply {
            text = "2. Aktifkan Mesin Force-Stop Mandiri"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        layout.addView(eqStatusText)
        layout.addView(eqToggleButton)
        layout.addView(loudnessToggleButton)
        layout.addView(notifStatusText)
        layout.addView(notifPermButton)
        layout.addView(forceStopStatusText)
        layout.addView(forceStopPermButton)
        setContentView(layout)

        // Otomatis nyalakan 33-Band EQ + Loudness saat APK dibuka
        startEqService()
    }

    override fun onResume() {
        super.onResume()
        updateUi()
    }

    private fun startEqService() {
        val intent = Intent(this, EqForegroundService::class.java).apply {
            action = EqForegroundService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        isEqActive = true
        updateUi()
    }

    private fun stopEqService() {
        val intent = Intent(this, EqForegroundService::class.java).apply {
            action = EqForegroundService.ACTION_STOP
        }
        startService(intent)
        isEqActive = false
        updateUi()
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val cn = ComponentName(this, SpotifyAdSkipperService::class.java)
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return !TextUtils.isEmpty(flat) && flat.contains(cn.flattenToString())
    }

    private fun updateUi() {
        val loudText = if (CarEqManager.isLoudnessEnabled) "ON" else "OFF"
        eqStatusText.text = if (isEqActive) {
            "33-Band EQ: MENYALA (Loudness: $loudText)"
        } else {
            "33-Band EQ: MATI"
        }
        eqToggleButton.text = if (isEqActive) "Matikan EQ" else "Nyalakan EQ"
        loudnessToggleButton.text = if (CarEqManager.isLoudnessEnabled) {
            "Loudness: MENYALA (Klik untuk Matikan)"
        } else {
            "Loudness: MATI (Klik untuk Nyalakan)"
        }

        val hasNotif = isNotificationServiceEnabled()
        notifStatusText.text = if (hasNotif) "Detektor Spotify: AKTIF" else "Detektor Spotify: BELUM AKTIF"

        val hasForceStop = SpotifyForceStopService.instance != null
        forceStopStatusText.text = if (hasForceStop) {
            "Auto Force-Stop (Tanpa Shizuku): AKTIF"
        } else {
            "Auto Force-Stop (Tanpa Shizuku): BELUM AKTIF"
        }
    }
}
