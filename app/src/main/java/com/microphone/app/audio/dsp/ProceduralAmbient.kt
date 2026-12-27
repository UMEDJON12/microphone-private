package com.microphone.app.audio.dsp

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight zero-asset procedural ambient nature sound generator.
 * Gives instant stereo rain, waterfall, stream, wind, campfire, and night cricket atmospheres
 * alongside the real CC0 field recordings bundled in res/raw/.
 */
class ProceduralAmbient(private val sampleRate: Int = 44100) {
    private val rng = Random(42)
    private var b0 = 0f; private var b1 = 0f; private var b2 = 0f
    private var b3 = 0f; private var b4 = 0f; private var b5 = 0f; private var b6 = 0f
    private var brownL = 0f
    private var brownR = 0f
    private var lpL = 0f
    private var lpR = 0f
    private var hpL = 0f
    private var hpR = 0f
    private var phase = 0.0
    private var chirpPhase = 0.0
    private var crackleEnv = 0f
    private var dropEnv = 0f
    private var sampleIndex = 0L

    fun reset() {
        b0 = 0f; b1 = 0f; b2 = 0f; b3 = 0f; b4 = 0f; b5 = 0f; b6 = 0f
        brownL = 0f; brownR = 0f; lpL = 0f; lpR = 0f; hpL = 0f; hpR = 0f
        phase = 0.0; chirpPhase = 0.0; crackleEnv = 0f; dropEnv = 0f; sampleIndex = 0L
    }

    private fun white(): Float = rng.nextFloat() * 2f - 1f

    private fun pink(w: Float): Float {
        b0 = 0.99886f * b0 + w * 0.0555179f
        b1 = 0.99332f * b1 + w * 0.0750759f
        b2 = 0.96900f * b2 + w * 0.1538520f
        b3 = 0.86650f * b3 + w * 0.3104856f
        b4 = 0.55000f * b4 + w * 0.5329522f
        b5 = -0.7616f * b5 - w * 0.0168980f
        val p = b0 + b1 + b2 + b3 + b4 + b5 + b6 + w * 0.5362f
        b6 = w * 0.115926f
        return p * 0.11f
    }

    /**
     * Generates one stereo sample for [id] into [out] at [offset], [offset + 1].
     */
    fun nextStereo(id: String, out: FloatArray, offset: Int) {
        val sr = sampleRate.toDouble()
        phase += 1.0 / sr
        sampleIndex++

        var l = 0f
        var r = 0f

        when (id) {
            "synth_rain" -> {
                val pL = pink(white())
                val pR = pink(white())
                lpL += (pL - lpL) * 0.28f
                lpR += (pR - lpR) * 0.26f
                // Occasional gentle rain droplets
                if (rng.nextFloat() < 0.0007f) dropEnv = 0.25f + rng.nextFloat() * 0.35f
                dropEnv *= 0.992f
                val drop = dropEnv * sin(sampleIndex * 0.24).toFloat()
                l = lpL * 0.9f + drop * 0.35f
                r = lpR * 0.9f - drop * 0.20f
            }
            "synth_waterfall" -> {
                val wL = white()
                val wR = white()
                brownL = (brownL + wL * 0.028f) * 0.993f
                brownR = (brownR + wR * 0.028f) * 0.993f
                val pL = pink(wL)
                val pR = pink(wR)
                val swell = 0.85f + 0.15f * sin(phase * 0.45 * 2.0 * PI).toFloat()
                l = (brownL * 1.6f + pL * 0.65f) * swell
                r = (brownR * 1.6f + pR * 0.65f) * swell
            }
            "synth_stream" -> {
                val pL = pink(white())
                val pR = pink(white())
                val lfo = 0.55f + 0.45f * sin(phase * 1.3 * 2.0 * PI + sin(phase * 0.37)).toFloat()
                val lfo2 = 0.55f + 0.45f * sin(phase * 1.7 * 2.0 * PI + 1.1).toFloat()
                val alphaL = 0.06f + lfo * 0.16f
                val alphaR = 0.06f + lfo2 * 0.16f
                lpL += (pL - lpL) * alphaL
                lpR += (pR - lpR) * alphaR
                hpL += (lpL - hpL) * 0.01f
                hpR += (lpR - hpR) * 0.01f
                l = (lpL - hpL) * 1.4f
                r = (lpR - hpR) * 1.4f
            }
            "synth_wind" -> {
                val w = white()
                val gust = 0.25f + 0.75f * ((sin(phase * 0.16 * 2.0 * PI) * 0.5 + 0.5) *
                    (sin(phase * 0.07 * 2.0 * PI + 1.3) * 0.4 + 0.6)).toFloat()
                val cutoff = 0.012f + gust * 0.045f
                val p = pink(w)
                lpL += (p - lpL) * cutoff
                lpR += (pink(white()) - lpR) * (cutoff * 0.9f)
                l = lpL * (0.6f + gust * 1.4f)
                r = lpR * (0.6f + gust * 1.4f)
            }
            "synth_campfire" -> {
                val w = white()
                brownL = (brownL + w * 0.018f) * 0.99f
                lpL += (brownL - lpL) * 0.08f
                if (rng.nextFloat() < 0.00055f) crackleEnv = 0.35f + rng.nextFloat() * 0.55f
                crackleEnv *= 0.96f
                val snap = crackleEnv * white()
                l = lpL * 1.2f + snap * 0.55f
                r = lpL * 1.15f + snap * 0.45f
            }
            "synth_night" -> {
                val p = pink(white())
                lpL += (p - lpL) * 0.04f
                // Soft rhythmic cricket pulse around 4.1 kHz
                val cycle = (phase * 1.4) % 1.0
                val gate = if (cycle < 0.38) {
                    val pulse = sin(cycle * 22.0 * PI)
                    if (pulse > 0.0) pulse.toFloat() else 0f
                } else 0f
                chirpPhase += 4100.0 * 2.0 * PI / sr
                val cricket = sin(chirpPhase).toFloat() * gate * 0.035f
                l = lpL * 0.35f + cricket
                r = lpL * 0.35f + cricket * 0.65f
            }
        }

        out[offset] = sanitizeSample(l * 0.55f)
        out[offset + 1] = sanitizeSample(r * 0.55f)
    }

    companion object {
        fun isSynthId(id: String): Boolean = id.startsWith("synth_")
    }
}
