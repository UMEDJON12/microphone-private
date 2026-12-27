package com.microphone.app.audio.dsp

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Studio voice strip tailored for spoken poetry & storytelling:
 * 85 Hz High-Pass -> Smooth Noise Gate -> Warmth Low-Shelf -> Presence Peak -> Air High-Shelf ->
 * Smooth Vocal Compressor -> Soft Limiter.
 */
class VoiceProcessor(private val sampleRate: Int = 44100) {
    private val hpf = Biquad()
    private val lowShelf = Biquad()
    private val presence = Biquad()
    private val airShelf = Biquad()

    private var gateEnv = 0f
    private var gateGain = 1f
    private var compEnv = 0f
    private var compGain = 1f

    private var lastWarmth = Float.NaN
    private var lastPresence = Float.NaN

    // Smooth speech envelope exported for auto-ducking backing tracks (0..1)
    var speechEnvelope: Float = 0f
        private set

    init {
        hpf.setHighPass(sampleRate.toFloat(), 85f, 0.707f)
        airShelf.setHighShelf(sampleRate.toFloat(), 8500f, 1.5f)
        updateEq(2.5f, 2.5f)
    }

    fun reset() {
        hpf.reset()
        lowShelf.reset()
        presence.reset()
        airShelf.reset()
        gateEnv = 0f
        gateGain = 1f
        compEnv = 0f
        compGain = 1f
        speechEnvelope = 0f
    }

    private fun updateEq(warmthDb: Float, presenceDb: Float) {
        if (warmthDb != lastWarmth) {
            lowShelf.setLowShelf(sampleRate.toFloat(), 190f, warmthDb.coerceIn(-6f, 8f))
            lastWarmth = warmthDb
        }
        if (presenceDb != lastPresence) {
            presence.setPeaking(sampleRate.toFloat(), 3200f, 1.2f, presenceDb.coerceIn(-6f, 8f))
            lastPresence = presenceDb
        }
    }

    fun processSample(input: Float, config: DspConfig): Float {
        updateEq(config.warmthDb, config.presenceDb)

        var x = sanitizeSample(input)
        // Remove sub-bass rumble & handling pops
        x = hpf.process(x)

        // Envelope follower for gate + ducking
        val absX = kotlin.math.abs(x)
        val envAtk = 0.015f
        val envRel = 0.00055f
        val envCoeff = if (absX > gateEnv) envAtk else envRel
        gateEnv += (absX - gateEnv) * envCoeff

        // Update auto-ducking speech envelope
        val duckTarget = ((gateEnv - 0.018f) / 0.10f).coerceIn(0f, 1f)
        val duckCoeff = if (duckTarget > speechEnvelope) 0.003f else 0.00018f
        speechEnvelope += (duckTarget - speechEnvelope) * duckCoeff

        // Soft noise gate (gentle -18 dB reduction below threshold so breaths don't chop abruptly)
        val gateThresh = 10f.pow(config.noiseGateDb / 20f)
        val gateTarget = if (gateEnv >= gateThresh) 1f else {
            val ratio = (gateEnv / gateThresh.coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
            0.12f + 0.88f * ratio * ratio
        }
        val gCoeff = if (gateTarget > gateGain) 0.025f else 0.0012f
        gateGain += (gateTarget - gateGain) * gCoeff
        x *= gateGain

        // Vocal EQ (warmth, clarity/presence, silky air)
        x = lowShelf.process(x)
        x = presence.process(x)
        x = airShelf.process(x)

        // Smooth compressor (keeps soft whispers & loud emotional verses balanced)
        val amount = config.compressorAmount.coerceIn(0f, 1f)
        if (amount > 0.01f) {
            val cCoeff = if (kotlin.math.abs(x) > compEnv) 0.008f else 0.00045f
            compEnv += (kotlin.math.abs(x) - compEnv) * cCoeff
            val thresh = 0.24f - amount * 0.10f
            val ratio = 1f + amount * 3.5f
            val targetGain = if (compEnv > thresh && compEnv > 1e-6f) {
                val compressed = thresh + (compEnv - thresh) / ratio
                (compressed / compEnv).coerceIn(0.25f, 1f)
            } else {
                1f
            }
            val makeup = 1f + amount * 0.45f
            compGain += (targetGain - compGain) * 0.01f
            x *= compGain * makeup
        }

        return softLimit(x * config.voiceGain.coerceIn(0f, 2.5f), 0.92f)
    }

    private class Biquad {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1 = 0.0
        private var z2 = 0.0

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }

        fun setHighPass(sr: Float, freq: Float, q: Float) {
            val w0 = 2.0 * Math.PI * freq / sr
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW) * 0.5) / a0
            b1 = (-(1.0 + cosW)) / a0
            b2 = ((1.0 + cosW) * 0.5) / a0
            a1 = (-2.0 * cosW) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun setLowShelf(sr: Float, freq: Float, gainDb: Float) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * Math.PI * freq / sr
            val cosW = cos(w0)
            val alpha = sin(w0) / 2.0 * sqrt((a + 1.0 / a) * (1.0 / 0.9 - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha)) / a0
            b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW)) / a0
            b2 = (a * ((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha)) / a0
            a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW)) / a0
            a2 = ((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha) / a0
        }

        fun setHighShelf(sr: Float, freq: Float, gainDb: Float) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * Math.PI * freq / sr
            val cosW = cos(w0)
            val alpha = sin(w0) / 2.0 * sqrt((a + 1.0 / a) * (1.0 / 0.9 - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha)) / a0
            b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW)) / a0
            b2 = (a * ((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha)) / a0
            a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW)) / a0
            a2 = ((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha) / a0
        }

        fun setPeaking(sr: Float, freq: Float, q: Float, gainDb: Float) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * Math.PI * freq / sr
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cosW) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cosW) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun process(input: Float): Float {
            val x = input.toDouble()
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return sanitizeSample(y.toFloat())
        }
    }
}
