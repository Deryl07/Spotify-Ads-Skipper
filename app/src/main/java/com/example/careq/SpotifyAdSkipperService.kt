package com.example.careq

import android.app.Notification
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class SpotifyAdSkipperService : NotificationListenerService() {

    companion object {
        var isSkipperEnabled: Boolean = true
        private val SPOTIFY_PACKAGES = setOf("com.spotify.music", "com.spotify.lite")
        private val AD_KEYWORDS = listOf("advertisement", "iklan", "spotify free", "sponsored")
    }

    private var lastTriggerTime = 0L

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
            val now = System.currentTimeMillis()
            if (now - lastTriggerTime < 5000L) return
            lastTriggerTime = now

            if (SpotifyForceStopService.instance != null) {
                Log.d("SpotifyAdSkipper", "Iklan terdeteksi -> Jalankan Auto Force-Stop bawaan")
                SpotifyForceStopService.triggerForceStopAndRestart(this, pkg)
            } else {
                // Fallback mute jika izin Accessibility belum diaktifkan
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                controller?.transportControls?.skipToNext()
            }
        } else if (title.isNotEmpty() || metaTitle.isNotEmpty()) {
            SpotifyForceStopService.unmuteAudio(this)
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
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
}
