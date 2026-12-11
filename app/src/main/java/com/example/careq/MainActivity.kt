package com.example.careq

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var eqStatusText: TextView
    private lateinit var eqToggleButton: Button
    private lateinit var loudnessToggleButton: Button
    private lateinit var shizukuStatusText: TextView
    private lateinit var settingStatusText: TextView
    private lateinit var autoFixButton: Button
    private lateinit var shizukuRetryButton: Button
    private var isDownloadingShizuku = false

    private val handler = Handler(Looper.getMainLooper())
    private val binderRetryRunnable = object : Runnable {
        override fun run() {
            if (!ShizukuAutoHelper.isShizukuRunning()) {
                ShizukuAutoHelper.requestBinderAsync(this@MainActivity) { connected ->
                    if (connected) {
                        checkAndRequestShizukuPermission()
                    }
                    updateUi()
                }
                handler.postDelayed(this, 1500L)
            } else {
                checkAndRequestShizukuPermission()
                updateUi()
            }
        }
    }

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == 1001 && grantResult == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Shizuku Terhubung Otomatis!", Toast.LENGTH_SHORT).show()
            }
            updateUi()
        }

    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener {
        checkAndRequestShizukuPermission()
        updateUi()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestRuntimePermissions()
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener)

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
                val action = if (CarEqManager.isEqEnabled) {
                    EqForegroundService.ACTION_STOP
                } else {
                    EqForegroundService.ACTION_START
                }
                sendServiceCommand(action)
            }
        }

        loudnessToggleButton = Button(this).apply {
            setOnClickListener {
                CarEqManager.setLoudness(!CarEqManager.isLoudnessEnabled)
                sendServiceCommand(EqForegroundService.ACTION_REFRESH_NOTIF)
                updateUi()
            }
        }

        shizukuStatusText = TextView(this).apply {
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(0, 36, 0, 12)
        }

        settingStatusText = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 20)
        }

        autoFixButton = Button(this).apply {
            setOnClickListener {
                runAutoSetupAndFix()
            }
        }

        shizukuRetryButton = Button(this).apply {
            text = "Refresh / Buka Shizuku"
            setOnClickListener {
                ShizukuAutoHelper.requestBinderAsync(this@MainActivity) { connected ->
                    if (connected) {
                        checkAndRequestShizukuPermission()
                        Toast.makeText(this@MainActivity, "Shizuku terdeteksi!", Toast.LENGTH_SHORT).show()
                    } else {
                        ShizukuAutoHelper.openShizukuApp(this@MainActivity)
                    }
                    updateUi()
                }
            }
        }

        layout.addView(eqStatusText)
        layout.addView(eqToggleButton)
        layout.addView(loudnessToggleButton)
        layout.addView(shizukuStatusText)
        layout.addView(settingStatusText)
        layout.addView(autoFixButton)
        layout.addView(shizukuRetryButton)
        setContentView(layout)

        sendServiceCommand(EqForegroundService.ACTION_START)
    }

    override fun onResume() {
        super.onResume()
        CarEqManager.onStateChanged = {
            runOnUiThread { updateUi() }
        }
        handler.removeCallbacks(binderRetryRunnable)
        handler.post(binderRetryRunnable)
        updateUi()
    }

    override fun onPause() {
        handler.removeCallbacks(binderRetryRunnable)
        CarEqManager.onStateChanged = null
        super.onPause()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.removeBinderReceivedListener(shizukuBinderListener)
        super.onDestroy()
    }

    private fun runAutoSetupAndFix() {
        if (isDownloadingShizuku) return

        if (!ShizukuAutoHelper.isShizukuInstalled(this)) {
            isDownloadingShizuku = true
            autoFixButton.isEnabled = false
            ShizukuAutoHelper.downloadAndInstallShizuku(
                context = this,
                onProgress = { status -> shizukuStatusText.text = status },
                onFinished = { _, message ->
                    isDownloadingShizuku = false
                    autoFixButton.isEnabled = true
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    updateUi()
                }
            )
            return
        }

        if (!ShizukuAutoHelper.isNotificationListenerEnabled(this)) {
            Toast.makeText(this, "Aktifkan Detektor Iklan Spotify", Toast.LENGTH_SHORT).show()
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            return
        }

        if (!ShizukuAutoHelper.isBatteryOptimizationIgnored(this)) {
            ShizukuAutoHelper.requestIgnoreBatteryOptimization(this)
            return
        }

        ShizukuAutoHelper.requestBinderAsync(this) { connected ->
            if (!connected) {
                ShizukuAutoHelper.openShizukuApp(this)
            } else if (!ShizukuAutoHelper.hasShizukuPermission()) {
                checkAndRequestShizukuPermission()
            } else {
                Toast.makeText(this, "Semua sistem & settingan sudah optimal!", Toast.LENGTH_SHORT).show()
            }
            updateUi()
        }
    }

    private fun checkAndRequestShizukuPermission() {
        if (!ShizukuAutoHelper.isShizukuRunning()) return
        try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(1001)
            }
        } catch (_: Exception) {
        }
    }

    private fun requestRuntimePermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 100)
        }
    }

    private fun sendServiceCommand(actionName: String) {
        val intent = Intent(this, EqForegroundService::class.java).apply {
            action = actionName
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun updateUi() {
        val eqOn = CarEqManager.isEqEnabled
        val loudText = if (CarEqManager.isLoudnessEnabled) "ON" else "OFF"

        eqStatusText.text = if (eqOn) {
            "33-Band EQ: MENYALA (Loudness: $loudText)"
        } else {
            "33-Band EQ: MATI"
        }
        eqToggleButton.text = if (eqOn) "Matikan EQ" else "Nyalakan EQ"
        loudnessToggleButton.text = if (CarEqManager.isLoudnessEnabled) {
            "Loudness: MENYALA (Klik untuk Matikan)"
        } else {
            "Loudness: MATI (Klik untuk Nyalakan)"
        }

        val installed = ShizukuAutoHelper.isShizukuInstalled(this)
        val running = ShizukuAutoHelper.isShizukuRunning()
        val granted = ShizukuAutoHelper.hasShizukuPermission()
        val notifOk = ShizukuAutoHelper.isNotificationListenerEnabled(this)
        val batteryOk = ShizukuAutoHelper.isBatteryOptimizationIgnored(this)
        val diag = ShizukuAutoHelper.lastBinderDiagnostic

        shizukuStatusText.text = when {
            !installed -> "Shizuku: TIDAK TERINSTAL"
            !running -> if (diag.isNotEmpty()) "Shizuku: $diag" else "Shizuku: MENGHUBUNGKAN..."
            !granted -> "Shizuku: MENUNGGU IZIN POP-UP"
            else -> "Shizuku: TERHUBUNG (Silent Skip ~0.4s Aktif)"
        }

        settingStatusText.text =
            "Notifikasi Spotify: ${if (notifOk) "OK" else "BELUM"} • Baterai Latar: ${if (batteryOk) "OK" else "BELUM"}"

        autoFixButton.text = when {
            !installed -> "Auto-Download & Instal Shizuku"
            !notifOk -> "1. Benerin Izin Notifikasi Spotify"
            !batteryOk -> "2. Benerin Settingan Baterai"
            !running -> "3. Buka Shizuku Otomatis"
            !granted -> "4. Izinkan Koneksi Shizuku"
            else -> "Semua Settingan Sudah Benar ✓"
        }
    }
}
