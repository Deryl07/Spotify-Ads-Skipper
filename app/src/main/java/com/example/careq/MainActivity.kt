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
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import rikka.shizuku.Shizuku

class MainActivity : AppCompatActivity() {

    private lateinit var eqStatusText: TextView
    private lateinit var eqToggleButton: Button
    private lateinit var shizukuStatusText: TextView
    private lateinit var shizukuActionButton: Button
    private lateinit var skipperStatusText: TextView
    private lateinit var skipperPermButton: Button
    private var isEqActive = false

    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == 1001 && grantResult == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Shizuku Terhubung!", Toast.LENGTH_SHORT).show()
            }
            updateUi()
        }

    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener {
        checkAndRequestShizuku()
        updateUi()
    }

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
                if (isEqActive) stopEqService() else startEqService()
            }
        }

        shizukuStatusText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 40, 0, 12)
        }

        shizukuActionButton = Button(this).apply {
            setOnClickListener {
                if (isShizukuRunning()) {
                    checkAndRequestShizuku()
                } else {
                    val launchShizuku = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    if (launchShizuku != null) {
                        startActivity(launchShizuku)
                    } else {
                        Toast.makeText(this@MainActivity, "Aplikasi Shizuku tidak terinstal", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        skipperStatusText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 40, 0, 12)
        }

        skipperPermButton = Button(this).apply {
            text = "Aktifkan Izin Notifikasi Spotify"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        }

        layout.addView(eqStatusText)
        layout.addView(eqToggleButton)
        layout.addView(shizukuStatusText)
        layout.addView(shizukuActionButton)
        layout.addView(skipperStatusText)
        layout.addView(skipperPermButton)
        setContentView(layout)

        // Otomatis nyalakan EQ 33-Band & hubungkan Shizuku saat APK dibuka
        startEqService()
        checkAndRequestShizuku()
    }

    override fun onResume() {
        super.onResume()
        checkAndRequestShizuku()
        updateUi()
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        Shizuku.removeBinderReceivedListener(shizukuBinderListener)
        super.onDestroy()
    }

    private fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Exception) {
            false
        }
    }

    private fun checkAndRequestShizuku() {
        if (!isShizukuRunning()) return
        try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(1001)
            }
        } catch (_: Exception) {
        }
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
        eqStatusText.text = if (isEqActive) "33-Band EQ: MENYALA" else "33-Band EQ: MATI"
        eqToggleButton.text = if (isEqActive) "Matikan EQ" else "Nyalakan EQ"

        val shizukuRunning = isShizukuRunning()
        val shizukuGranted = shizukuRunning && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }

        shizukuStatusText.text = when {
            shizukuGranted -> "Shizuku: TERHUBUNG (Siap Force-Stop Iklan)"
            shizukuRunning -> "Shizuku: NYALA (Menunggu Izin)"
            else -> "Shizuku: BELUM NYALA"
        }
        shizukuActionButton.text = when {
            shizukuGranted -> "Shizuku Sudah Aktif"
            shizukuRunning -> "Izinkan Shizuku Sekarang"
            else -> "Buka Aplikasi Shizuku"
        }

        val hasNotifPerm = isNotificationServiceEnabled()
        skipperStatusText.text = if (hasNotifPerm) {
            "Deteksi Iklan Spotify: AKTIF"
        } else {
            "Deteksi Iklan Spotify: BELUM AKTIF"
        }
    }
}
