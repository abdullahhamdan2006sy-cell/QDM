package com.qdm.downloadmanager.android.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * 100% self-contained software DSP AudioProcessor attached to Media3 DefaultAudioSink.
 * Works identically on every Android device without OEM/hardware Dolby Atmos licensing:
 * 1. True 5-band RBJ Biquad EQ (60Hz low-shelf, 230/910/3600Hz peaking, 14kHz high-shelf)
 * 2. Software Dolby Atmos Spatial Simulation (Mid/Side stereo widening, crossfeed early-reflection delay, adaptive compression)
 * 3. Volume Boost 0%-200% with soft-clipping tanh brickwall limiter preventing distortion above 100%
 */
@UnstableApi
class QdmAudioDspProcessor : BaseAudioProcessor() {

    @Volatile
    private var config: AudioDspConfig = AudioDspConfig()

    private var sampleRate: Int = 48_000
    private var channelCount: Int = 2

    // 5 bands x max 8 channels RBJ Direct Form II Transposed filter states
    private val coeffs = Array(5) { AudioDspMath.computeBiquad(AudioDspMath.FilterType.PEAKING, 48_000.0, 1000.0, 0.0) }
    private val z1 = Array(5) { DoubleArray(8) }
    private val z2 = Array(5) { DoubleArray(8) }

    // Stereo early-reflection circular delay buffer (~40ms max at 48kHz = 1920 samples)
    private var delayLen = 2048
    private var delayBufL = FloatArray(delayLen)
    private var delayBufR = FloatArray(delayLen)
    private var delayIdx = 0

    // Adaptive compressor envelope follower
    private var compEnv = 0.0f
    private var dirtyCoeffs = true

    fun updateConfig(newConfig: AudioDspConfig) {
        config = newConfig
        dirtyCoeffs = true
    }

    fun getConfig(): AudioDspConfig = config

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        channelCount = inputAudioFormat.channelCount.coerceIn(1, 8)
        delayLen = ((sampleRate * 0.050).toInt()).coerceIn(256, 8192)
        delayBufL = FloatArray(delayLen)
        delayBufR = FloatArray(delayLen)
        delayIdx = 0
        dirtyCoeffs = true
        return inputAudioFormat
    }

    override fun onFlush() {
        for (b in 0 until 5) {
            z1[b].fill(0.0)
            z2[b].fill(0.0)
        }
        delayBufL.fill(0f)
        delayBufR.fill(0f)
        delayIdx = 0
        compEnv = 0f
        dirtyCoeffs = true
    }

    private fun refreshCoeffsIfNeeded(cfg: AudioDspConfig) {
        if (!dirtyCoeffs) return
        val bands = cfg.effectiveBandsDb()
        for (b in 0 until 5) {
            val type = when (b) {
                0 -> AudioDspMath.FilterType.LOW_SHELF
                4 -> AudioDspMath.FilterType.HIGH_SHELF
                else -> AudioDspMath.FilterType.PEAKING
            }
            val q = if (type == AudioDspMath.FilterType.PEAKING) 1.15 else 0.707
            coeffs[b] = AudioDspMath.computeBiquad(
                type = type,
                sampleRate = sampleRate.toDouble(),
                freqHz = EqPreset.FREQUENCIES_HZ[b].toDouble(),
                gainDb = bands[b].toDouble(),
                q = q
            )
        }
        dirtyCoeffs = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val cfg = config
        refreshCoeffsIfNeeded(cfg)

        val outBuf = replaceOutputBuffer(remaining)
        outBuf.order(ByteOrder.nativeOrder())

        val frameSize = channelCount * 2
        val frames = remaining / frameSize
        val gainLinear = (cfg.volumeBoostPct.coerceIn(0, 200) / 100f)
        val atmosOn = cfg.dolbyAtmosEnabled
        val profile = cfg.dolbyProfile
        val delaySamples = ((sampleRate * profile.delayMs / 1000f).toInt()).coerceIn(1, delayLen - 1)
        val attackCoeff = exp(-1.0 / (sampleRate * 0.008)).toFloat()
        val releaseCoeff = exp(-1.0 / (sampleRate * 0.140)).toFloat()

        // Bypass heavy processing when completely neutral
        val bandsAllZero = cfg.effectiveBandsDb().all { abs(it) < 0.05f }
        if (!atmosOn && bandsAllZero && cfg.volumeBoostPct == 100) {
            outBuf.put(inputBuffer)
            outBuf.flip()
            return
        }

        val frameSamples = FloatArray(channelCount)
        for (f in 0 until frames) {
            for (ch in 0 until channelCount) {
                var s = inputBuffer.short.toFloat() / 32768f
                // 5-band Biquad EQ (Direct Form II Transposed)
                for (b in 0 until 5) {
                    val c = coeffs[b]
                    val x = s.toDouble()
                    val y = c.b0 * x + z1[b][ch]
                    z1[b][ch] = c.b1 * x - c.a1 * y + z2[b][ch]
                    z2[b][ch] = c.b2 * x - c.a2 * y
                    s = y.toFloat()
                }
                frameSamples[ch] = s
            }

            // Software Dolby Atmos Spatial Stage (Mid/Side + early-reflection crossfeed + adaptive compressor)
            if (atmosOn && channelCount >= 2) {
                val inL = frameSamples[0]
                val inR = frameSamples[1]
                val mid = 0.5f * (inL + inR)
                val side = 0.5f * (inL - inR) * profile.stereoWidth

                val readPos = (delayIdx - delaySamples + delayLen) % delayLen
                val reflL = delayBufR[readPos] * profile.reflectionMix
                val reflR = delayBufL[readPos] * profile.reflectionMix
                delayBufL[delayIdx] = inL
                delayBufR[delayIdx] = inR
                delayIdx = (delayIdx + 1) % delayLen

                var outL = mid + side + reflL
                var outR = mid - side + reflR

                // Adaptive dynamic range compression
                val peak = max(abs(outL), abs(outR))
                compEnv = if (peak > compEnv) {
                    attackCoeff * compEnv + (1f - attackCoeff) * peak
                } else {
                    releaseCoeff * compEnv + (1f - releaseCoeff) * peak
                }
                if (compEnv > profile.compThreshold) {
                    val over = compEnv / profile.compThreshold
                    val target = 1f + (over - 1f) / profile.compRatio
                    val compGain = (target / over).coerceIn(0.45f, 1f)
                    outL *= compGain
                    outR *= compGain
                }
                frameSamples[0] = outL
                frameSamples[1] = outR
            }

            // Apply 0..200% boost + soft-clipping brickwall limiter
            for (ch in 0 until channelCount) {
                val boosted = frameSamples[ch] * gainLinear
                val limited = AudioDspMath.softClipBrickwall(boosted)
                outBuf.putShort((limited * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        outBuf.flip()
    }
}
