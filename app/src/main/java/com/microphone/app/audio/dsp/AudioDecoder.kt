package com.microphone.app.audio.dsp

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Decodes any Android-supported audio file (MP3, WAV, M4A/AAC, OGG, Opus, FLAC)
 * into a 44.1 kHz stereo 16-bit PCM file for smooth, glitch-free looping and mixing.
 */
object AudioTranscoder {
    const val SAMPLE_RATE = 44100

    fun decodeUriToStereoPcm(context: Context, uri: Uri, outFile: File, maxSeconds: Int = 600): Boolean {
        val extractor = MediaExtractor()
        return runCatching {
            extractor.setDataSource(context, uri, null)
            decodeExtractor(extractor, outFile, maxSeconds)
        }.getOrDefault(false).also {
            runCatching { extractor.release() }
        }
    }

    fun decodeRawToStereoPcm(afd: AssetFileDescriptor, outFile: File, maxSeconds: Int = 120): Boolean {
        val extractor = MediaExtractor()
        return runCatching {
            extractor.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            decodeExtractor(extractor, outFile, maxSeconds)
        }.getOrDefault(false).also {
            runCatching { extractor.release() }
        }
    }

    private fun decodeExtractor(extractor: MediaExtractor, outFile: File, maxSeconds: Int): Boolean {
        var audioTrack = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) {
                audioTrack = i
                format = f
                break
            }
        }
        if (audioTrack < 0 || format == null) return false
        extractor.selectTrack(audioTrack)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return false

        val codec = MediaCodec.createDecoderByType(mime)
        outFile.parentFile?.mkdirs()
        val tmp = File(outFile.parentFile, outFile.name + ".tmp")
        val maxFrames = maxSeconds.toLong() * SAMPLE_RATE
        var totalFrames = 0L

        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcCh = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            WavIo.Writer(tmp, SAMPLE_RATE, 2).use { writer ->
                while (!outputDone && totalFrames < maxFrames) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx) ?: continue
                            val sampleSize = extractor.readSampleData(buf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val nf = codec.outputFormat
                            if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) srcRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) srcCh = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        outIdx >= 0 -> {
                            if (info.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val sb = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val samples = ShortArray(sb.remaining())
                                    sb.get(samples)
                                    val stereo = resampleToStereo44k(samples, srcRate, srcCh)
                                    val framesHere = stereo.size / 2
                                    val allowed = min(framesHere.toLong(), maxFrames - totalFrames).toInt()
                                    if (allowed > 0) {
                                        writer.writePcm16(stereo, allowed * 2)
                                        totalFrames += allowed
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }
            if (totalFrames <= 0L) {
                tmp.delete()
                return false
            }
            if (outFile.exists()) outFile.delete()
            return tmp.renameTo(outFile) || (tmp.copyTo(outFile, overwrite = true).let { tmp.delete(); true })
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    private fun resampleToStereo44k(input: ShortArray, srcRate: Int, srcCh: Int): ShortArray {
        val ch = srcCh.coerceAtLeast(1)
        val srcFrames = input.size / ch
        if (srcFrames <= 0) return ShortArray(0)
        if (srcRate == SAMPLE_RATE && ch == 2) return input

        val dstFrames = if (srcRate == SAMPLE_RATE) srcFrames
        else ((srcFrames.toLong() * SAMPLE_RATE) / srcRate.coerceAtLeast(1)).toInt().coerceAtLeast(1)
        val out = ShortArray(dstFrames * 2)
        val ratio = srcRate.toDouble() / SAMPLE_RATE.toDouble()
        for (i in 0 until dstFrames) {
            val pos = i * ratio
            val idx0 = pos.toInt().coerceIn(0, srcFrames - 1)
            val idx1 = (idx0 + 1).coerceAtMost(srcFrames - 1)
            val frac = (pos - idx0).toFloat()

            val l0 = input[idx0 * ch]
            val r0 = if (ch >= 2) input[idx0 * ch + 1] else l0
            val l1 = input[idx1 * ch]
            val r1 = if (ch >= 2) input[idx1 * ch + 1] else l1

            out[i * 2] = (l0 + (l1 - l0) * frac).toInt().coerceIn(-32768, 32767).toShort()
            out[i * 2 + 1] = (r0 + (r1 - r0) * frac).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    /**
     * Encodes a 44.1 kHz stereo 16-bit PCM WAV file to AAC-LC M4A (192 kbps) using MediaCodec + MediaMuxer.
     */
    fun encodeWavToM4a(wavFile: File, m4aFile: File, onProgress: (Int) -> Unit = {}): Boolean {
        val wavInfo = WavIo.inspect(wavFile) ?: return false
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384 * 4)
        }
        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        m4aFile.parentFile?.mkdirs()
        if (m4aFile.exists()) m4aFile.delete()
        val muxer = MediaMuxer(m4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var trackIndex = -1

        return try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            val bufInfo = MediaCodec.BufferInfo()
            RandomAccessFile(wavFile, "r").use { raf ->
                raf.seek(wavInfo.dataOffset)
                var remaining = wavInfo.dataBytes
                val total = wavInfo.dataBytes.coerceAtLeast(1L)
                var readBytes = 0L
                val chunk = ByteArray(8192)
                var inputDone = false
                var outputDone = false
                var ptsUs = 0L
                var lastPct = -1

                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = encoder.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = encoder.getInputBuffer(inIdx) ?: continue
                            inBuf.clear()
                            val toRead = minOf(chunk.size.toLong(), inBuf.capacity().toLong(), remaining).toInt()
                            if (toRead <= 0) {
                                encoder.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                val got = raf.read(chunk, 0, toRead)
                                if (got <= 0) {
                                    encoder.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    inBuf.put(chunk, 0, got)
                                    val frames = got / 4L
                                    encoder.queueInputBuffer(inIdx, 0, got, ptsUs, 0)
                                    ptsUs += (frames * 1_000_000L) / SAMPLE_RATE
                                    remaining -= got
                                    readBytes += got
                                    val pct = ((readBytes * 100L) / total).toInt().coerceIn(0, 99)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        onProgress(pct)
                                    }
                                }
                            }
                        }
                    }

                    val outIdx = encoder.dequeueOutputBuffer(bufInfo, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val outBuf = encoder.getOutputBuffer(outIdx)
                            if (outBuf != null && (bufInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufInfo.size > 0 && muxerStarted) {
                                outBuf.position(bufInfo.offset)
                                outBuf.limit(bufInfo.offset + bufInfo.size)
                                muxer.writeSampleData(trackIndex, outBuf, bufInfo)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }
            onProgress(100)
            m4aFile.exists() && m4aFile.length() > 0L
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }
}
