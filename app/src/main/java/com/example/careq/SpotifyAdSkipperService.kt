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
import android.view.KeyEvent
import kotlin.concurrent.thread

class SpotifyAdSkipperService : NotificationListenerService() {

    companion object {
        var isSkipperEnabled: Boolean = true
        private val SPOTIFY_PACKAGES = setOf("com.spotify.music", "com.spotify.lite")
        private val AD_KEYWORDS = listOf("advertisement", "iklan", "spotify free", "sponsored")

        @Volatile
        private var lastSkipTimestamp = 0L

        fun skipNow(context: Context, specificPackage: String? = null) {
            val now = System.currentTimeMillis()
            if (now - lastSkipTimestamp < 3500L) return
            lastSkipTimestamp = now

            val appContext = context.applicationContext
            BuiltInAdbHelper.startDiscovery(appContext)

            val pkg = specificPackage ?: when {
                appContext.packageManager.getLaunchIntentForPackage("com.spotify.music") != null -> "com.spotify.music"
                appContext.packageManager.getLaunchIntentForPackage("com.spotify.lite") != null -> "com.spotify.lite"
                else -> "com.spotify.music"
            }

            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

            if (BuiltInAdbHelper.connectPort > 0) {
                thread {
                    try {
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)

                        val bootCmd = """
                            am force-stop $pkg
                            sleep 0.45
                            am start-foreground-service -n $pkg/com.spotify.music.libs.mediabrowserservice.SpotifyMediaBrowserService >/dev/null 2>&1 || am startservice -n $pkg/com.spotify.music.libs.mediabrowserservice.SpotifyMediaBrowserService >/dev/null 2>&1 || true
                            sleep 0.45
                            cmd media_session dispatch play >/dev/null 2>&1 || true
                            input keyevent 126 >/dev/null 2>&1 || true
                        """.trimIndent()

                        BuiltInAdbHelper.runShellCommand(bootCmd)

                        for (attempt in 1..6) {
                            Thread.sleep(450L)
                            if (audioManager.isMusicActive) {
                                Log.d("SpotifyAdSkipper", "Lagu berhasil lanjut play pada percobaan ke-$attempt")
                                break
                            }
                            BuiltInAdbHelper.runShellCommand(
                                "cmd media_session dispatch play >/dev/null 2>&1 || true; input keyevent 126 >/dev/null 2>&1 || true"
                            )
                            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
                        }
                    } finally {
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                    }
                }
            } else {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        BuiltInAdbHelper.startDiscovery(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()

        // Deteksi otomatis kode pairing 6 digit jika sistem memunculkannya di notifikasi
        if (pkg != packageName && pkg !in SPOTIFY_PACKAGES) {
            if (!BuiltInAdbHelper.isConnected && BuiltInAdbHelper.pairingPort > 0) {
                BuiltInAdbHelper.tryAutoPairFromText(applicationContext, "$title $text")
            }
            return
        }

        if (!isSkipperEnabled) return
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
            skipNow(applicationContext, pkg)
        } else if (title.isNotEmpty() || metaTitle.isNotEmpty()) {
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
