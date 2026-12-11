package com.example.careq

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class SpotifyForceStopService : AccessibilityService() {

    companion object {
        var instance: SpotifyForceStopService? = null
            private set

        private var pendingPackage: String? = null
        private var clickedFirstButton = false
        private var lastClickTimestamp = 0L
        private var isAudioMuted = false
        private val mainHandler = Handler(Looper.getMainLooper())

        fun triggerForceStopAndRestart(context: Context, spotifyPackage: String) {
            if (pendingPackage != null) return

            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (!isAudioMuted) {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                isAudioMuted = true
            }

            pendingPackage = spotifyPackage
            clickedFirstButton = false
            lastClickTimestamp = 0L

            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$spotifyPackage")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(intent)

            // Pengaman: batalkan & kembalikan suara otomatis jika lebih dari 6 detik
            mainHandler.postDelayed({
                if (pendingPackage != null) {
                    finishAndRestoreAudio(context.applicationContext, spotifyPackage, relaunch = false)
                }
            }, 6000L)
        }

        private fun finishAndRestoreAudio(context: Context, spotifyPackage: String, relaunch: Boolean) {
            pendingPackage = null
            clickedFirstButton = false

            if (relaunch) {
                mainHandler.postDelayed({
                    val launchIntent = context.packageManager.getLaunchIntentForPackage(spotifyPackage)
                    launchIntent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    if (launchIntent != null) {
                        context.startActivity(launchIntent)
                    }

                    mainHandler.postDelayed({
                        unmuteAudio(context)
                        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
                        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
                    }, 900L)
                }, 350L)
            } else {
                unmuteAudio(context)
            }
        }

        fun unmuteAudio(context: Context) {
            if (!isAudioMuted) return
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            isAudioMuted = false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val targetPkg = pendingPackage ?: return
        val root = rootInActiveWindow ?: return

        val now = System.currentTimeMillis()
        if (now - lastClickTimestamp < 300L) return

        if (!clickedFirstButton) {
            // Tahap 1: Cari & klik tombol "Paksa berhenti" / "Force stop" di halaman Info Aplikasi
            val stopNode = findClickableNodeByText(root, listOf("paksa berhenti", "force stop", "paksa tutup"))
            if (stopNode != null) {
                lastClickTimestamp = now
                clickedFirstButton = true
                performNodeClick(stopNode)
                Log.d("SpotifyForceStop", "Klik tombol Paksa Berhenti tahap 1")
            }
        } else {
            // Tahap 2: Cari & klik tombol konfirmasi di dialog pop-up
            val confirmById = root.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull()
            val confirmNode = confirmById ?: findClickableNodeByText(
                root,
                listOf("paksa berhenti", "force stop", "ok", "ya"),
                requireDialogContext = true
            )

            if (confirmNode != null) {
                lastClickTimestamp = now
                performNodeClick(confirmNode)
                Log.d("SpotifyForceStop", "Klik konfirmasi Paksa Berhenti tahap 2")
                finishAndRestoreAudio(applicationContext, targetPkg, relaunch = true)
            }
        }
    }

    private fun findClickableNodeByText(
        node: AccessibilityNodeInfo?,
        keywords: List<String>,
        requireDialogContext: Boolean = false
    ): AccessibilityNodeInfo? {
        if (node == null) return null

        val text = node.text?.toString()?.trim()?.lowercase().orEmpty()
        val desc = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()

        if (keywords.any { text == it || desc == it }) {
            val clickableTarget = findClickableParent(node)
            if (clickableTarget != null && clickableTarget.isEnabled) {
                if (!requireDialogContext || isInsideDialog(clickableTarget)) {
                    return clickableTarget
                }
            }
        }

        for (i in 0 until node.childCount) {
            val found = findClickableNodeByText(node.getChild(i), keywords, requireDialogContext)
            if (found != null) return found
        }
        return null
    }

    private fun findClickableParent(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var current = node
        while (current != null) {
            if (current.isClickable) return current
            current = current.parent
        }
        return null
    }

    private fun isInsideDialog(node: AccessibilityNodeInfo?): Boolean {
        var current = node
        while (current != null) {
            val cls = current.className?.toString()?.lowercase().orEmpty()
            if (cls.contains("dialog") || cls.contains("alert") || cls.contains("sheet")) {
                return true
            }
            current = current.parent
        }
        return false
    }

    private fun performNodeClick(node: AccessibilityNodeInfo) {
        if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            node.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }
}
