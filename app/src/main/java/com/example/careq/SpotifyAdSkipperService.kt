package com.example.careq

import android.app.Notification
import android.content.Context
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
            if (now - lastSkipTimestamp < 2500L) return
            lastSkipTimestamp = now

            val appContext = context.applicationContext
            val pkg = specificPackage ?: when {
                appContext.packageManager.getLaunchIntentForPackage("com.spotify.music") != null -> "com.spotify.music"
                appContext.packageManager.getLaunchIntentForPackage("com.spotify.lite") != null -> "com.spotify.lite"
                else -> "com.spotify.music"
            }

            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

            thread {
                // Pastikan binder Shizuku tersambung meski aplikasi utama sedang tertutup
                if (!ShizukuAutoHelper.isShizukuRunning()) {
                    ShizukuAutoHelper.requestBinderSync(appContext)
                    Thread.sleep(100L)
                }

                if (ShizukuAutoHelper.hasShizukuPermission()) {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)

                    val cmd = """
                        am force-stop $pkg
                        sleep 0.12
                        am start-foreground-service -n $pkg/com.spotify.music.libs.mediabrowserservice.SpotifyMediaBrowserService >/dev/null 2>&1 || am startservice -n $pkg/com.spotify.music.libs.mediabrowserservice.SpotifyMediaBrowserService >/dev/null 2>&1 || true
                        sleep 0.25
                        cmd media_session dispatch play >/dev/null 2>&1 || input keyevent 126
                    """.trimIndent()

                    ShizukuAutoHelper.runShellCommand(cmd)

                    Handler(Looper.getMainLooper()).postDelayed({
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                        if (!audioManager.isMusicActive) {
                            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
                        }
                        Log.d("SpotifyAdSkipper", "Iklan di-skip bersih di background (~400ms)")
                    }, 150L)
                } else {
                    Handler(Looper.getMainLooper()).post {
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
                    }
                }
            }
        }
    }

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
