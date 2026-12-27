package com.microphone.app.audio.dsp

/**
 * Stereo studio Echo + Freeverb Algorithmic Reverb engine.
 * - Pre-delay line for clear vocal intelligibility (consonants pop cleanly before reverb swells)
 * - Warm stereo multi-tap ping-pong echo with damped low-pass feedback
 * - 8 parallel damped comb filters + 4 series all-pass filters per channel with stereo spread
 */
class EchoReverbEngine(private val sampleRate: Int = 44100) {
    private val scale = sampleRate / 44100f
    private val stereoSpread = (23 * scale).toInt().coerceAtLeast(1)

    private val combTunings = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
    private val allPassTunings = intArrayOf(556, 441, 341, 225)

    private val combsL = combTunings.map { Comb((it * scale).toInt().coerceAtLeast(16)) }.toTypedArray()
    private val combsR = combTunings.map { Comb((it * scale).toInt().coerceAtLeast(16) + stereoSpread) }.toTypedArray()
    private val allPassL = allPassTunings.map { AllPass((it * scale).toInt().coerceAtLeast(8)) }.toTypedArray()
    private val allPassR = allPassTunings.map { AllPass((it * scale).toInt().coerceAtLeast(8) + stereoSpread) }.toTypedArray()

    private val maxPreDelay = (sampleRate * 0.15f).toInt().coerceAtLeast(16)
    private val preDelayBuf = FloatArray(maxPreDelay)
    private var preDelayIdx = 0

    private val maxEchoDelay = (sampleRate * 0.90f).toInt().coerceAtLeast(64)
    private val echoBufL = FloatArray(maxEchoDelay)
    private val echoBufR = FloatArray(maxEchoDelay)
    private var echoIdx = 0
    private var echoFilterL = 0f
    private var echoFilterR = 0f

    fun reset() {
        combsL.forEach { it.reset() }
        combsR.forEach { it.reset() }
        allPassL.forEach { it.reset() }
        allPassR.forEach { it.reset() }
        preDelayBuf.fill(0f)
        preDelayIdx = 0
        echoBufL.fill(0f)
        echoBufR.fill(0f)
        echoIdx = 0
        echoFilterL = 0f
        echoFilterR = 0f
    }

    /**
     * Processes one mono vocal sample into stereo output written to [out] at [outOffset], [outOffset + 1].
     */
    fun processStereo(sample: Float, config: DspConfig, out: FloatArray, outOffset: Int) {
        val x = sanitizeSample(sample)
        val reverbMix = config.reverbMix.coerceIn(0f, 0.9f)
        val echoMix = config.echoMix.coerceIn(0f, 0.9f)

        if (reverbMix <= 0.001f && echoMix <= 0.001f) {
            val dry = softLimit(x, 0.94f)
            out[outOffset] = dry
            out[outOffset + 1] = dry
            return
        }

        // Pre-delay for clean vocal articulation
        val preDelaySamples = ((config.preDelayMs / 1000f) * sampleRate).toInt().coerceIn(0, maxPreDelay - 1)
        val preReadIdx = (preDelayIdx - preDelaySamples + maxPreDelay) % maxPreDelay
        val preDelayed = preDelayBuf[preReadIdx]
        preDelayBuf[preDelayIdx] = x
        preDelayIdx = (preDelayIdx + 1) % maxPreDelay

        // Stereo warm ping-pong multi-tap echo
        val echoL: Float
        val echoR: Float
        val delaySamplesL = ((config.echoDelayMs / 1000f) * sampleRate).toInt().coerceIn(32, maxEchoDelay - 1)
        val delaySamplesR = ((config.echoDelayMs * 1.18f / 1000f) * sampleRate).toInt().coerceIn(32, maxEchoDelay - 1)
        val readL = (echoIdx - delaySamplesL + maxEchoDelay) % maxEchoDelay
        val readR = (echoIdx - delaySamplesR + maxEchoDelay) % maxEchoDelay
        val tapL = echoBufL[readL]
        val tapR = echoBufR[readR]

        // Low-pass damp feedback so repeats sound warm and natural like tape/hall echo
        val damp = 0.36f + config.reverbDamping.coerceIn(0.05f, 0.95f) * 0.35f
        echoFilterL = tapL * (1f - damp) + echoFilterL * damp
        echoFilterR = tapR * (1f - damp) + echoFilterR * damp
        val fb = config.echoFeedback.coerceIn(0f, 0.78f)
        echoBufL[echoIdx] = sanitizeSample(x + echoFilterR * fb)
        echoBufR[echoIdx] = sanitizeSample(x * 0.92f + echoFilterL * fb)
        echoIdx = (echoIdx + 1) % maxEchoDelay

        echoL = echoFilterL
        echoR = echoFilterR

        // Feed vocal + subtle echo send into lush Freeverb tank
        val reverbInput = sanitizeSample((preDelayed + (echoL + echoR) * (echoMix * 0.25f)) * 0.022f)
        val feedback = 0.70f + config.reverbSize.coerceIn(0.1f, 0.96f) * 0.27f
        val revDamp = config.reverbDamping.coerceIn(0.05f, 0.95f) * 0.65f

        var sumL = 0f
        var sumR = 0f
        for (i in combsL.indices) {
            sumL += combsL[i].process(reverbInput, feedback, revDamp)
            sumR += combsR[i].process(reverbInput, feedback, revDamp)
        }
        var revL = sumL
        var revR = sumR
        for (i in allPassL.indices) {
            revL = allPassL[i].process(revL)
            revR = allPassR[i].process(revR)
        }

        // Slight stereo width cross-mix
        val wideL = revL * 0.88f + revR * 0.12f
        val wideR = revR * 0.88f + revL * 0.12f

        val dryScale = 1f - reverbMix * 0.22f
        val outL = x * dryScale + echoL * echoMix * 0.78f + wideL * reverbMix * 1.15f
        val outR = x * dryScale + echoR * echoMix * 0.78f + wideR * reverbMix * 1.15f

        out[outOffset] = softLimit(outL, 0.94f)
        out[outOffset + 1] = softLimit(outR, 0.94f)
    }

    private class Comb(size: Int) {
        private val buf = FloatArray(size)
        private var idx = 0
        private var filterStore = 0f

        fun reset() {
            buf.fill(0f)
            idx = 0
            filterStore = 0f
        }

        fun process(input: Float, feedback: Float, damp: Float): Float {
            val out = buf[idx]
            filterStore = sanitizeSample(out * (1f - damp) + filterStore * damp)
            buf[idx] = sanitizeSample(input + filterStore * feedback)
            idx = (idx + 1) % buf.size
            return out
        }
    }

    private class AllPass(size: Int) {
        private val buf = FloatArray(size)
        private var idx = 0

        fun reset() {
            buf.fill(0f)
            idx = 0
        }

        fun process(input: Float): Float {
            val buffered = buf[idx]
            val out = -input + buffered
            buf[idx] = sanitizeSample(input + buffered * 0.5f)
            idx = (idx + 1) % buf.size
            return out
        }
    }
}
