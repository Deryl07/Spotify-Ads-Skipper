package com.example.careq

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import kotlin.concurrent.thread

object BuiltInAdbHelper {

    private const val SERVICE_PAIRING = "_adb-tls-pairing._tcp."
    private const val SERVICE_CONNECT = "_adb-tls-connect._tcp."
    private const val CHANNEL_ID = "adb_pairing_channel"
    private const val NOTIF_ID = 2026
    private const val SCAN_TIMEOUT_MS = 25_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var pairingHost: String = "127.0.0.1"
        private set

    @Volatile
    var pairingPort: Int = -1
        private set

    @Volatile
    var connectHost: String = "127.0.0.1"
        private set

    @Volatile
    var connectPort: Int = -1
        private set

    @Volatile
    var isConnected: Boolean = false
        private set

    @Volatile
    var statusMessage: String = "Belum terhubung ke Wireless Debugging"
        private set

    var onStateChanged: (() -> Unit)? = null

    private var savedAppContext: Context? = null
    private var nsdManager: NsdManager? = null
    private var pairingListener: NsdManager.DiscoveryListener? = null
    private var connectListener: NsdManager.DiscoveryListener? = null

    @Volatile
    private var isScanning = false

    @Volatile
    private var lastAutoTriedCode: String = ""

    @Volatile
    private var lastConnectError: String = ""

    private var lastRenderedNotifKey: String = ""

    private val stopScanRunnable = Runnable {
        if (isScanning) {
            Log.d("BuiltInAdbHelper", "Auto-stop mDNS scan untuk hemat baterai")
            stopDiscovery()
        }
    }

    fun startDiscovery(context: Context) {
        val appContext = context.applicationContext
        savedAppContext = appContext
        showPairingNotification(appContext)

        // Jika sudah terhubung, tidak perlu menyalakan radar Wi-Fi mDNS lagi
        if (isConnected && connectPort > 0) {
            stopDiscovery()
            return
        }

        startDiscoveryInternal(appContext)
    }

    fun restartDiscovery(context: Context) {
        val appContext = context.applicationContext
        savedAppContext = appContext
        stopDiscovery()
        startDiscoveryInternal(appContext)
    }

    private fun startDiscoveryInternal(appContext: Context) {
        if (isScanning) return
        val manager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsdManager = manager
        isScanning = true

        pairingListener = createDiscoveryListener(manager, isPairing = true)
        connectListener = createDiscoveryListener(manager, isPairing = false)

        try {
            manager.discoverServices(SERVICE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingListener)
        } catch (e: Exception) {
            Log.e("BuiltInAdbHelper", "Gagal scan pairing mDNS : ${e.message}")
        }

        try {
            manager.discoverServices(SERVICE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectListener)
        } catch (e: Exception) {
            Log.e("BuiltInAdbHelper", "Gagal scan connect mDNS : ${e.message}")
        }

        // Batasi pemindaian maksimal 25 detik agar tidak menguras baterai
        mainHandler.removeCallbacks(stopScanRunnable)
        mainHandler.postDelayed(stopScanRunnable, SCAN_TIMEOUT_MS)
    }

    fun stopDiscovery() {
        mainHandler.removeCallbacks(stopScanRunnable)
        val manager = nsdManager
        if (manager != null) {
            try {
                pairingListener?.let { manager.stopServiceDiscovery(it) }
            } catch (_: Exception) {
            }
            try {
                connectListener?.let { manager.stopServiceDiscovery(it) }
            } catch (_: Exception) {
            }
        }
        pairingListener = null
        connectListener = null
        isScanning = false
    }

    @Suppress("DEPRECATION")
    private fun createDiscoveryListener(
        manager: NsdManager,
        isPairing: Boolean
    ): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val hostObj = info.host
                        val hostAddr = if (hostObj is Inet4Address) {
                            hostObj.hostAddress ?: "127.0.0.1"
                        } else {
                            "127.0.0.1"
                        }
                        val port = info.port
                        if (port <= 0) return

                        if (isPairing) {
                            pairingHost = hostAddr
                            pairingPort = port
                            Log.d("BuiltInAdbHelper", "Port Pairing terdeteksi : $hostAddr:$port")
                        } else {
                            connectHost = hostAddr
                            connectPort = port
                            Log.d("BuiltInAdbHelper", "Port Connect terdeteksi : $hostAddr:$port")
                            if (!isConnected) {
                                verifyConnectionAsync()
                            } else {
                                stopDiscovery()
                            }
                        }
                        notifyUi()
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (isPairing) {
                    pairingPort = -1
                } else {
                    connectPort = -1
                    isConnected = false
                }
                notifyUi()
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
    }

    fun tryAutoPairFromText(context: Context, rawText: String) {
        if (isConnected || pairingPort <= 0) return
        val match = Regex("\\b(\\d{6})\\b").find(rawText) ?: return
        val code = match.groupValues[1]
        if (code == lastAutoTriedCode) return
        lastAutoTriedCode = code
        pairAndConnect(context.applicationContext, code, null) { _, _ -> }
    }

    fun pairAndConnect(
        context: Context,
        pairingCode: String,
        manualPairingPort: Int? = null,
        onResult: (Boolean, String) -> Unit
    ) {
        val cleanCode = pairingCode.trim()
        if (cleanCode.length != 6 || !cleanCode.all { it.isDigit() }) {
            onResult(false, "Masukkan 6 digit kode pairing (atau ketik: PORT KODE).")
            return
        }

        val appContext = context.applicationContext
        savedAppContext = appContext
        statusMessage = "Mencari port & pairing..."
        notifyUi()

        thread {
            var targetPort = manualPairingPort?.takeIf { it > 0 } ?: pairingPort
            if (targetPort <= 0) {
                mainHandler.post { restartDiscovery(appContext) }
                for (i in 0 until 12) {
                    Thread.sleep(250L)
                    targetPort = pairingPort
                    if (targetPort > 0) break
                }
            }

            if (targetPort <= 0) {
                statusMessage = "Port pairing belum terdeteksi"
                notifyUi()
                mainHandler.post {
                    onResult(false, "Port belum terdeteksi. Ketik 'PORT KODE' di notif (contoh: 34491 $cleanCode).")
                }
                return@thread
            }

            try {
                KadbBridge.pair(appContext, pairingHost, targetPort, cleanCode)
                Thread.sleep(450L)

                var ok = connectPort > 0 && testShellInternal()
                if (!ok) {
                    mainHandler.post { restartDiscovery(appContext) }
                    for (i in 0 until 8) {
                        Thread.sleep(300L)
                        if (connectPort > 0 && testShellInternal()) {
                            ok = true
                            break
                        }
                    }
                }

                isConnected = ok
                if (ok) {
                    statusMessage = "Terhubung ✓ (Port $connectPort)"
                    applyUnrestrictedBatteryInternal(appContext)
                    mainHandler.post { stopDiscovery() }
                    notifyUi()
                    mainHandler.post {
                        onResult(true, "ADB Terhubung ✓ Skip iklan & baterai Unrestricted aktif!")
                    }
                } else {
                    val detail = if (lastConnectError.isNotEmpty()) " ($lastConnectError)" else ""
                    statusMessage = "Pairing sukses! Nyalakan ulang saklar Wireless Debugging jika belum konek$detail"
                    notifyUi()
                    mainHandler.post {
                        onResult(true, "Pairing berhasil! Matikan lalu nyalakan saklar Wireless Debugging jika belum konek.")
                    }
                }
            } catch (e: Exception) {
                isConnected = false
                statusMessage = "Gagal pairing : ${e.message}"
                notifyUi()
                mainHandler.post {
                    onResult(false, "Gagal pairing : ${e.message}")
                }
            }
        }
    }

    fun verifyConnectionAsync(context: Context? = null, onDone: ((Boolean) -> Unit)? = null) {
        if (context != null) {
            savedAppContext = context.applicationContext
        }
        if (connectPort <= 0) {
            isConnected = false
            savedAppContext?.let { restartDiscovery(it) }
            notifyUi()
            onDone?.invoke(false)
            return
        }
        val appContext = savedAppContext
        thread {
            val ok = testShellInternal()
            isConnected = ok
            if (ok) {
                statusMessage = "Terhubung ✓ (Port $connectPort)"
                if (appContext != null) {
                    applyUnrestrictedBatteryInternal(appContext)
                }
                mainHandler.post { stopDiscovery() }
            } else if (lastConnectError.isNotEmpty()) {
                statusMessage = "Gagal konek port $connectPort : $lastConnectError"
            }
            notifyUi()
            if (onDone != null) {
                mainHandler.post { onDone(ok) }
            }
        }
    }

    private fun testShellInternal(): Boolean {
        if (connectPort <= 0) return false
        val candidates = if (connectHost == "127.0.0.1") {
            listOf("127.0.0.1")
        } else {
            listOf(connectHost, "127.0.0.1")
        }
        for (host in candidates) {
            try {
                if (KadbBridge.runShell(savedAppContext, host, connectPort, "echo ok") == 0) {
                    connectHost = host
                    lastConnectError = ""
                    return true
                }
            } catch (e: Exception) {
                lastConnectError = e.message ?: e.javaClass.simpleName
            }
        }
        return false
    }

    fun runShellCommand(command: String): Boolean {
        if (connectPort <= 0) {
            isConnected = false
            return false
        }
        return try {
            val exitCode = KadbBridge.runShell(savedAppContext, connectHost, connectPort, command)
            isConnected = true
            exitCode == 0
        } catch (e: Exception) {
            Log.e("BuiltInAdbHelper", "Gagal jalankan shell ADB : ${e.message}")
            isConnected = false
            notifyUi()
            false
        }
    }

    fun applyUnrestrictedBattery(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val appContext = context.applicationContext
        thread {
            val ok = applyUnrestrictedBatteryInternal(appContext)
            if (onDone != null) {
                mainHandler.post { onDone(ok) }
            }
        }
    }

    private fun applyUnrestrictedBatteryInternal(appContext: Context): Boolean {
        val pkg = appContext.packageName
        val cmd = """
            cmd deviceidle whitelist +$pkg >/dev/null 2>&1 || dumpsys deviceidle whitelist +$pkg >/dev/null 2>&1 || true
            cmd appops set $pkg RUN_IN_BACKGROUND allow >/dev/null 2>&1 || true
            cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || true
            cmd appops set $pkg SYSTEM_EXEMPT_FROM_HIBERNATION allow >/dev/null 2>&1 || true
            cmd appops set $pkg SYSTEM_EXEMPT_FROM_POWER_RESTRICTIONS allow >/dev/null 2>&1 || true
        """.trimIndent()
        return runShellCommand(cmd)
    }

    fun showPairingNotification(context: Context) {
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val title = if (isConnected) {
            "ADB : TERHUBUNG ✓ (Port $connectPort)"
        } else {
            val pText = if (pairingPort > 0) "Port $pairingPort" else "Belum terdeteksi"
            "ADB : Belum Terhubung • Pairing : $pText"
        }

        val body = if (isConnected) {
            "Spotify Ads Skipper siap (Mode Hemat Baterai aktif)."
        } else {
            "Ketuk 'Input Kode Pairing' di bawah lalu ketik 6 digit kode."
        }

        val notifKey = "$title|$body"
        if (notifKey == lastRenderedNotifKey) {
            return
        }
        lastRenderedNotifKey = notifKey

        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ADB Pairing & Status",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }

        val openAppIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openAppPending = PendingIntent.getActivity(
            appContext,
            10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val remoteInput = RemoteInput.Builder(AdbPairingReceiver.KEY_PAIRING_CODE)
            .setLabel("Ketik 6 digit kode (atau: port kode)")
            .build()

        val replyIntent = Intent(appContext, AdbPairingReceiver::class.java).apply {
            action = AdbPairingReceiver.ACTION_PAIR_REPLY
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPending = PendingIntent.getBroadcast(appContext, 11, replyIntent, replyFlags)

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Input Kode Pairing",
            replyPending
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val refreshIntent = Intent(appContext, AdbPairingReceiver::class.java).apply {
            action = AdbPairingReceiver.ACTION_REFRESH_DISCOVERY
        }
        val refreshPending = PendingIntent.getBroadcast(
            appContext,
            12,
            refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppPending)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .addAction(replyAction)
            .addAction(android.R.drawable.ic_popup_sync, "Scan Port", refreshPending)
            .build()

        try {
            NotificationManagerCompat.from(appContext).notify(NOTIF_ID, notif)
        } catch (_: Exception) {
        }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val cn = ComponentName(context, SpotifyAdSkipperService::class.java)
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        return !TextUtils.isEmpty(flat) && flat.contains(cn.flattenToString())
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun requestIgnoreBatteryOptimization(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppBatterySettings(context)
        }
    }

    fun openAppBatterySettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun openWirelessDebuggingSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
            }
        }
    }

    private fun notifyUi() {
        mainHandler.post {
            savedAppContext?.let { showPairingNotification(it) }
            onStateChanged?.invoke()
        }
    }
}
