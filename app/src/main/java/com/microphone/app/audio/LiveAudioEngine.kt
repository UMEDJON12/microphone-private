package com.microphone.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import com.microphone.app.audio.dsp.DspConfig
import com.microphone.app.audio.dsp.EchoReverbEngine
import com.microphone.app.audio.dsp.ProceduralAmbient
import com.microphone.app.audio.dsp.VoiceProcessor
import com.microphone.app.audio.dsp.WavIo
import com.microphone.app.audio.dsp.softLimit
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

enum class OutputRoute { SPEAKER, WIRED_HEADPHONES, BLUETOOTH }

enum class RecorderStatus { IDLE, RECORDING, PAUSED }

data class RecorderSnapshot(
    val status: RecorderStatus = RecorderStatus.IDLE,
    val elapsedMs: Long = 0L,
    val level: Float = 0f,
    val clipped: Boolean = false,
    val route: OutputRoute = OutputRoute.SPEAKER,
    val liveMonitoringActive: Boolean = false,
)

/**
 * Full-duplex non-destructive voice recorder:
 * - Always writes clean DRY 44.1 kHz mono WAV (so echo/music/nature can be swapped freely afterward!)
 * - Optionally plays backing track + nature sound loop during recording
 * - Smart live echo monitoring: enabled automatically ONLY when wired/USB headphones are connected;
 *   safely muted on speaker (prevents feedback) and warned on Bluetooth (inherent OS latency).
 */
class LiveAudioEngine(private val context: Context) {
    private val sampleRate = 44100
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val configRef = AtomicReference(DspConfig())
    private val liveMonitorRequested = AtomicBoolean(true)
    private var backingFile: File? = null
    private var ambientRealFile: File? = null
    private var worker: Thread? = null
    private var onSnapshot: (RecorderSnapshot) -> Unit = {}

    @Volatile
    private var activeVoiceFile: File? = null

    @Volatile
    private var recordedFrames: Long = 0L

    fun detectOutputRoute(): OutputRoute {
        val am = context.getSystemService(AudioManager::class.java) ?: return OutputRoute.SPEAKER
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        var hasBt = false
        for (d in devices) {
            when (d.type) {
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_USB_DEVICE -> return OutputRoute.WIRED_HEADPHONES
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_BLE_HEADSET -> hasBt = true
            }
        }
        return if (hasBt) OutputRoute.BLUETOOTH else OutputRoute.SPEAKER
    }

    fun updateConfig(config: DspConfig) {
        configRef.set(config.sanitized())
    }

    fun setLiveMonitorEnabled(enabled: Boolean) {
        liveMonitorRequested.set(enabled)
    }

    fun setTracks(backingPcm: File?, ambientRealPcm: File?) {
        backingFile = backingPcm
        ambientRealFile = ambientRealPcm
    }

    fun setSnapshotListener(listener: (RecorderSnapshot) -> Unit) {
        onSnapshot = listener
    }

    @SuppressLint("MissingPermission")
    fun startRecording(
        targetWav: File,
        micSource: Int = MediaRecorder.AudioSource.MIC,
    ): Boolean {
        if (running.get()) return false
        activeVoiceFile = targetWav
        recordedFrames = 0L
        paused.set(false)
        running.set(true)

        val minInBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)
        val bufferFrames = 512
        val inBufSize = maxOf(minInBuf, bufferFrames * 2 * 4)

        val recorder = runCatching {
            AudioRecord(
                micSource,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                inBufSize,
            )
        }.getOrNull() ?: runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                inBufSize,
            )
        }.getOrNull()

        if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder?.release() }
            running.set(false)
            return false
        }

        val minOutBuf = AudioTrack.getMinBufferSize(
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
                .setBufferSizeInBytes(maxOf(minOutBuf, bufferFrames * 4 * 4))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        }.getOrNull()

        worker = Thread({
            val inShorts = ShortArray(bufferFrames)
            val outShorts = ShortArray(bufferFrames * 2)
            val voiceBuf = FloatArray(2)
            val backBuf = FloatArray(2)
            val ambBuf = FloatArray(2)
            val voiceProc = VoiceProcessor(sampleRate)
            val echoReverb = EchoReverbEngine(sampleRate)
            val synth = ProceduralAmbient(sampleRate)

            var lastUiMs = 0L
            var lastRouteCheckMs = 0L
            var route = detectOutputRoute()
            var peakHold = false

            val localBack = backingFile
            val localAmb = ambientRealFile

            try {
                WavIo.Writer(targetWav, sampleRate, 1).use { writer ->
                    LoopingStereoReader(localBack, configRef.get().backingLoop).use { backReader ->
                        LoopingStereoReader(localAmb, configRef.get().ambientLoop).use { ambReader ->
                            recorder.startRecording()
                            runCatching { track?.play() }

                            while (running.get()) {
                                val now = System.currentTimeMillis()
                                if (now - lastRouteCheckMs > 1200L) {
                                    route = detectOutputRoute()
                                    lastRouteCheckMs = now
                                }
                                val cfg = configRef.get()
                                val monitorOn = liveMonitorRequested.get() && route == OutputRoute.WIRED_HEADPHONES

                                val read = recorder.read(inShorts, 0, bufferFrames)
                                if (read <= 0) continue

                                val isPaused = paused.get()
                                var sumSq = 0.0
                                var localClip = false
                                val useSynth = ProceduralAmbient.isSynthId(cfg.ambientId)

                                if (!isPaused) {
                                    writer.writePcm16(inShorts, read)
                                    recordedFrames += read
                                }

                                val playTrack = track != null && !isPaused &&
                                    (monitorOn || (route != OutputRoute.SPEAKER && (backReader.isAvailable || cfg.ambientId != AmbientCatalog.NONE)) ||
                                        (route == OutputRoute.SPEAKER && (backReader.isAvailable || cfg.ambientId != AmbientCatalog.NONE)))

                                for (i in 0 until read) {
                                    val s = inShorts[i] / 32768f
                                    if (!isPaused) {
                                        sumSq += s * s
                                        if (kotlin.math.abs(inShorts[i].toInt()) >= 32500) localClip = true
                                    }
                                    if (playTrack) {
                                        var outL = 0f
                                        var outR = 0f
                                        val processed = voiceProc.processSample(if (isPaused) 0f else s, cfg)
                                        if (monitorOn) {
                                            echoReverb.processStereo(processed, cfg, voiceBuf, 0)
                                            outL += voiceBuf[0]
                                            outR += voiceBuf[1]
                                        }
                                        val speech = voiceProc.speechEnvelope
                                        // Play backing music & nature sound during recording (best with headphones)
                                        if (backReader.isAvailable && cfg.backingVolume > 0.001f) {
                                            backReader.nextStereo(backBuf, 0)
                                            val bg = cfg.backingVolume * (1f - speech * cfg.backingDucking) *
                                                if (route == OutputRoute.SPEAKER) 0.45f else 1f
                                            outL += backBuf[0] * bg
                                            outR += backBuf[1] * bg
                                        }
                                        if (cfg.ambientId != AmbientCatalog.NONE && cfg.ambientVolume > 0.001f) {
                                            if (useSynth) {
                                                synth.nextStereo(cfg.ambientId, ambBuf, 0)
                                            } else if (ambReader.isAvailable) {
                                                ambReader.nextStereo(ambBuf, 0)
                                            } else {
                                                ambBuf[0] = 0f; ambBuf[1] = 0f
                                            }
                                            val ag = cfg.ambientVolume * (1f - speech * cfg.ambientDucking) *
                                                if (route == OutputRoute.SPEAKER) 0.45f else 1f
                                            outL += ambBuf[0] * ag
                                            outR += ambBuf[1] * ag
                                        }
                                        outShorts[i * 2] = (softLimit(outL, 0.94f) * 32767f).toInt().toShort()
                                        outShorts[i * 2 + 1] = (softLimit(outR, 0.94f) * 32767f).toInt().toShort()
                                    }
                                }

                                if (playTrack && track != null) {
                                    track.write(outShorts, 0, read * 2, AudioTrack.WRITE_NON_BLOCKING)
                                }

                                if (localClip) peakHold = true
                                if (now - lastUiMs >= 65L) {
                                    lastUiMs = now
                                    val rms = if (!isPaused && read > 0) sqrt(sumSq / read).toFloat() else 0f
                                    val level = (rms * 3.8f).coerceIn(0f, 1f)
                                    onSnapshot(
                                        RecorderSnapshot(
                                            status = if (isPaused) RecorderStatus.PAUSED else RecorderStatus.RECORDING,
                                            elapsedMs = (recordedFrames * 1000L) / sampleRate,
                                            level = level,
                                            clipped = peakHold,
                                            route = route,
                                            liveMonitoringActive = monitorOn && !isPaused,
                                        )
                                    )
                                    peakHold = false
                                }
                            }
                        }
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                runCatching { track?.stop() }
                runCatching { track?.release() }
                running.set(false)
                paused.set(false)
                onSnapshot(RecorderSnapshot(status = RecorderStatus.IDLE, route = route))
            }
        }, "mic-live-engine").apply {
            priority = Thread.MAX_PRIORITY - 1
            start()
        }
        return true
    }

    fun togglePause(): Boolean {
        if (!running.get()) return false
        val next = !paused.get()
        paused.set(next)
        return next
    }

    fun stopRecording(): File? {
        running.set(false)
        paused.set(false)
        runCatching { worker?.join(2000L) }
        worker = null
        return activeVoiceFile?.takeIf { it.exists() && it.length() > 44L }
    }

    fun isRecording(): Boolean = running.get()
}
