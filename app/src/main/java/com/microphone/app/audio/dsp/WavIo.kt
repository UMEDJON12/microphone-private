package com.microphone.app.audio.dsp

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure Kotlin WAV reader/writer for 16-bit PCM files (44.1 kHz mono dry voice & stereo export).
 */
object WavIo {
    const val DEFAULT_SAMPLE_RATE = 44100

    class Writer(
        val file: File,
        val sampleRate: Int = DEFAULT_SAMPLE_RATE,
        val channels: Int = 1,
    ) : AutoCloseable {
        private val raf: RandomAccessFile
        var dataBytes: Long = 0L
            private set

        init {
            file.parentFile?.mkdirs()
            val existed = file.exists() && file.length() > 44
            raf = RandomAccessFile(file, "rw")
            if (existed) {
                dataBytes = (file.length() - 44L).coerceAtLeast(0L)
                raf.seek(file.length())
            } else {
                raf.setLength(0L)
                raf.write(header(0L, sampleRate, channels))
            }
        }

        fun writePcm16(samples: ShortArray, count: Int) {
            if (count <= 0) return
            val bytes = ByteArray(count * 2)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples, 0, count)
            raf.write(bytes)
            dataBytes += bytes.size
        }

        fun writeFloatStereo(interleaved: FloatArray, frameCount: Int) {
            if (frameCount <= 0) return
            val count = frameCount * 2
            val shorts = ShortArray(count)
            for (i in 0 until count) {
                val clamped = interleaved[i].coerceIn(-1f, 1f)
                shorts[i] = (clamped * 32767f).toInt().toShort()
            }
            writePcm16(shorts, count)
        }

        fun flushHeader() {
            val pos = raf.filePointer
            raf.seek(0L)
            raf.write(header(dataBytes, sampleRate, channels))
            raf.seek(pos)
        }

        override fun close() {
            runCatching { flushHeader() }
            runCatching { raf.close() }
        }
    }

    fun header(dataBytes: Long, sampleRate: Int, channels: Int): ByteArray {
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalSize = (36L + dataBytes).coerceAtMost(0xFFFFFFFFL)
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalSize.toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes.coerceAtMost(0xFFFFFFFFL).toInt())
        }.array()
    }

    data class WavInfo(val sampleRate: Int, val channels: Int, val dataOffset: Long, val dataBytes: Long) {
        val totalFrames: Long get() = if (channels <= 0) 0L else dataBytes / (channels * 2L)
        val durationMs: Long get() = if (sampleRate <= 0) 0L else (totalFrames * 1000L) / sampleRate
    }

    fun inspect(file: File): WavInfo? {
        if (!file.exists() || file.length() < 44L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(12)
                raf.readFully(head)
                if (String(head, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                    String(head, 8, 4, Charsets.US_ASCII) != "WAVE"
                ) return null
                var sr = DEFAULT_SAMPLE_RATE
                var ch = 1
                var pos = 12L
                val chunkHead = ByteArray(8)
                while (pos + 8 <= raf.length()) {
                    raf.seek(pos)
                    raf.readFully(chunkHead)
                    val id = String(chunkHead, 0, 4, Charsets.US_ASCII)
                    val sz = ByteBuffer.wrap(chunkHead, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    if (id == "fmt " && sz >= 16) {
                        val fmt = ByteArray(16)
                        raf.readFully(fmt)
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        val format = bb.short.toInt()
                        if (format != 1) return null
                        ch = bb.short.toInt().coerceAtLeast(1)
                        sr = bb.int.coerceAtLeast(8000)
                    } else if (id == "data") {
                        val actual = minOf(sz, raf.length() - (pos + 8L)).coerceAtLeast(0L)
                        return WavInfo(sr, ch, pos + 8L, actual)
                    }
                    pos += 8L + sz + (sz and 1L)
                }
                null
            }
        }.getOrNull()
    }

    fun readDurationMs(file: File): Long = inspect(file)?.durationMs ?: 0L

    fun readMonoFloats(file: File): FloatArray {
        val info = inspect(file) ?: return FloatArray(0)
        val frames = info.totalFrames.toInt().coerceAtLeast(0)
        val out = FloatArray(frames)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(info.dataOffset)
            val bytes = ByteArray(frames * info.channels * 2)
            raf.readFully(bytes)
            val sb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            if (info.channels == 1) {
                for (i in 0 until frames) out[i] = sb.get() / 32768f
            } else {
                for (i in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until info.channels) sum += sb.get() / 32768f
                    out[i] = sum / info.channels
                }
            }
        }
        return out
    }
}
