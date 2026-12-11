package com.example.careq

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcelable
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import androidx.core.content.FileProvider
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object ShizukuAutoHelper {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private val SHIZUKU_PROVIDER_URI = Uri.parse("content://moe.shizuku.privileged.api.shizuku")
    private const val METHOD_SEND_BINDER = "sendBinder"
    private const val EXTRA_BINDER = "moe.shizuku.privileged.api.intent.extra.BINDER"
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var lastBinderDiagnostic: String = ""
        private set

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Exception) {
            false
        }
    }

    fun hasShizukuPermission(): Boolean {
        return isShizukuRunning() && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Meminta binder resmi langsung ke ContentProvider Shizuku secara sinkron (panggil dari background thread)
     */
    fun requestBinderSync(context: Context): Boolean {
        if (isShizukuRunning()) {
            lastBinderDiagnostic = ""
            return true
        }
        val appContext = context.applicationContext
        return try {
            val reply = appContext.contentResolver.call(
                SHIZUKU_PROVIDER_URI,
                METHOD_SEND_BINDER,
                null,
                Bundle()
            )
            if (reply == null) {
                lastBinderDiagnostic = "Shizuku belum merespons (pastikan Shizuku sudah Start)"
                return false
            }

            reply.classLoader = Shizuku::class.java.classLoader
            @Suppress("DEPRECATION")
            val container: Parcelable? = reply.getParcelable(EXTRA_BINDER)
            val binder: IBinder? = if (container != null) {
                try {
                    val binderField = container.javaClass.getDeclaredField("binder")
                    binderField.isAccessible = true
                    binderField.get(container) as? IBinder
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }

            if (binder != null && binder.pingBinder()) {
                val method = Shizuku::class.java.getDeclaredMethod(
                    "onBinderReceived",
                    IBinder::class.java,
                    String::class.java
                )
                method.isAccessible = true
                mainHandler.post {
                    try {
                        method.invoke(null, binder, appContext.packageName)
                    } catch (e: Exception) {
                        Log.e("ShizukuAutoHelper", "Invoke onBinderReceived gagal: ${e.message}")
                    }
                }
                lastBinderDiagnostic = ""
                Log.d("ShizukuAutoHelper", "Binder Shizuku berhasil diterima!")
                true
            } else {
                lastBinderDiagnostic = "Service Shizuku belum menyala (tekan Start di Shizuku)"
                false
            }
        } catch (e: Exception) {
            lastBinderDiagnostic = "Gagal hubung ke Shizuku: ${e.javaClass.simpleName}"
            Log.e("ShizukuAutoHelper", "requestBinderSync error: ${e.message}")
            false
        }
    }

    /**
     * Versi async untuk dipanggil dari UI / Activity
     */
    fun requestBinderAsync(context: Context, onComplete: ((Boolean) -> Unit)? = null) {
        if (isShizukuRunning()) {
            onComplete?.invoke(true)
            return
        }
        val appContext = context.applicationContext
        thread {
            val ok = requestBinderSync(appContext)
            if (onComplete != null) {
                mainHandler.post { onComplete(ok) }
            }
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

    fun openShizukuApp(context: Context): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return true
    }

    fun requestIgnoreBatteryOptimization(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun downloadAndInstallShizuku(
        context: Context,
        onProgress: (String) -> Unit,
        onFinished: (Boolean, String) -> Unit
    ) {
        thread {
            try {
                mainHandler.post { onProgress("Mencari versi terbaru Shizuku...") }

                val apiUrl = URL("https://api.github.com/repos/RikkaApps/Shizuku/releases/latest")
                val conn = (apiUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "SpotifySkipperEQ-Android")
                    connectTimeout = 15000
                    readTimeout = 15000
                }

                val jsonText = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(jsonText)
                val assets = json.getJSONArray("assets")

                var apkDownloadUrl: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.getString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkDownloadUrl = asset.getString("browser_download_url")
                        break
                    }
                }

                if (apkDownloadUrl == null) {
                    mainHandler.post { onFinished(false, "Link APK Shizuku tidak ditemukan.") }
                    return@thread
                }

                mainHandler.post { onProgress("Mengunduh Shizuku APK...") }

                val apkFile = File(context.cacheDir, "shizuku-latest.apk")
                if (apkFile.exists()) apkFile.delete()

                val dlConn = (URL(apkDownloadUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "SpotifySkipperEQ-Android")
                    connectTimeout = 20000
                    readTimeout = 20000
                }

                val totalBytes = dlConn.contentLength
                var downloadedBytes = 0L

                dlConn.inputStream.use { input ->
                    apkFile.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloadedBytes += read
                            if (totalBytes > 0) {
                                val pct = ((downloadedBytes * 100) / totalBytes).toInt()
                                mainHandler.post { onProgress("Mengunduh Shizuku... $pct%") }
                            }
                        }
                    }
                }

                mainHandler.post {
                    onProgress("Membuka installer Shizuku...")
                    installApkFile(context, apkFile)
                    onFinished(true, "Silakan ketuk Instal pada layar installer Shizuku.")
                }
            } catch (e: Exception) {
                Log.e("ShizukuAutoHelper", "Gagal download Shizuku: ${e.message}")
                mainHandler.post {
                    onFinished(false, "Gagal mengunduh Shizuku: ${e.message}")
                }
            }
        }
    }

    private fun installApkFile(context: Context, apkFile: File) {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
    }

    fun runShellCommand(command: String): Boolean {
        if (!hasShizukuPermission()) return false
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            process.waitFor()
            true
        } catch (e: Exception) {
            Log.e("ShizukuAutoHelper", "Error eksekusi shell: ${e.message}")
            false
        }
    }
}
