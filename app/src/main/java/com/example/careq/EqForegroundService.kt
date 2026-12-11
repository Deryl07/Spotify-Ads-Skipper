package com.example.careq

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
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
            "Aktif di semua aplikasi • Kontrol cepat di bawah"
        } else {
            "Ketuk Nyalakan EQ untuk mengaktifkan kembali"
        }

        // Ketuk badan notifikasi untuk buka aplikasi
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Tombol 1 di Notifikasi: Nyalakan / Matikan EQ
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

        // Tombol 2 di Notifikasi: Skip / Force-Stop Spotify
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
