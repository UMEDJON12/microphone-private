package com.microphone.app.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

data class PlayerSnapshot(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val filePath: String = "",
)

/**
 * Real-time DSP project player!
 * Lets the narrator change echo preset, reverb size, echo delay, warmth, backing music volume,
 * nature sound, and auto-ducking LIVE while listening — zero waiting for re-render.
 */
class ProjectPlayer {
    private val sampleRate = 44100
    private val playing = AtomicBoolean(false)
    private val seekRequestFrame = AtomicLong(-1L)
    private val configRef = AtomicReference(DspConfig())
    private var worker: Thread? = null

    @Volatile
    private var backingFile: File? = null

    @Volatile
    private var ambientRealFile: File? = null

    @Volatile
    private var currentPath: String = ""

    private var onSnapshot: (PlayerSnapshot) -> Unit = {}

    fun setSnapshotListener(listener: (PlayerSnapshot) -> Unit) {
        onSnapshot = listener
    }

    fun updateConfig(config: DspConfig) {
        configRef.set(config.sanitized())
    }

    fun updateTracks(backingPcm: File?, ambientRealPcm: File?) {
        backingFile = backingPcm
        ambientRealFile = ambientRealPcm
    }

    fun seekToMs(ms: Long) {
        seekRequestFrame.set(((ms.coerceAtLeast(0L) * sampleRate) / 1000L))
    }

    fun isPlaying(): Boolean = playing.get()

    fun play(
        voiceWav: File,
        backingPcm: File?,
        ambientRealPcm: File?,
        config: DspConfig,
        startMs: Long = 0L,
    ) {
        stop()
        val info = WavIo.inspect(voiceWav) ?: return
        if (info.totalFrames <= 0L) return

        configRef.set(config.sanitized())
        backingFile = backingPcm
        ambientRealFile = ambientRealPcm
        currentPath = voiceWav.absolutePath
        playing.set(true)
        seekRequestFrame.set((startMs.coerceAtLeast(0L) * sampleRate) / 1000L)

        val chunkFrames = 512
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, chunkFrames * 4 * 4))
                .build()
        }.getOrNull() ?: run {
            playing.set(false)
            return
        }

        worker = Thread({
            val vBytes = ByteArray(chunkFrames * info.channels * 2)
            val mono = FloatArray(chunkFrames)
            val outShorts = ShortArray(chunkFrames * 2)
            val voiceBuf = FloatArray(2)
            val backBuf = FloatArray(2)
            val ambBuf = FloatArray(2)

            val voiceProc = VoiceProcessor(sampleRate)
            val echoReverb = EchoReverbEngine(sampleRate)
            val synth = ProceduralAmbient(sampleRate)

            var activeBackFile: File? = backingFile
            var activeAmbFile: File? = ambientRealFile
            var backReader = LoopingStereoReader(activeBackFile, configRef.get().backingLoop)
            var ambReader = LoopingStereoReader(activeAmbFile, configRef.get().ambientLoop)

            var currentFrame = 0L
            var lastUiMs = 0L

            try {
                RandomAccessFile(voiceWav, "r").use { raf ->
                    raf.seek(info.dataOffset)
                    track.play()

                    while (playing.get()) {
                        val cfg = configRef.get()
                        val tailFrames = (cfg.tailSeconds() * sampleRate).toLong()
                        val totalFrames = info.totalFrames + tailFrames

                        val seek = seekRequestFrame.getAndSet(-1L)
                        if (seek >= 0L) {
                            currentFrame = seek.coerceIn(0L, totalFrames)
                            val voicePos = currentFrame.coerceAtMost(info.totalFrames)
                            raf.seek(info.dataOffset + voicePos * info.channels * 2L)
                            backReader.seekFrame(currentFrame)
                            ambReader.seekFrame(currentFrame)
                            echoReverb.reset()
                            voiceProc.reset()
                        }

                        // Hot-swap backing or ambient tracks live
                        if (backingFile !== activeBackFile) {
                            backReader.close()
                            activeBackFile = backingFile
                            backReader = LoopingStereoReader(activeBackFile, cfg.backingLoop)
                            backReader.seekFrame(currentFrame)
                        }
                        if (ambientRealFile !== activeAmbFile) {
                            ambReader.close()
                            activeAmbFile = ambientRealFile
                            ambReader = LoopingStereoReader(activeAmbFile, cfg.ambientLoop)
                            ambReader.seekFrame(currentFrame)
                        }

                        if (currentFrame >= totalFrames) break

                        val n = min(chunkFrames.toLong(), totalFrames - currentFrame).toInt()
                        mono.fill(0f, 0, n)
                        val vRem = (info.totalFrames - currentFrame).coerceAtLeast(0L)
                        val vRead = min(n.toLong(), vRem).toInt()
                        if (vRead > 0) {
                            val got = raf.read(vBytes, 0, vRead * info.channels * 2).coerceAtLeast(0)
                            val gotFrames = got / (info.channels * 2)
                            val sb = ByteBuffer.wrap(vBytes, 0, got).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            for (i in 0 until gotFrames) {
                                if (info.channels == 1) {
                                    mono[i] = sb.get() / 32768f
                                } else {
                                    var sum = 0f
                                    for (c in 0 until info.channels) sum += sb.get() / 32768f
                                    mono[i] = sum / info.channels
                                }
                            }
                        }

                        val useSynth = ProceduralAmbient.isSynthId(cfg.ambientId)
                        for (i in 0 until n) {
                            val processed = voiceProc.processSample(mono[i], cfg)
                            echoReverb.processStereo(processed, cfg, voiceBuf, 0)
                            val speech = voiceProc.speechEnvelope
                            var l = voiceBuf[0]
                            var r = voiceBuf[1]

                            if (backReader.isAvailable && cfg.backingVolume > 0.001f) {
                                backReader.nextStereo(backBuf, 0)
                                val bg = cfg.backingVolume * (1f - speech * cfg.backingDucking)
                                l += backBuf[0] * bg
                                r += backBuf[1] * bg
                            }
                            if (cfg.ambientId != AmbientCatalog.NONE && cfg.ambientVolume > 0.001f) {
                                if (useSynth) {
                                    synth.nextStereo(cfg.ambientId, ambBuf, 0)
                                } else if (ambReader.isAvailable) {
                                    ambReader.nextStereo(ambBuf, 0)
                                } else {
                                    ambBuf[0] = 0f; ambBuf[1] = 0f
                                }
                                val ag = cfg.ambientVolume * (1f - speech * cfg.ambientDucking)
                                l += ambBuf[0] * ag
                                r += ambBuf[1] * ag
                            }

                            outShorts[i * 2] = (softLimit(l, 0.95f) * 32767f).toInt().toShort()
                            outShorts[i * 2 + 1] = (softLimit(r, 0.95f) * 32767f).toInt().toShort()
                        }

                        track.write(outShorts, 0, n * 2)
                        currentFrame += n

                        val now = System.currentTimeMillis()
                        if (now - lastUiMs >= 90L) {
                            lastUiMs = now
                            onSnapshot(
                                PlayerSnapshot(
                                    isPlaying = true,
                                    positionMs = (currentFrame * 1000L) / sampleRate,
                                    durationMs = (totalFrames * 1000L) / sampleRate,
                                    filePath = currentPath,
                                )
                            )
                        }
                    }
                }
            } finally {
                backReader.close()
                ambReader.close()
                runCatching { track.stop() }
                runCatching { track.release() }
                playing.set(false)
                onSnapshot(
                    PlayerSnapshot(
                        isPlaying = false,
                        positionMs = 0L,
                        durationMs = (info.totalFrames * 1000L) / sampleRate,
                        filePath = currentPath,
                    )
                )
            }
        }, "mic-project-player").apply { start() }
    }

    fun stop() {
        playing.set(false)
        runCatching { worker?.join(1500L) }
        worker = null
    }
}
