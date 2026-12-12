package com.example.careq

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var eqStatusText: TextView
    private lateinit var eqToggleButton: Button
    private lateinit var loudnessToggleButton: Button
    private lateinit var adbStatusText: TextView
    private lateinit var portInfoText: TextView
    private lateinit var settingStatusText: TextView
    private lateinit var openDevSettingsButton: Button
    private lateinit var pairingCodeInput: EditText
    private lateinit var pairConnectButton: Button
    private lateinit var permissionFixButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestRuntimePermissions()
        BuiltInAdbHelper.startDiscovery(this)

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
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

        adbStatusText = TextView(this).apply {
            textSize = 17f
            gravity = Gravity.CENTER
            setPadding(0, 36, 0, 6)
        }

        portInfoText = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }

        settingStatusText = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 16)
        }

        openDevSettingsButton = Button(this).apply {
            text = "1. Buka Opsi Developer (Wireless Debugging)"
            setOnClickListener {
                Toast.makeText(
                    this@MainActivity,
                    "Nyalakan Wireless Debugging -> Pasangkan perangkat dengan kode penyambungan",
                    Toast.LENGTH_LONG
                ).show()
                BuiltInAdbHelper.openWirelessDebuggingSettings(this@MainActivity)
            }
        }

        pairingCodeInput = EditText(this).apply {
            hint = "Masukkan 6 Digit Kode Pairing"
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
            setPadding(24, 24, 24, 24)
        }

        pairConnectButton = Button(this).apply {
            text = "2. Pair & Hubungkan Otomatis"
            setOnClickListener {
                val code = pairingCodeInput.text.toString()
                isEnabled = false
                BuiltInAdbHelper.pairAndConnect(this@MainActivity, code) { ok, msg ->
                    isEnabled = true
                    if (ok) pairingCodeInput.setText("")
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    updateUi()
                }
            }
        }

        permissionFixButton = Button(this).apply {
            setOnClickListener {
                if (!BuiltInAdbHelper.isNotificationListenerEnabled(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } else if (!BuiltInAdbHelper.isBatteryOptimizationIgnored(this@MainActivity)) {
                    BuiltInAdbHelper.requestIgnoreBatteryOptimization(this@MainActivity)
                } else if (BuiltInAdbHelper.isConnected) {
                    BuiltInAdbHelper.applyUnrestrictedBattery(this@MainActivity) {
                        Toast.makeText(
                            this@MainActivity,
                            "Baterai Unrestricted diterapkan otomatis!",
                            Toast.LENGTH_SHORT
                        ).show()
                        updateUi()
                    }
                } else {
                    BuiltInAdbHelper.verifyConnectionAsync(this@MainActivity) { ok ->
                        Toast.makeText(
                            this@MainActivity,
                            if (ok) "Koneksi ADB Mandiri Aktif!" else "Belum tersambung, lakukan Pair dulu.",
                            Toast.LENGTH_SHORT
                        ).show()
                        updateUi()
                    }
                }
            }
        }

        layout.addView(eqStatusText)
        layout.addView(eqToggleButton)
        layout.addView(loudnessToggleButton)
        layout.addView(adbStatusText)
        layout.addView(portInfoText)
        layout.addView(settingStatusText)
        layout.addView(openDevSettingsButton)
        layout.addView(pairingCodeInput)
        layout.addView(pairConnectButton)
        layout.addView(permissionFixButton)

        scrollView.addView(layout)
        setContentView(scrollView)

        sendServiceCommand(EqForegroundService.ACTION_START)
        updateUi()
    }

    override fun onResume() {
        super.onResume()
        CarEqManager.onStateChanged = {
            runOnUiThread { updateUi() }
        }
        BuiltInAdbHelper.onStateChanged = {
            runOnUiThread { updateUi() }
        }
        BuiltInAdbHelper.startDiscovery(this)
        BuiltInAdbHelper.verifyConnectionAsync(this)
        updateUi()
    }

    override fun onPause() {
        CarEqManager.onStateChanged = null
        BuiltInAdbHelper.onStateChanged = null
        super.onPause()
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
        if (!::eqStatusText.isInitialized) return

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

        val connected = BuiltInAdbHelper.isConnected
        val pPort = BuiltInAdbHelper.pairingPort
        val cPort = BuiltInAdbHelper.connectPort

        adbStatusText.text = if (connected) {
            "ADB Mandiri (1 APK): TERHUBUNG ✓"
        } else {
            "ADB Mandiri (1 APK): ${BuiltInAdbHelper.statusMessage}"
        }

        val pText = if (pPort > 0) "Terdeteksi ($pPort)" else "Belum buka layar kode"
        val cText = if (cPort > 0) "Aktif ($cPort)" else "Mati"
        portInfoText.text = "Port Pairing: $pText • Wireless Debug: $cText"

        val notifOk = BuiltInAdbHelper.isNotificationListenerEnabled(this)
        val batteryOk = BuiltInAdbHelper.isBatteryOptimizationIgnored(this)
        settingStatusText.text =
            "Notifikasi Spotify: ${if (notifOk) "OK ✓" else "BELUM"} • Baterai Unrestricted: ${if (batteryOk) "OK ✓" else "BELUM"}"

        permissionFixButton.text = when {
            !notifOk -> "Aktifkan Izin Notifikasi Spotify"
            !batteryOk -> "Izinkan Baterai Unrestricted"
            connected -> "Cek Ulang Koneksi & Baterai ✓"
            else -> "Refresh Status Koneksi"
        }
    }
}
