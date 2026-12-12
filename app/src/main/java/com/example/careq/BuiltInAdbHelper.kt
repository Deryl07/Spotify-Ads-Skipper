package com.example.careq

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import com.flyfishxu.kadb.Kadb
import kotlin.concurrent.thread

object BuiltInAdbHelper {

    private const val SERVICE_PAIRING = "_adb-tls-pairing._tcp."
    private const val SERVICE_CONNECT = "_adb-tls-connect._tcp."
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

    private var nsdManager: NsdManager? = null
    private var pairingListener: NsdManager.DiscoveryListener? = null
    private var connectListener: NsdManager.DiscoveryListener? = null
    private var isScanning = false

    fun startDiscovery(context: Context) {
        if (isScanning) return
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        nsdManager = manager
        isScanning = true

        pairingListener = createDiscoveryListener(manager, isPairing = true)
        connectListener = createDiscoveryListener(manager, isPairing = false)

        try {
            manager.discoverServices(SERVICE_PAIRING, NsdManager.PROTOCOL_DNS_SD, pairingListener)
        } catch (e: Exception) {
            Log.e("BuiltInAdbHelper", "Gagal scan pairing mDNS: ${e.message}")
        }

        try {
            manager.discoverServices(SERVICE_CONNECT, NsdManager.PROTOCOL_DNS_SD, connectListener)
        } catch (e: Exception) {
            Log.e("BuiltInAdbHelper", "Gagal scan connect mDNS: ${e.message}")
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager ?: return
        try {
            pairingListener?.let { manager.stopServiceDiscovery(it) }
        } catch (_: Exception) {
        }
        try {
            connectListener?.let { manager.stopServiceDiscovery(it) }
        } catch (_: Exception) {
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
                        val hostAddr = info.host?.hostAddress ?: "127.0.0.1"
                        val port = info.port
                        if (port <= 0) return

                        if (isPairing) {
                            pairingHost = hostAddr
                            pairingPort = port
                            Log.d("BuiltInAdbHelper", "Port Pairing terdeteksi: $hostAddr:$port")
                        } else {
                            connectHost = hostAddr
                            connectPort = port
                            Log.d("BuiltInAdbHelper", "Port Connect terdeteksi: $hostAddr:$port")
                            if (!isConnected) {
                                verifyConnectionAsync()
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

    fun pairAndConnect(
        context: Context,
        pairingCode: String,
        manualPairingPort: Int? = null,
        onResult: (Boolean, String) -> Unit
    ) {
        val cleanCode = pairingCode.trim()
        if (cleanCode.length != 6) {
            onResult(false, "Masukkan 6 digit kode pairing dari Wireless Debugging.")
            return
        }

        val targetPort = manualPairingPort?.takeIf { it > 0 } ?: pairingPort
        if (targetPort <= 0) {
            onResult(false, "Port pairing belum terdeteksi. Buka 'Pasangkan perangkat dengan kode penyambungan' dulu.")
            return
        }

        val appContext = context.applicationContext
        statusMessage = "Sedang pairing dengan port $targetPort..."
        notifyUi()

        thread {
            try {
                Kadb.pair(pairingHost, targetPort, cleanCode)
                Thread.sleep(400L)

                val ok = connectPort > 0 && testShellInternal()
                isConnected = ok
                if (ok) {
                    statusMessage = "Terhubung Mandiri ✓ (Port $connectPort)"
                    applyUnrestrictedBatteryInternal(appContext)
                    notifyUi()
                    mainHandler.post {
                        onResult(true, "Berhasil terhubung! Skip iklan & baterai Unrestricted sudah aktif.")
                    }
                } else {
                    statusMessage = "Pairing sukses! Nyalakan ulang saklar Wireless Debugging jika belum konek."
                    notifyUi()
                    mainHandler.post {
                        onResult(true, "Pairing berhasil! Jika status belum Terhubung, matikan lalu nyalakan saklar Wireless Debugging.")
                    }
                }
            } catch (e: Exception) {
                isConnected = false
                statusMessage = "Gagal pairing: ${e.message}"
                notifyUi()
                mainHandler.post {
                    onResult(false, "Gagal pairing: ${e.message}")
                }
            }
        }
    }

    fun verifyConnectionAsync(context: Context? = null, onDone: ((Boolean) -> Unit)? = null) {
        if (connectPort <= 0) {
            isConnected = false
            notifyUi()
            onDone?.invoke(false)
            return
        }
        val appContext = context?.applicationContext
        thread {
            val ok = testShellInternal()
            isConnected = ok
            if (ok) {
                statusMessage = "Terhubung Mandiri ✓ (Port $connectPort)"
                if (appContext != null) {
                    applyUnrestrictedBatteryInternal(appContext)
                }
            }
            notifyUi()
            if (onDone != null) {
                mainHandler.post { onDone(ok) }
            }
        }
    }

    private fun testShellInternal(): Boolean {
        if (connectPort <= 0) return false
        return try {
            Kadb.create(connectHost, connectPort).use { kadb ->
                val res = kadb.shell("echo ok")
                res.exitCode == 0
            }
        } catch (_: Exception) {
            false
        }
    }

    fun runShellCommand(command: String): Boolean {
        if (connectPort <= 0) {
            isConnected = false
            return false
        }
        return try {
            Kadb.create(connectHost, connectPort).use { kadb ->
                val res = kadb.shell(command)
                isConnected = true
                res.exitCode == 0
            }
        } catch (e: Exception) {
            Log.e("BuiltInAdbHelper", "Gagal jalankan shell ADB: ${e.message}")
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
            onStateChanged?.invoke()
        }
    }
}
