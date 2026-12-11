package com.example.careq

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.KeyEvent
import rikka.shizuku.Shizuku

class SpotifyAdSkipperService : NotificationListenerService() {

    companion object {
        var isSkipperEnabled: Boolean = true
        private val SPOTIFY_PACKAGES = setOf("com.spotify.music", "com.spotify.lite")
        private val AD_KEYWORDS = listOf(
            "advertisement",
            "iklan",
            "spotify free",
            "sponsored"
        )
    }

    private var isMutedByAd = false
    private var lastSkipTimestamp = 0L
    private val handler = Handler(Looper.getMainLooper())

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (!isSkipperEnabled || sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg !in SPOTIFY_PACKAGES) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        @Suppress("DEPRECATION")
        val token = extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
        val controller = token?.let { MediaController(this, it) }
        val metadata = controller?.metadata

        val metaTitle = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        val metaArtist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
        val durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L

        val isAd = detectSpotifyAd(title, text, subText, metaTitle, metaArtist, durationMs)

        if (isAd) {
            handleAdDetected(pkg, controller)
        } else if (title.isNotEmpty() || metaTitle.isNotEmpty()) {
            restoreAudioAfterAd()
        }
    }

    private fun detectSpotifyAd(
        title: String,
        text: String,
        subText: String,
        metaTitle: String,
        metaArtist: String,
        durationMs: Long
    ): Boolean {
        val combined = "$title | $text | $subText | $metaTitle | $metaArtist".lowercase()
        if (AD_KEYWORDS.any { combined.contains(it) }) return true
        if (title.equals("Spotify", ignoreCase = true) && text.isEmpty()) return true
        if (durationMs in 1L..31000L && metaArtist.isEmpty()) return true
        return false
    }

    private fun handleAdDetected(spotifyPackage: String, controller: MediaController?) {
        val now = System.currentTimeMillis()
        if (now - lastSkipTimestamp < 4000L) return
        lastSkipTimestamp = now

        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        // Jika Shizuku aktif & diizinkan -> Force-Stop Spotify langsung lewat Shizuku
        if (hasShizukuPermission()) {
            Log.d("SpotifyAdSkipper", "Iklan terdeteksi -> Force-stop via Shizuku")
            runShizukuCommand("am force-stop $spotifyPackage")

            handler.postDelayed({
                val launchIntent = packageManager.getLaunchIntentForPackage(spotifyPackage)
                launchIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (launchIntent != null) {
                    startActivity(launchIntent)
                }

                handler.postDelayed({
                    audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                    audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
                }, 900L)
            }, 500L)
            return
        }

        // Fallback jika Shizuku belum nyala: mute suara + skip
        if (!isMutedByAd) {
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
            isMutedByAd = true
        }
        controller?.transportControls?.skipToNext()
    }

    private fun restoreAudioAfterAd() {
        if (!isMutedByAd) return
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        isMutedByAd = false
    }

    private fun hasShizukuPermission(): Boolean {
        return try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    private fun runShizukuCommand(command: String) {
        try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            process.waitFor()
        } catch (e: Exception) {
            Log.e("SpotifyAdSkipper", "Gagal eksekusi Shizuku: ${e.message}")
        }
    }
}
