package com.example.careq

import android.media.audiofx.DynamicsProcessing
import android.util.Log

object CarEqManager {

    var isEqEnabled: Boolean = false
        private set

    var isLoudnessEnabled: Boolean = false
        private set

    var onStateChanged: (() -> Unit)? = null

    private var dynamicsProcessing: DynamicsProcessing? = null

    private val FREQS = floatArrayOf(
        20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f,
        200f, 250f, 315f, 400f, 500f, 630f, 800f, 1000f, 1250f, 1600f,
        2000f, 2500f, 3150f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 14000f,
        16000f, 18000f, 20000f
    )

    // Kurva Wide Stereo & Clean Bass (aman untuk TWS, headset, dan speaker HP)
    private val GAINS = floatArrayOf(
        2.5f, 3.0f, 3.5f, 3.5f, 3.0f,   // Sub-bass dalam tapi bersih
        2.5f, 2.0f, 1.5f, 0.5f, -0.5f,  // Punch bass rapi
        -1.0f, -1.5f, -1.5f, -1.0f, -0.5f, // Pangkas frekuensi mendem/mono
        0.0f, 0.0f, 0.0f, 0.5f, 1.0f,   // Vokal natural
        1.5f, 2.0f, 2.0f, 1.5f, 1.5f,   // Kejernihan instrumen
        2.0f, 2.5f, 3.0f, 3.5f, 3.5f,   // Ruang stereo kiri-kanan lebar
        3.0f, 2.5f, 2.0f                // Air & detail tinggi
    )

    fun enableGlobalEq() {
        isEqEnabled = true
        applyProcessing()
        onStateChanged?.invoke()
    }

    fun disableAllEq() {
        isEqEnabled = false
        releaseProcessing()
        onStateChanged?.invoke()
    }

    fun setLoudness(enabled: Boolean) {
        isLoudnessEnabled = enabled
        if (isEqEnabled) {
            applyProcessing()
        }
        onStateChanged?.invoke()
    }

    fun refreshGlobalEq() {
        if (isEqEnabled) {
            applyProcessing()
        }
    }

    private fun applyProcessing() {
        releaseProcessing()
        try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,      // Stereo penuh (Left & Right)
                true,   // Pre-EQ aktif
                FREQS.size,
                false,  // MBC mati agar dinamika tidak terkompresi
                0,
                false,  // Post-EQ mati agar gain tidak dobel
                0,
                true    // Safety Limiter halus mencegah pecah
            ).build()

            val preEq = DynamicsProcessing.Eq(true, true, FREQS.size)
            for (i in FREQS.indices) {
                preEq.setBand(i, DynamicsProcessing.EqBand(true, FREQS[i], GAINS[i]))
            }
            config.setPreEqAllChannelsTo(preEq)

            // Limiter halus agar stereo tidak menyempit saat bass masuk
            val limiter = DynamicsProcessing.Limiter(
                true, true, 0,
                5.0f, 60.0f, 3.0f, -1.5f, 0.0f
            )
            config.setLimiterAllChannelsTo(limiter)

            // Tambahan gain lembut saja saat Loudness ON (+2.5 dB)
            config.setInputGainAllChannelsTo(if (isLoudnessEnabled) 2.5f else 0.0f)

            val dp = DynamicsProcessing(0, 0, config)
            dp.enabled = true
            dynamicsProcessing = dp
        } catch (e: Exception) {
            Log.e("CarEqManager", "Gagal menerapkan EQ: ${e.message}")
        }
    }

    private fun releaseProcessing() {
        try {
            dynamicsProcessing?.enabled = false
            dynamicsProcessing?.release()
        } catch (_: Exception) {
        }
        dynamicsProcessing = null
    }
}
