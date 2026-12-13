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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class SpotifyAdSkipperService : NotificationListenerService() {

    companion object {
        var isSkipperEnabled: Boolean = true
        private val SPOTIFY_PACKAGES = setOf("com.spotify.music", "com.spotify.lite")
        private val AD_KEYWORDS = listOf("advertisement", "iklan", "spotify free", "sponsored")
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var lastSkipTimestamp = 0L

        @Volatile
        private var lastNotificationSignature = ""

        @Volatile
        private var lastNotificationTime = 0L

        fun skipNow(context: Context, specificPackage: String? = null) {
            val now = System.currentTimeMillis()
            if (now - lastSkipTimestamp < 5500L) return
            lastSkipTimestamp = now

            val appContext = context.applicationContext
            val pkg = specificPackage ?: when {
                appContext.packageManager.getLaunchIntentForPackage("com.spotify.music") != null -> "com.spotify.music"
                appContext.packageManager.getLaunchIntentForPackage("com.spotify.lite") != null -> "com.spotify.lite"
                else -> "com.spotify.music"
            }

            val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val browserComponent = resolveMediaBrowserService(appContext, pkg)
            val buttonReceiverComponent = resolveMediaButtonReceiver(appContext, pkg)

            thread {
                var activeBrowser: MediaBrowser? = null
                var activeController: MediaController? = null
                val browserConnected = AtomicBoolean(false)

                fun connectMediaBrowserInBackground() {
                    if (browserComponent == null) return
                    mainHandler.post {
                        try {
                            try {
                                activeBrowser?.disconnect()
                            } catch (_: Exception) {
                            }

                            var browserRef: MediaBrowser? = null
                            val callback = object : MediaBrowser.ConnectionCallback() {
                                override fun onConnected() {
                                    try {
                                        browserConnected.set(true)
                                        val token = browserRef?.sessionToken ?: return
                                        val controller = MediaController(appContext, token)
                                        activeController = controller
                                        controller.transportControls.prepare()
                                        mainHandler.postDelayed({
                                            try {
                                                controller.transportControls.play()
                                            } catch (_: Exception) {
                                            }
                                        }, 250L)
                                        Log.d("SpotifyAdSkipper", "MediaBrowser terhubung di latar belakang -> prepare + play()")
                                    } catch (e: Exception) {
                                        Log.e("SpotifyAdSkipper", "Gagal play via MediaBrowser : ${e.message}")
                                    }
                                }

                                override fun onConnectionSuspended() {
                                    browserConnected.set(false)
                                }

                                override fun onConnectionFailed() {
                                    browserConnected.set(false)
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

                try {
                    // 1. Mute suara iklan seketika
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)

                    if (BuiltInAdbHelper.connectPort <= 0) {
                        mainHandler.post { BuiltInAdbHelper.restartDiscovery(appContext) }
                        for (i in 0 until 8) {
                            Thread.sleep(250L)
                            if (BuiltInAdbHelper.connectPort > 0) break
                        }
                    }

                    if (BuiltInAdbHelper.connectPort > 0) {
                        // 2. Force-stop Spotify di balik layar
                        BuiltInAdbHelper.runShellCommand("am force-stop $pkg")
                        Thread.sleep(500L)

                        // 3. Beri whitelist latar belakang SETELAH force-stop agar tidak terhapus
                        BuiltInAdbHelper.runShellCommand(
                            "cmd deviceidle tempwhitelist -d 15000 $pkg >/dev/null 2>&1 || true; " +
                            "am set-inactive $pkg false >/dev/null 2>&1 || true; " +
                            "am set-standby-bucket $pkg active >/dev/null 2>&1 || true"
                        )

                        // 4. Kirim broadcast MEDIA_BUTTON dengan KeyEvent PLAY + FLAG_INCLUDE_STOPPED_PACKAGES
                        sendMediaPlayBroadcast(appContext, pkg, buttonReceiverComponent)

                        // 5. Hubungkan juga MediaBrowser di latar belakang
                        connectMediaBrowserInBackground()

                        // 6. Pantau sesi audio di latar belakang hingga lagu berikutnya benar-benar berputar
                        for (attempt in 1..15) {
                            Thread.sleep(450L)

                            val controllerPlaying = activeController?.playbackState?.state == PlaybackState.STATE_PLAYING
                            val sessionPlaying = triggerPlayOnSpotifySession(appContext, pkg)
                            if (audioManager.isMusicActive || controllerPlaying || sessionPlaying) {
                                Log.d("SpotifyAdSkipper", "Lagu lanjut play di latar belakang (percobaan ke-$attempt)")
                                break
                            }

                            if (attempt == 3 || attempt == 7 || attempt == 11) {
                                sendMediaPlayBroadcast(appContext, pkg, buttonReceiverComponent)
                            }

                            if (browserComponent != null && !browserConnected.get() && attempt % 4 == 0) {
                                connectMediaBrowserInBackground()
                            }

                            mainHandler.post {
                                try {
                                    activeController?.transportControls?.play()
                                } catch (_: Exception) {
                                }
                            }

                            BuiltInAdbHelper.runShellCommand(
                                "cmd media_session dispatch play >/dev/null 2>&1 || true"
                            )
                        }
                    } else {
                        sendMediaPlayBroadcast(appContext, pkg, buttonReceiverComponent)
                        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
                        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_NEXT))
                    }
                } finally {
                    audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                    Thread.sleep(1500L)
                    mainHandler.post {
                        try {
                            activeBrowser?.disconnect()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }

        private fun sendMediaPlayBroadcast(context: Context, pkg: String, receiver: ComponentName?) {
            val events = listOf(
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY),
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY)
            )
            for (event in events) {
                val intent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                    if (receiver != null) {
                        component = receiver
                    } else {
                        setPackage(pkg)
                    }
                    putExtra(Intent.EXTRA_KEY_EVENT, event)
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                }
                try {
                    context.sendBroadcast(intent)
                } catch (e: Exception) {
                    Log.e("SpotifyAdSkipper", "Gagal kirim MEDIA_BUTTON : ${e.message}")
                }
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

        if (pkg !in SPOTIFY_PACKAGES) {
            if (pkg != packageName && !BuiltInAdbHelper.isConnected && BuiltInAdbHelper.pairingPort > 0) {
                val extras = sbn.notification?.extras ?: return
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
                BuiltInAdbHelper.tryAutoPairFromText(applicationContext, "$title $text")
            }
            return
        }

        if (!isSkipperEnabled) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        val signature = "$title|$text|$subText"
        val now = System.currentTimeMillis()
        if (signature == lastNotificationSignature && now - lastNotificationTime < 1500L) {
            return
        }
        lastNotificationSignature = signature
        lastNotificationTime = now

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
