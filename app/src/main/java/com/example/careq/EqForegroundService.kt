package com.example.careq

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.KeyEvent
import android.widget.Toast
import androidx.core.app.NotificationCompat

class EqForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "car_eq_channel"
        const val NOTIF_ID = 101
        const val ACTION_START = "ACTION_START_EQ"
        const val ACTION_STOP = "ACTION_STOP_EQ"
        const val ACTION_TOGGLE = "ACTION_TOGGLE_EQ"
        const val ACTION_SKIP_SPOTIFY = "ACTION_SKIP_SPOTIFY"
        const val ACTION_REFRESH_NOTIF = "ACTION_REFRESH_NOTIF"
    }

    private val handler = Handler(Looper.getMainLooper())
    private val refreshEqRunnable = Runnable {
        if (CarEqManager.isEqEnabled) {
            CarEqManager.refreshGlobalEq()
        }
    }

    private val audioRouteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == BluetoothDevice.ACTION_ACL_CONNECTED ||
                action == BluetoothDevice.ACTION_ACL_DISCONNECTED ||
                action == BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED ||
                action == AudioManager.ACTION_AUDIO_BECOMING_NOISY
            ) {
                // Tunggu 1.5 detik sampai routing audio Bluetooth selesai, lalu refresh EQ
                handler.removeCallbacks(refreshEqRunnable)
                handler.postDelayed(refreshEqRunnable, 1500L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(audioRouteReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(audioRouteReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()

        when (intent?.action) {
            ACTION_START -> {
                CarEqManager.enableGlobalEq()
            }
            ACTION_STOP -> {
                CarEqManager.disableAllEq()
            }
            ACTION_TOGGLE -> {
                if (CarEqManager.isEqEnabled) {
                    CarEqManager.disableAllEq()
                } else {
                    CarEqManager.enableGlobalEq()
                }
            }
            ACTION_SKIP_SPOTIFY -> {
                triggerManualSpotifySkip()
            }
            ACTION_REFRESH_NOTIF -> {
                // Hanya perbarui teks status di notifikasi
            }
            else -> {
                if (!CarEqManager.isEqEnabled) {
                    CarEqManager.enableGlobalEq()
                }
            }
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIF_ID, notification)

        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val eqOn = CarEqManager.isEqEnabled
        val loudOn = CarEqManager.isLoudnessEnabled

        val titleText = if (eqOn) {
            "33-Band EQ: MENYALA (Loudness ${if (loudOn) "ON" else "OFF"})"
        } else {
            "33-Band EQ: MATI (Audio Normal)"
        }

        val bodyText = if (eqOn) {
            "Aktif di semua aplikasi & Bluetooth • Kontrol di bawah"
        } else {
            "Ketuk Nyalakan EQ untuk mengaktifkan kembali"
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleIntent = Intent(this, EqForegroundService::class.java).apply {
            action = ACTION_TOGGLE
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            1,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleLabel = if (eqOn) "Matikan EQ" else "Nyalakan EQ"

        val skipIntent = Intent(this, EqForegroundService::class.java).apply {
            action = ACTION_SKIP_SPOTIFY
        }
        val skipPendingIntent = PendingIntent.getService(
            this,
            2,
            skipIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(titleText)
            .setContentText(bodyText)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, toggleLabel, togglePendingIntent)
            .addAction(android.R.drawable.ic_media_next, "Skip Spotify", skipPendingIntent)
            .build()
    }

    private fun triggerManualSpotifySkip() {
        val spotifyPkg = when {
            packageManager.getLaunchIntentForPackage("com.spotify.music") != null -> "com.spotify.music"
            packageManager.getLaunchIntentForPackage("com.spotify.lite") != null -> "com.spotify.lite"
            else -> "com.spotify.music"
        }

        if (SpotifyForceStopService.instance != null) {
            SpotifyForceStopService.triggerForceStopAndRestart(this, spotifyPkg)
        } else {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
            Toast.makeText(
                this,
                "Aktifkan Mesin Force-Stop di aplikasi agar skip paksa berjalan",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(refreshEqRunnable)
        try {
            unregisterReceiver(audioRouteReceiver)
        } catch (_: Exception) {
        }
        CarEqManager.disableAllEq()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Kontrol 33-Band EQ & Skip Spotify",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }
}
