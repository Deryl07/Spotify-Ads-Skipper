package com.example.careq

import android.media.audiofx.DynamicsProcessing
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

object CarEqManager {

    var isEqEnabled: Boolean = false
        private set

    var isLoudnessEnabled: Boolean = true
        private set

    var onStateChanged: (() -> Unit)? = null

    private val activeEffects = ConcurrentHashMap<Int, DynamicsProcessing>()

    // 33 Band Frekuensi (Hz) sesuai layar Head Unit
    private val FREQUENCIES = floatArrayOf(
        20f, 25f, 32f, 40f, 50f, 63f, 80f, 100f,
        125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f,
        800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f, 4000f,
        5000f, 6300f, 8000f, 10000f, 12500f, 14000f, 16000f, 18000f, 20000f
    )

    // 33 Band Gain (dB) sesuai layar Head Unit
    private val GAINS = floatArrayOf(
        4f, 5f, 8f, 8f, 7f, 9f, 7f, 5f,
        3f, 6f, 2f, 1f, 0f, -2f, 2f, 6f,
        0f, 3f, 8f, 4f, 12f, 7f, 10f, 12f,
        7f, 8f, 5f, 7f, 1f, 8f, 8f, 12f, 8f
    )

    // Kurva tambahan Loudness (Post-EQ 5-Band)
    private val LOUDNESS_FREQS = floatArrayOf(40f, 80f, 1000f, 8000f, 14000f)
    private val LOUDNESS_GAINS = floatArrayOf(4.5f, 3.5f, 0f, 2.5f, 4.0f)

    fun enableGlobalEq() {
        isEqEnabled = true
        attachToSession(0)
        onStateChanged?.invoke()
    }

    fun disableAllEq() {
        isEqEnabled = false
        releaseAllInstances()
        onStateChanged?.invoke()
    }

    fun refreshGlobalEq() {
        if (!isEqEnabled) return
        val previousSessions = activeEffects.keys.toList()
        releaseAllInstances()
        attachToSession(0)
        previousSessions.filter { it != 0 }.forEach { sessionId ->
            attachToSession(sessionId)
        }
        Log.d("CarEqManager", "EQ di-refresh otomatis setelah perubahan output Bluetooth/Audio")
    }

    private fun releaseAllInstances() {
        activeEffects.values.forEach { dp ->
            try {
                dp.enabled = false
                dp.release()
            } catch (e: Exception) {
                Log.e("CarEqManager", "Error releasing EQ: ${e.message}")
            }
        }
        activeEffects.clear()
    }

    fun setLoudness(enabled: Boolean) {
        isLoudnessEnabled = enabled
        activeEffects.values.forEach { dp ->
            try {
                applyLoudnessToInstance(dp, enabled)
            } catch (e: Exception) {
                Log.e("CarEqManager", "Error updating loudness: ${e.message}")
            }
        }
        onStateChanged?.invoke()
    }

    private fun applyLoudnessToInstance(dp: DynamicsProcessing, enabled: Boolean) {
        dp.setInputGainAllChannelsTo(if (enabled) -2.5f else -6.0f)

        for (i in LOUDNESS_FREQS.indices) {
            val gain = if (enabled) LOUDNESS_GAINS[i] else 0f
            val band = DynamicsProcessing.EqBand(enabled, LOUDNESS_FREQS[i], gain)
            dp.setPostEqBandAllChannelsTo(i, band)
        }
    }

    fun attachToSession(sessionId: Int) {
        if (!isEqEnabled) return
        if (activeEffects.containsKey(sessionId)) return

        try {
            val bandCount = FREQUENCIES.size
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                true,
                bandCount,
                false,
                0,
                true,
                LOUDNESS_FREQS.size,
                true
            ).build()

            val dp = DynamicsProcessing(Int.MAX_VALUE, sessionId, config)

            for (i in 0 until bandCount) {
                val band = DynamicsProcessing.EqBand(true, FREQUENCIES[i], GAINS[i])
                dp.setPreEqBandAllChannelsTo(i, band)
            }

            applyLoudnessToInstance(dp, isLoudnessEnabled)

            dp.enabled = true
            activeEffects[sessionId] = dp
            Log.d("CarEqManager", "EQ + Loudness aktif pada sessionId: $sessionId")
        } catch (e: Exception) {
            Log.e("CarEqManager", "Gagal pasang EQ di session $sessionId: ${e.message}")
        }
    }

    fun releaseSession(sessionId: Int) {
        if (sessionId == 0) return
        activeEffects.remove(sessionId)?.let { dp ->
            try {
                dp.enabled = false
                dp.release()
            } catch (_: Exception) {
            }
        }
    }
}
