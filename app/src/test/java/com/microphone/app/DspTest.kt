package com.microphone.app

import com.microphone.app.audio.dsp.DspConfig
import com.microphone.app.audio.dsp.EchoPreset
import com.microphone.app.audio.dsp.EchoReverbEngine
import com.microphone.app.audio.dsp.ProceduralAmbient
import com.microphone.app.audio.dsp.VoiceProcessor
import com.microphone.app.audio.dsp.WavIo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class DspTest {
    @Test
    fun echoReverbAllPresetsFiniteAndBounded() {
        val out = FloatArray(2)
        for (preset in EchoPreset.entries) {
            val engine = EchoReverbEngine(44100)
            val voice = VoiceProcessor(44100)
            val cfg = DspConfig().withPreset(preset).sanitized()
            var maxAbs = 0f
            for (i in 0 until 22050) {
                val input = if (i < 12000) (sin(2.0 * PI * 220.0 * i / 44100.0) * 0.65).toFloat() else 0f
                val v = voice.processSample(input, cfg)
                engine.processStereo(v, cfg, out, 0)
                assertTrue("NaN/Inf in preset ${preset.id}", out[0].isFinite() && out[1].isFinite())
                maxAbs = maxOf(maxAbs, abs(out[0]), abs(out[1]))
            }
            assertTrue("Preset ${preset.id} clipped above 1.0: $maxAbs", maxAbs <= 1.0f)
            assertTrue("Preset ${preset.id} produced silence", maxAbs > 0.05f)
        }
    }

    @Test
    fun deepEchoProducesDistinctTailAfterInputStops() {
        val engine = EchoReverbEngine(44100)
        val cfg = DspConfig().withPreset(EchoPreset.DEEP_ECHO).sanitized()
        val out = FloatArray(2)
        for (i in 0 until 4410) {
            val x = if (i < 1000) (sin(2.0 * PI * 440.0 * i / 44100.0) * 0.7).toFloat() else 0f
            engine.processStereo(x, cfg, out, 0)
        }
        var tailEnergy = 0.0
        for (i in 0 until 44100) {
            engine.processStereo(0f, cfg, out, 0)
            tailEnergy += (out[0] * out[0] + out[1] * out[1])
        }
        assertTrue("Expected audible echo/reverb tail, got $tailEnergy", tailEnergy > 5.0)
    }

    @Test
    fun proceduralAmbientGeneratesCleanSignalForAllPresets() {
        val out = FloatArray(2)
        val ids = listOf("synth_rain", "synth_waterfall", "synth_stream", "synth_wind", "synth_campfire", "synth_night")
        for (id in ids) {
            val amb = ProceduralAmbient(44100)
            var energy = 0.0
            var peak = 0f
            for (i in 0 until 8820) {
                amb.nextStereo(id, out, 0)
                assertTrue(out[0].isFinite() && out[1].isFinite())
                energy += out[0] * out[0] + out[1] * out[1]
                peak = maxOf(peak, abs(out[0]), abs(out[1]))
            }
            assertTrue("Ambient $id too quiet: $energy", energy > 0.1)
            assertTrue("Ambient $id clipped: $peak", peak <= 1.0f)
        }
    }

    @Test
    fun wavRoundTripPreservesDurationAndSamples() {
        val tmp = File.createTempFile("mic_test_", ".wav")
        try {
            val samples = ShortArray(4410) { i -> (sin(2.0 * PI * 440.0 * i / 44100.0) * 16000).toInt().toShort() }
            WavIo.Writer(tmp, 44100, 1).use { it.writePcm16(samples, samples.size) }
            val info = WavIo.inspect(tmp)!!
            assertEquals(44100, info.sampleRate)
            assertEquals(1, info.channels)
            assertEquals(100L, info.durationMs)
            val floats = WavIo.readMonoFloats(tmp)
            assertEquals(4410, floats.size)
        } finally {
            tmp.delete()
        }
    }
}
