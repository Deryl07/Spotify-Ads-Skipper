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
    private lateinit var skipperStatusText: TextView
    private lateinit var skipperPermButton: Button
    private lateinit var skipperToggleButton: Button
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
            setPadding(0, 0, 0, 16)
        }

        eqToggleButton = Button(this).apply {
            setOnClickListener {
                if (isEqActive) stopEqService() else startEqService()
            }
        }

        skipperStatusText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 48, 0, 16)
        }

        skipperPermButton = Button(this).apply {
            text = "Buka Izin Notifikasi (Wajib untuk Spotify)"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        skipperToggleButton = Button(this).apply {
            setOnClickListener {
                SpotifyAdSkipperService.isSkipperEnabled = !SpotifyAdSkipperService.isSkipperEnabled
                updateUi()
            }
        }

        layout.addView(eqStatusText)
        layout.addView(eqToggleButton)
        layout.addView(skipperStatusText)
        layout.addView(skipperPermButton)
        layout.addView(skipperToggleButton)
        setContentView(layout)

        // Otomatis nyalakan 33-Band EQ saat APK dibuka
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
        if (isEqActive) {
            eqStatusText.text = "33-Band EQ: MENYALA"
            eqToggleButton.text = "Matikan EQ"
        } else {
            eqStatusText.text = "33-Band EQ: MATI"
            eqToggleButton.text = "Nyalakan EQ"
        }

        val hasPerm = isNotificationServiceEnabled()
        val active = SpotifyAdSkipperService.isSkipperEnabled
        skipperStatusText.text = when {
            !hasPerm -> "Spotify Skipper: IZIN NOTIFIKASI BELUM AKTIF"
            active -> "Spotify Skipper: MENYALA"
            else -> "Spotify Skipper: MATI"
        }
        skipperToggleButton.text = if (active) "Matikan Skipper" else "Nyalakan Skipper"
    }
}
