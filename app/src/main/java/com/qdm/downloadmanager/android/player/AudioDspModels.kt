package com.qdm.downloadmanager.android.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Shared 100% software DSP model synced identically between Android internal player
 * (QdmAudioDspProcessor) and Laptop web player (assets/web/audio-dsp.js).
 */
enum class EqPreset(val key: String, val label: String, val bandsDb: FloatArray) {
    BALANCED("balanced", "Balanced", floatArrayOf(0f, 0f, 0f, 0f, 0f)),
    BASS_BOOST("bass_boost", "Bass Boost", floatArrayOf(7f, 4.5f, 0f, 0.5f, 1f)),
    SMOOTH("smooth", "Smooth", floatArrayOf(2.5f, 1.5f, -1f, -0.5f, 1.5f)),
    DYNAMIC("dynamic", "Dynamic", floatArrayOf(5f, 2f, -1f, 3f, 5.5f)),
    CLEAR("clear", "Clear", floatArrayOf(-1f, 0f, 3.5f, 4.5f, 2.5f)),
    TREBLE_BOOST("treble_boost", "Treble Boost", floatArrayOf(-1f, 0f, 1.5f, 4.5f, 7f)),
    CUSTOM("custom", "Custom", floatArrayOf(0f, 0f, 0f, 0f, 0f));

    companion object {
        val FREQUENCIES_HZ = floatArrayOf(60f, 230f, 910f, 3600f, 14000f)
        val BAND_LABELS = listOf("60Hz", "230Hz", "910Hz", "3.6k", "14k")
        const val MIN_DB = -12f
        const val MAX_DB = 12f

        fun fromKey(key: String?): EqPreset = entries.firstOrNull { it.key == key } ?: BALANCED
    }
}

enum class DolbyAtmosProfile(
    val key: String,
    val label: String,
    val stereoWidth: Float,
    val delayMs: Float,
    val reflectionMix: Float,
    val subBassDb: Float,
    val dialogueDb: Float,
    val compThreshold: Float,
    val compRatio: Float
) {
    MOVIES(
        key = "movies",
        label = "Movies",
        stereoWidth = 1.45f,
        delayMs = 14f,
        reflectionMix = 0.16f,
        subBassDb = 3.0f,
        dialogueDb = 2.0f,
        compThreshold = 0.42f,
        compRatio = 3.2f
    ),
    MUSIC(
        key = "music",
        label = "Music",
        stereoWidth = 1.32f,
        delayMs = 18f,
        reflectionMix = 0.14f,
        subBassDb = 2.0f,
        dialogueDb = 0.5f,
        compThreshold = 0.55f,
        compRatio = 2.2f
    ),
    VOICE(
        key = "voice",
        label = "Voice",
        stereoWidth = 0.85f,
        delayMs = 6f,
        reflectionMix = 0.05f,
        subBassDb = -2.5f,
        dialogueDb = 4.5f,
        compThreshold = 0.35f,
        compRatio = 4.0f
    ),
    DYNAMIC(
        key = "dynamic",
        label = "Dynamic",
        stereoWidth = 1.28f,
        delayMs = 11f,
        reflectionMix = 0.11f,
        subBassDb = 1.8f,
        dialogueDb = 1.8f,
        compThreshold = 0.38f,
        compRatio = 3.8f
    );

    companion object {
        fun fromKey(key: String?): DolbyAtmosProfile = entries.firstOrNull { it.key == key } ?: MOVIES
    }
}

data class AudioDspConfig(
    val volumeBoostPct: Int = 100, // 0..200
    val eqPreset: EqPreset = EqPreset.BALANCED,
    val customBandsDb: List<Float> = listOf(0f, 0f, 0f, 0f, 0f),
    val dolbyAtmosEnabled: Boolean = false,
    val dolbyProfile: DolbyAtmosProfile = DolbyAtmosProfile.MOVIES
) {
    fun effectiveBandsDb(): FloatArray {
        val base = if (eqPreset == EqPreset.CUSTOM) {
            FloatArray(5) { i -> customBandsDb.getOrElse(i) { 0f }.coerceIn(EqPreset.MIN_DB, EqPreset.MAX_DB) }
        } else {
            eqPreset.bandsDb.copyOf()
        }
        if (dolbyAtmosEnabled) {
            base[0] = (base[0] + dolbyProfile.subBassDb).coerceIn(EqPreset.MIN_DB, EqPreset.MAX_DB)
            base[2] = (base[2] + dolbyProfile.dialogueDb * 0.7f).coerceIn(EqPreset.MIN_DB, EqPreset.MAX_DB)
            base[3] = (base[3] + dolbyProfile.dialogueDb * 0.5f).coerceIn(EqPreset.MIN_DB, EqPreset.MAX_DB)
        }
        return base
    }
}

/**
 * Pure float32 RBJ biquad filter & soft-clipping brickwall limiter helpers.
 */
object AudioDspMath {

    enum class FilterType { LOW_SHELF, PEAKING, HIGH_SHELF }

    data class BiquadCoeffs(
        val b0: Double,
        val b1: Double,
        val b2: Double,
        val a1: Double,
        val a2: Double
    )

    fun computeBiquad(
        type: FilterType,
        sampleRate: Double,
        freqHz: Double,
        gainDb: Double,
        q: Double = 1.0
    ): BiquadCoeffs {
        val sr = sampleRate.coerceAtLeast(8000.0)
        val f0 = freqHz.coerceIn(20.0, sr * 0.45)
        val aAmp = 10.0.pow(gainDb / 40.0)
        val omega = 2.0 * PI * f0 / sr
        val sn = sin(omega)
        val cs = cos(omega)
        val alpha = sn / (2.0 * q.coerceAtLeast(0.1))

        val b0: Double
        val b1: Double
        val b2: Double
        val a0: Double
        val a1: Double
        val a2: Double

        when (type) {
            FilterType.PEAKING -> {
                b0 = 1.0 + alpha * aAmp
                b1 = -2.0 * cs
                b2 = 1.0 - alpha * aAmp
                a0 = 1.0 + alpha / aAmp
                a1 = -2.0 * cs
                a2 = 1.0 - alpha / aAmp
            }
            FilterType.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * kotlin.math.sqrt(aAmp) * alpha
                b0 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cs + twoSqrtAAlpha)
                b1 = 2.0 * aAmp * ((aAmp - 1.0) - (aAmp + 1.0) * cs)
                b2 = aAmp * ((aAmp + 1.0) - (aAmp - 1.0) * cs - twoSqrtAAlpha)
                a0 = (aAmp + 1.0) + (aAmp - 1.0) * cs + twoSqrtAAlpha
                a1 = -2.0 * ((aAmp - 1.0) + (aAmp + 1.0) * cs)
                a2 = (aAmp + 1.0) + (aAmp - 1.0) * cs - twoSqrtAAlpha
            }
            FilterType.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * kotlin.math.sqrt(aAmp) * alpha
                b0 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cs + twoSqrtAAlpha)
                b1 = -2.0 * aAmp * ((aAmp - 1.0) + (aAmp + 1.0) * cs)
                b2 = aAmp * ((aAmp + 1.0) + (aAmp - 1.0) * cs - twoSqrtAAlpha)
                a0 = (aAmp + 1.0) - (aAmp - 1.0) * cs + twoSqrtAAlpha
                a1 = 2.0 * ((aAmp - 1.0) - (aAmp + 1.0) * cs)
                a2 = (aAmp + 1.0) - (aAmp - 1.0) * cs - twoSqrtAAlpha
            }
        }
        return BiquadCoeffs(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /**
     * Smooth soft-clipping brickwall limiter guaranteeing samples stay within [-1.0, 1.0]
     * without harsh digital clipping even at 200% boost.
     */
    fun softClipBrickwall(sample: Float): Float {
        val absS = kotlin.math.abs(sample)
        return when {
            absS <= 0.72f -> sample
            else -> {
                val sign = if (sample >= 0f) 1f else -1f
                val excess = (absS - 0.72f) / 0.28f
                sign * (0.72f + 0.27f * tanh(excess.toDouble()).toFloat())
            }
        }.coerceIn(-0.995f, 0.995f)
    }
}
