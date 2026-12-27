package com.microphone.app.audio

import com.microphone.app.audio.dsp.DspConfig
import com.microphone.app.audio.dsp.EchoReverbEngine
import com.microphone.app.audio.dsp.ProceduralAmbient
import com.microphone.app.audio.dsp.VoiceProcessor
import com.microphone.app.audio.dsp.WavIo
import com.microphone.app.audio.dsp.softLimit
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Pure looping PCM16 stereo reader for backing tracks & decoded CC0 nature sounds.
 */
class LoopingStereoReader(file: File?, private val loop: Boolean) : AutoCloseable {
    private val info = file?.let { WavIo.inspect(it) }
    private val raf = if (info != null && file != null) runCatching { RandomAccessFile(file, "r") }.getOrNull() else null
    private val totalFrames = info?.totalFrames ?: 0L
    private var currentFrame = 0L
    private val byteBuf = ByteArray(4096 * 4)
    private var cacheFloats = FloatArray(0)
    private var cacheFrames = 0
    private var cachePos = 0
    private var ended = false

    val isAvailable: Boolean get() = raf != null && info != null && totalFrames > 0L

    init {
        info?.let { raf?.seek(it.dataOffset) }
    }

    fun seekFrame(frame: Long) {
        val inf = info ?: return
        val r = raf ?: return
        if (totalFrames <= 0L) return
        val target = if (loop) {
            ((frame % totalFrames) + totalFrames) % totalFrames
        } else {
            frame.coerceIn(0L, totalFrames)
        }
        currentFrame = target
        cachePos = cacheFrames
        ended = !loop && target >= totalFrames
        runCatching { r.seek(inf.dataOffset + target * inf.channels * 2L) }
    }

    fun nextStereo(out: FloatArray, offset: Int) {
        val inf = info
        val r = raf
        if (inf == null || r == null || ended || totalFrames <= 0L) {
            out[offset] = 0f
            out[offset + 1] = 0f
            return
        }
        if (cachePos >= cacheFrames) {
            val framesLeft = totalFrames - currentFrame
            if (framesLeft <= 0L) {
                if (!loop) {
                    ended = true
                    out[offset] = 0f
                    out[offset + 1] = 0f
                    return
                }
                currentFrame = 0L
                r.seek(inf.dataOffset)
            }
            val frameSize = inf.channels * 2
            val maxFrames = min(byteBuf.size / frameSize, (totalFrames - currentFrame).toInt())
            val toRead = maxFrames * frameSize
            val got = r.read(byteBuf, 0, toRead)
            if (got < frameSize) {
                if (!loop) {
                    ended = true
                    out[offset] = 0f
                    out[offset + 1] = 0f
                    return
                }
                currentFrame = 0L
                r.seek(inf.dataOffset)
                out[offset] = 0f
                out[offset + 1] = 0f
                return
            }
            val framesRead = got / frameSize
            if (cacheFloats.size < framesRead * 2) cacheFloats = FloatArray(framesRead * 2)
            val sb = ByteBuffer.wrap(byteBuf, 0, got).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            if (inf.channels == 1) {
                for (i in 0 until framesRead) {
                    val v = sb.get() / 32768f
                    cacheFloats[i * 2] = v
                    cacheFloats[i * 2 + 1] = v
                }
            } else {
                for (i in 0 until framesRead) {
                    val l = sb.get() / 32768f
                    val rr = sb.get() / 32768f
                    if (inf.channels > 2) {
                        for (c in 2 until inf.channels) sb.get()
                    }
                    cacheFloats[i * 2] = l
                    cacheFloats[i * 2 + 1] = rr
                }
            }
            cacheFrames = framesRead
            cachePos = 0
            currentFrame += framesRead
        }
        out[offset] = cacheFloats[cachePos * 2]
        out[offset + 1] = cacheFloats[cachePos * 2 + 1]
        cachePos++
    }

    override fun close() {
        runCatching { raf?.close() }
    }
}

/**
 * Offline studio mixdown renderer:
 * Voice (dry WAV) -> VoiceProcessor -> EchoReverbEngine + tail ->
 * Backing Track (with auto-ducking) + Nature Sound (real CC0 / custom / synth with auto-ducking) ->
 * Fade-in / Fade-out -> Soft Master Limiter -> Stereo 44.1 kHz WAV.
 */
object ProjectMixer {
    const val SAMPLE_RATE = 44100

    fun renderMixToWav(
        voiceWav: File,
        backingPcm: File?,
        ambientRealPcm: File?,
        configRaw: DspConfig,
        outputWav: File,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int) -> Unit = {},
    ): Boolean {
        val config = configRaw.sanitized()
        val voiceInfo = WavIo.inspect(voiceWav) ?: return false
        val voiceFrames = voiceInfo.totalFrames
        if (voiceFrames <= 0L) return false

        val tailFrames = (config.tailSeconds() * SAMPLE_RATE).toLong()
        val totalFrames = voiceFrames + tailFrames
        val fadeInFrames = (config.fadeInSec * SAMPLE_RATE).toLong().coerceAtMost(totalFrames / 2)
        val fadeOutFrames = (config.fadeOutSec * SAMPLE_RATE).toLong().coerceAtMost(totalFrames / 2)

        val voiceProc = VoiceProcessor(SAMPLE_RATE)
        val echoReverb = EchoReverbEngine(SAMPLE_RATE)
        val synth = ProceduralAmbient(SAMPLE_RATE)
        val useSynth = ProceduralAmbient.isSynthId(config.ambientId)

        val voiceBuf = FloatArray(2)
        val backBuf = FloatArray(2)
        val ambBuf = FloatArray(2)
        val outChunkFrames = 1024
        val outInterleaved = FloatArray(outChunkFrames * 2)

        outputWav.parentFile?.mkdirs()
        if (outputWav.exists()) outputWav.delete()

        RandomAccessFile(voiceWav, "r").use { vRaf ->
            vRaf.seek(voiceInfo.dataOffset)
            val vBytes = ByteArray(outChunkFrames * voiceInfo.channels * 2)

            LoopingStereoReader(backingPcm, config.backingLoop).use { backing ->
                LoopingStereoReader(if (useSynth) null else ambientRealPcm, config.ambientLoop).use { ambient ->
                    WavIo.Writer(outputWav, SAMPLE_RATE, 2).use { writer ->
                        var rendered = 0L
                        var lastPct = -1
                        while (rendered < totalFrames) {
                            if (isCancelled()) return false
                            val chunk = min(outChunkFrames.toLong(), totalFrames - rendered).toInt()
                            val vRemain = (voiceFrames - rendered).coerceAtLeast(0L)
                            val vFramesToRead = min(chunk.toLong(), vRemain).toInt()
                            val monoSamples = FloatArray(chunk)

                            if (vFramesToRead > 0) {
                                val byteCount = vFramesToRead * voiceInfo.channels * 2
                                val got = vRaf.read(vBytes, 0, byteCount).coerceAtLeast(0)
                                val framesGot = got / (voiceInfo.channels * 2)
                                val sb = ByteBuffer.wrap(vBytes, 0, got).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                for (i in 0 until framesGot) {
                                    if (voiceInfo.channels == 1) {
                                        monoSamples[i] = sb.get() / 32768f
                                    } else {
                                        var sum = 0f
                                        for (c in 0 until voiceInfo.channels) sum += sb.get() / 32768f
                                        monoSamples[i] = sum / voiceInfo.channels
                                    }
                                }
                            }

                            for (i in 0 until chunk) {
                                val idx = rendered + i
                                val processedVoice = voiceProc.processSample(monoSamples[i], config)
                                echoReverb.processStereo(processedVoice, config, voiceBuf, 0)

                                val speech = voiceProc.speechEnvelope
                                var mixL = voiceBuf[0]
                                var mixR = voiceBuf[1]

                                if (backing.isAvailable && config.backingVolume > 0.001f) {
                                    backing.nextStereo(backBuf, 0)
                                    val duckGain = 1f - speech * config.backingDucking
                                    val bGain = config.backingVolume * duckGain
                                    mixL += backBuf[0] * bGain
                                    mixR += backBuf[1] * bGain
                                }

                                if (config.ambientId != AmbientCatalog.NONE && config.ambientVolume > 0.001f) {
                                    if (useSynth) {
                                        synth.nextStereo(config.ambientId, ambBuf, 0)
                                    } else if (ambient.isAvailable) {
                                        ambient.nextStereo(ambBuf, 0)
                                    } else {
                                        ambBuf[0] = 0f
                                        ambBuf[1] = 0f
                                    }
                                    val ambDuck = 1f - speech * config.ambientDucking
                                    val aGain = config.ambientVolume * ambDuck
                                    mixL += ambBuf[0] * aGain
                                    mixR += ambBuf[1] * aGain
                                }

                                // Smooth master fade-in / fade-out
                                var fade = 1f
                                if (fadeInFrames > 0L && idx < fadeInFrames) {
                                    fade *= idx.toFloat() / fadeInFrames.toFloat()
                                }
                                if (fadeOutFrames > 0L && idx >= totalFrames - fadeOutFrames) {
                                    fade *= ((totalFrames - idx).coerceAtLeast(0L)).toFloat() / fadeOutFrames.toFloat()
                                }

                                outInterleaved[i * 2] = softLimit(mixL * fade, 0.95f)
                                outInterleaved[i * 2 + 1] = softLimit(mixR * fade, 0.95f)
                            }

                            writer.writeFloatStereo(outInterleaved, chunk)
                            rendered += chunk
                            val pct = ((rendered * 100L) / totalFrames).toInt().coerceIn(0, 99)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
        }
        onProgress(100)
        return outputWav.exists() && outputWav.length() > 44L
    }
}
