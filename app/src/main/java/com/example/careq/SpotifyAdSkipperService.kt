package com.example.careq

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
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
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var lastSkipTimestamp = 0L

        fun skipNow(context: Context, specificPackage: String? = null) {
            val now = System.currentTimeMillis()
            if (now - lastSkipTimestamp < 5000L) return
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
                val browserComponent = resolveMediaBrowserService(appContext, pkg)
                val buttonReceiverComponent = resolveMediaButtonReceiver(appContext, pkg)

                thread {
                    var activeBrowser: MediaBrowser? = null
                    try {
                        // 1. Mute suara iklan seketika
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)

                        // 2. Force-stop Spotify di balik layar
                        BuiltInAdbHelper.runShellCommand("am force-stop $pkg")
                        Thread.sleep(450L)

                        // 3. Bangunkan layanan audio Spotify secara eksplisit
                        val wakeCommands = StringBuilder()
                        if (browserComponent != null) {
                            val flatService = browserComponent.flattenToShortString()
                            wakeCommands.append("am start-foreground-service -n $flatService >/dev/null 2>&1 || am startservice -n $flatService >/dev/null 2>&1 || true\n")
                        }
                        if (buttonReceiverComponent != null) {
                            val flatReceiver = buttonReceiverComponent.flattenToShortString()
                            wakeCommands.append("am broadcast -a android.intent.action.MEDIA_BUTTON -n $flatReceiver >/dev/null 2>&1 || true\n")
                        }
                        wakeCommands.append("cmd media_session dispatch play >/dev/null 2>&1 || true\n")
                        wakeCommands.append("input keyevent 126 >/dev/null 2>&1 || true")

                        BuiltInAdbHelper.runShellCommand(wakeCommands.toString())

                        // 4. Hubungkan MediaBrowser resmi Android ke service Spotify & panggil transportControls.play()
                        if (browserComponent != null) {
                            mainHandler.post {
                                try {
                                    var browserRef: MediaBrowser? = null
                                    val callback = object : MediaBrowser.ConnectionCallback() {
                                        override fun onConnected() {
                                            try {
                                                val token = browserRef?.sessionToken ?: return
                                                val controller = MediaController(appContext, token)
                                                controller.transportControls.play()
                                                Log.d("SpotifyAdSkipper", "MediaBrowser terhubung -> transportControls.play()")
                                            } catch (e: Exception) {
                                                Log.e("SpotifyAdSkipper", "Gagal play via MediaBrowser : ${e.message}")
                                            }
                                        }
                                    }
                                    browserRef = MediaBrowser(appContext, browserComponent, callback, null)
                                    activeBrowser = browserRef
                                    browserRef.connect()
                                } catch (e: Exception) {
                                    Log.e("SpotifyAdSkipper", "Gagal init MediaBrowser : ${e.message}")
                                }
                            }
                        }

                        // 5. Loop cek sesi Spotify & paksa PLAY sampai musik benar-benar berputar
                        var isPlayingConfirmed = false
                        for (attempt in 1..6) {
                            Thread.sleep(450L)

                            val sessionPlaying = triggerPlayOnSpotifySession(appContext, pkg)
                            if (audioManager.isMusicActive || sessionPlaying) {
                                isPlayingConfirmed = true
                                Log.d("SpotifyAdSkipper", "Lagu berhasil lanjut play pada percobaan ke-$attempt")
                                break
                            }

                            BuiltInAdbHelper.runShellCommand(
                                "cmd media_session dispatch play >/dev/null 2>&1 || true; input keyevent 126 >/dev/null 2>&1 || true"
                            )
                            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
                        }

                        // 6. Fallback terakhir jika ColorOS menahan background start: buka singkat, play, lalu kembali ke Home
                        if (!isPlayingConfirmed && !audioManager.isMusicActive) {
                            Log.d("SpotifyAdSkipper", "Menjalankan fallback quick-wake Spotify")
                            BuiltInAdbHelper.runShellCommand(
                                "monkey -p $pkg -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true"
                            )
                            Thread.sleep(900L)
                            triggerPlayOnSpotifySession(appContext, pkg)
                            BuiltInAdbHelper.runShellCommand(
                                "cmd media_session dispatch play >/dev/null 2>&1 || true; input keyevent 126 >/dev/null 2>&1 || true"
                            )
                            Thread.sleep(350L)
                            BuiltInAdbHelper.runShellCommand("input keyevent 3 >/dev/null 2>&1 || true")
                        }
                    } finally {
                        mainHandler.post {
                            try {
                                activeBrowser?.disconnect()
                            } catch (_: Exception) {
                            }
                        }
                        audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                    }
                }
            } else {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
            }
        }

        private fun resolveMediaBrowserService(context: Context, pkg: String): ComponentName? {
            return try {
                val intent = Intent("android.media.browse.MediaBrowserService").setPackage(pkg)
                val info = context.packageManager.queryIntentServices(intent, 0).firstOrNull()?.serviceInfo
                if (info != null) ComponentName(info.packageName, info.name) else null
            } catch (_: Exception) {
                null
            }
        }

        private fun resolveMediaButtonReceiver(context: Context, pkg: String): ComponentName? {
            return try {
                val intent = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
                val info = context.packageManager.queryBroadcastReceivers(intent, 0).firstOrNull()?.activityInfo
                if (info != null) ComponentName(info.packageName, info.name) else null
            } catch (_: Exception) {
                null
            }
        }

        private fun triggerPlayOnSpotifySession(context: Context, pkg: String): Boolean {
            return try {
                val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                val listenerComponent = ComponentName(context, SpotifyAdSkipperService::class.java)
                val controllers = msm.getActiveSessions(listenerComponent)
                val spotifyController = controllers.firstOrNull { it.packageName == pkg } ?: return false

                val state = spotifyController.playbackState?.state
                if (state == PlaybackState.STATE_PLAYING) {
                    return true
                }
                spotifyController.transportControls.play()
                false
            } catch (_: Exception) {
                false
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
