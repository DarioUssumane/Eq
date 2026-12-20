package com.example.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

/**
 * Decodes local audio files (MP3, WAV, FLAC, OGG, M4A, AAC, WebM) from a SAF content Uri
 * into normalized stereo float PCM samples at the engine sample rate, with seek and loop support.
 */
class AudioFileDecoder(
    private val context: Context,
    private val uri: Uri,
    private val targetSampleRate: Int = 48000,
) {
    private var extractor: MediaExtractor? = null
    private var codec: MediaCodec? = null
    private var sourceSampleRate = targetSampleRate
    private var sourceChannels = 2
    private var inputEos = false
    private var outputEos = false
    private val bufferInfo = MediaCodec.BufferInfo()

    private var pendingStereo = FloatArray(0)
    private var pendingOffset = 0
    private var pendingLength = 0 // number of stereo frames available

    @Volatile
    var durationSeconds: Double = 0.0
        private set

    @Volatile
    var currentSeconds: Double = 0.0
        private set

    @Volatile
    var displayName: String = "Audio File"
        private set

    @Volatile
    var loop: Boolean = true

    @Volatile
    var reachedEnd: Boolean = false
        private set

    private var opened = false

    @Synchronized
    fun open(): Boolean {
        release()
        return runCatching {
            displayName = queryDisplayName(uri) ?: "Audio File"
            val ext = MediaExtractor()
            ext.setDataSource(context, uri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until ext.trackCount) {
                val f = ext.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) {
                ext.release()
                return false
            }
            ext.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: run {
                ext.release()
                return false
            }
            sourceSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                targetSampleRate
            }
            sourceChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                2
            }
            durationSeconds = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
            } else {
                0.0
            }

            val dec = MediaCodec.createDecoderByType(mime)
            dec.configure(format, null, null, 0)
            dec.start()
            extractor = ext
            codec = dec
            inputEos = false
            outputEos = false
            reachedEnd = false
            currentSeconds = 0.0
            pendingOffset = 0
            pendingLength = 0
            opened = true
            true
        }.getOrElse {
            release()
            false
        }
    }

    @Synchronized
    fun seekTo(seconds: Double) {
        if (!opened) return
        val clamped = if (durationSeconds > 0.0) seconds.coerceIn(0.0, durationSeconds) else seconds.coerceAtLeast(0.0)
        runCatching {
            extractor?.seekTo((clamped * 1_000_000.0).toLong(), MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            codec?.flush()
            inputEos = false
            outputEos = false
            reachedEnd = false
            pendingOffset = 0
            pendingLength = 0
            currentSeconds = clamped
        }
    }

    /**
     * Fills [outL] and [outR] with up to [frames] stereo samples.
     * Uses linear interpolation resampling when source sample rate differs from engine rate.
     */
    @Synchronized
    fun readStereo(outL: FloatArray, outR: FloatArray, frames: Int) {
        if (!opened) {
            outL.fill(0f, 0, frames)
            outR.fill(0f, 0, frames)
            return
        }
        val ratio = sourceSampleRate.toDouble() / targetSampleRate.toDouble()
        var frac = 0.0
        for (i in 0 until frames) {
            while (pendingLength < 2 && !outputEos) {
                if (!decodeNextChunk()) break
            }
            if (pendingLength <= 0) {
                if (loop && durationSeconds > 0.0) {
                    seekTo(0.0)
                    decodeNextChunk()
                } else {
                    reachedEnd = true
                    outL.fill(0f, i, frames)
                    outR.fill(0f, i, frames)
                    return
                }
            }
            if (pendingLength > 0) {
                val baseIdx = pendingOffset * 2
                val l0 = pendingStereo[baseIdx]
                val r0 = pendingStereo[baseIdx + 1]
                if (pendingLength > 1) {
                    val l1 = pendingStereo[baseIdx + 2]
                    val r1 = pendingStereo[baseIdx + 3]
                    val f = frac.toFloat()
                    outL[i] = l0 + (l1 - l0) * f
                    outR[i] = r0 + (r1 - r0) * f
                } else {
                    outL[i] = l0
                    outR[i] = r0
                }
                frac += ratio
                val advance = frac.toInt()
                if (advance > 0) {
                    val step = min(advance, pendingLength)
                    pendingOffset += step
                    pendingLength -= step
                    frac -= advance
                    if (pendingLength == 0) pendingOffset = 0
                }
            } else {
                outL[i] = 0f
                outR[i] = 0f
            }
        }
    }

    private fun decodeNextChunk(): Boolean {
        val ext = extractor ?: return false
        val dec = codec ?: return false

        // Feed input if needed
        if (!inputEos) {
            val inIdx = dec.dequeueInputBuffer(4000)
            if (inIdx >= 0) {
                val inBuf = dec.getInputBuffer(inIdx)
                if (inBuf != null) {
                    val sampleSize = ext.readSampleData(inBuf, 0)
                    if (sampleSize < 0) {
                        dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEos = true
                    } else {
                        dec.queueInputBuffer(inIdx, 0, sampleSize, ext.sampleTime, 0)
                        ext.advance()
                    }
                }
            }
        }

        val outIdx = dec.dequeueOutputBuffer(bufferInfo, 4000)
        when {
            outIdx >= 0 -> {
                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    outputEos = true
                }
                val outBuf = dec.getOutputBuffer(outIdx)
                if (outBuf != null && bufferInfo.size > 0) {
                    currentSeconds = (bufferInfo.presentationTimeUs / 1_000_000.0).coerceAtLeast(0.0)
                    appendPcm16(outBuf, bufferInfo.offset, bufferInfo.size)
                }
                dec.releaseOutputBuffer(outIdx, false)
                return true
            }
            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                val fmt = dec.outputFormat
                if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    sourceSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
                if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    sourceChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                }
                return true
            }
            else -> return false
        }
    }

    private fun appendPcm16(buffer: ByteBuffer, offset: Int, size: Int) {
        val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        dup.position(offset)
        dup.limit(offset + size)
        val totalShorts = size / 2
        val frames = totalShorts / sourceChannels
        if (frames <= 0) return

        // Compact remaining unread samples to front
        val neededFloats = (pendingLength + frames) * 2
        if (pendingStereo.size < neededFloats) {
            val next = FloatArray(maxOf(neededFloats, pendingStereo.size * 2, 16384))
            if (pendingLength > 0) {
                System.arraycopy(pendingStereo, pendingOffset * 2, next, 0, pendingLength * 2)
            }
            pendingStereo = next
            pendingOffset = 0
        } else if (pendingOffset > 0 && pendingLength > 0) {
            System.arraycopy(pendingStereo, pendingOffset * 2, pendingStereo, 0, pendingLength * 2)
            pendingOffset = 0
        } else if (pendingLength == 0) {
            pendingOffset = 0
        }

        val inv = 1f / 32768f
        var writeIdx = pendingLength * 2
        for (i in 0 until frames) {
            val l = dup.short.toFloat() * inv
            val r = if (sourceChannels >= 2) {
                val rv = dup.short.toFloat() * inv
                for (c in 2 until sourceChannels) dup.short // discard extra channels
                rv
            } else {
                l
            }
            pendingStereo[writeIdx++] = l
            pendingStereo[writeIdx++] = r
        }
        pendingLength += frames
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    @Synchronized
    fun release() {
        opened = false
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor?.release() }
        codec = null
        extractor = null
        pendingOffset = 0
        pendingLength = 0
    }
}
