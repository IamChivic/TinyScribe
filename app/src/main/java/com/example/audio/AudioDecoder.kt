package com.example.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.engine.TinyAsrNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

data class AudioFileMetadata(
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
)

data class DecodedAudioResult(
    val metadata: AudioFileMetadata,
    val pcm16Mono16kFile: File,
    val waveformPeaks: List<Float>,
    val totalSamples16k: Long,
)

sealed class AudioDecodeException(message: String) : Exception(message) {
    class UnsupportedFormat(msg: String) : AudioDecodeException(msg)
    class CorruptedFile(msg: String) : AudioDecodeException(msg)
    class FileTooLarge(msg: String) : AudioDecodeException(msg)
}

/**
 * Decodes WAV/MP3/M4A/AAC/FLAC/OGG into mono 16 kHz PCM16 written directly to a cache file.
 *
 * Improvements:
 * - Fast direct WAV reader bypassing MediaCodec for PCM16/PCM32-float WAV files.
 * - Handles both ENCODING_PCM_16BIT and ENCODING_PCM_FLOAT MediaCodec outputs.
 * - Uses anti-aliasing low-pass resampling when downsampling to 16 kHz.
 */
object AudioDecoder {

    private const val MAX_FILE_SIZE_BYTES = 512L * 1024 * 1024

    val supportedMimeTypes = arrayOf(
        "audio/wav",
        "audio/x-wav",
        "audio/mpeg",
        "audio/mp3",
        "audio/mp4",
        "audio/x-m4a",
        "audio/aac",
        "audio/flac",
        "audio/ogg",
        "audio/*",
    )

    suspend fun inspectUri(context: Context, uri: Uri): AudioFileMetadata = withContext(Dispatchers.IO) {
        var displayName = "audio_file"
        var sizeBytes = 0L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                }
            }
        val mime = context.contentResolver.getType(uri) ?: guessMimeFromName(displayName)

        // Try fast WAV header inspection first
        if (mime.contains("wav") || displayName.lowercase().endsWith(".wav")) {
            val wavInfo = runCatching {
                context.contentResolver.openInputStream(uri)?.use { WavUtils.parseWavHeader(it, sizeBytes) }
            }.getOrNull()
            if (wavInfo != null) {
                return@withContext AudioFileMetadata(
                    displayName = displayName,
                    mimeType = "audio/wav",
                    sizeBytes = sizeBytes,
                    durationMs = wavInfo.durationMs,
                    sampleRate = wavInfo.sampleRate,
                    channels = wavInfo.channels,
                )
            }
        }

        val extractor = MediaExtractor()
        var durationMs = 0L
        var sampleRate = 0
        var channels = 0
        try {
            extractor.setDataSource(context, uri, null)
            val audioTrack = findAudioTrack(extractor)
                ?: throw AudioDecodeException.UnsupportedFormat("No audio track found in $displayName.")
            val format = extractor.getTrackFormat(audioTrack)
            durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION) / 1000L
            } else 0L
            sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 16_000
            channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1
        } catch (e: AudioDecodeException) {
            throw e
        } catch (e: Exception) {
            throw AudioDecodeException.CorruptedFile("Could not read audio metadata: ${e.message ?: "unknown error"}")
        } finally {
            extractor.release()
        }

        AudioFileMetadata(
            displayName = displayName,
            mimeType = mime,
            sizeBytes = sizeBytes,
            durationMs = durationMs,
            sampleRate = sampleRate,
            channels = channels,
        )
    }

    suspend fun inspectFile(file: File): AudioFileMetadata = withContext(Dispatchers.IO) {
        if (!file.exists() || file.length() == 0L) {
            throw AudioDecodeException.CorruptedFile("Recording file is missing or empty.")
        }
        if (WavUtils.isWavFile(file)) {
            val wav = runCatching { file.inputStream().use { WavUtils.parseWavHeader(it, file.length()) } }.getOrNull()
            if (wav != null) {
                return@withContext AudioFileMetadata(
                    displayName = file.name,
                    mimeType = "audio/wav",
                    sizeBytes = file.length(),
                    durationMs = wav.durationMs,
                    sampleRate = wav.sampleRate,
                    channels = wav.channels,
                )
            }
        }
        val extractor = MediaExtractor()
        var durationMs = 0L
        var sampleRate = 16_000
        var channels = 1
        try {
            extractor.setDataSource(file.absolutePath)
            val track = findAudioTrack(extractor)
            if (track != null) {
                val format = extractor.getTrackFormat(track)
                durationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    format.getLong(MediaFormat.KEY_DURATION) / 1000L
                } else 0L
                sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else 16_000
                channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else 1
            }
        } catch (_: Exception) {
            if (WavUtils.isWavFile(file)) {
                durationMs = WavUtils.durationMsFromPcmBytes(max(0L, file.length() - WavUtils.HEADER_SIZE))
            }
        } finally {
            extractor.release()
        }
        AudioFileMetadata(
            displayName = file.name,
            mimeType = guessMimeFromName(file.name),
            sizeBytes = file.length(),
            durationMs = durationMs,
            sampleRate = sampleRate,
            channels = channels,
        )
    }

    suspend fun decodeToMono16kPcm(
        context: Context,
        uri: Uri,
        onProgress: (Float) -> Unit,
    ): DecodedAudioResult = withContext(Dispatchers.IO) {
        val meta = inspectUri(context, uri)
        if (meta.sizeBytes > MAX_FILE_SIZE_BYTES) {
            throw AudioDecodeException.FileTooLarge("File exceeds the 512 MB safety limit for mobile decoding.")
        }

        val outFile = File(context.cacheDir, "decoded_${System.currentTimeMillis()}.pcm")

        // Fast direct WAV decoding path (bypasses MediaCodec quirks)
        if (meta.mimeType == "audio/wav" || meta.displayName.lowercase().endsWith(".wav")) {
            val fastResult = runCatching { tryDecodeWavDirect(context, uri, meta, outFile, onProgress) }.getOrNull()
            if (fastResult != null) return@withContext fastResult
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val waveformBuckets = FloatArray(64)
        var bucketIdx = 0
        var samplesWritten = 0L

        try {
            extractor.setDataSource(context, uri, null)
            val trackIndex = findAudioTrack(extractor)
                ?: throw AudioDecodeException.UnsupportedFormat("This file does not contain a supported audio stream.")
            extractor.selectTrack(trackIndex)
            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw AudioDecodeException.UnsupportedFormat("Unknown audio codec.")

            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
            } else 1L

            var inputSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 16_000
            var inputChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 1
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            codec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (_: Exception) {
                throw AudioDecodeException.UnsupportedFormat("Codec not supported on this device: $mime")
            }
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val targetRate = TinyAsrNative.REQUIRED_SAMPLE_RATE
            val chunkOut = ByteArrayOutputStream(8192)
            var peakInBucket = 0f
            var samplesInBucket = 0
            val estimatedTotalSamples = ((durationUs / 1_000_000.0) * targetRate).toLong().coerceAtLeast(64L)
            val bucketSize = (estimatedTotalSamples / 64L).toInt().coerceAtLeast(1)

            outFile.outputStream().buffered().use { fileOut ->
                while (!outputDone) {
                    coroutineContext.ensureActive()

                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    val pts = extractor.sampleTime.coerceAtLeast(0L)
                                    codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                    extractor.advance()
                                    if (durationUs > 1L) {
                                        onProgress((pts.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.96f))
                                    }
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                inputSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                inputChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                                outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            ) {
                                pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                val rawShorts = decodeBufferToShorts(outBuf.slice(), pcmEncoding)

                                val mono = downmixToMono(rawShorts, inputChannels)
                                val resampled = WavUtils.resampleWithAntiAliasing(mono, inputSampleRate, targetRate)

                                chunkOut.reset()
                                for (s in resampled) {
                                    val v = s.toInt()
                                    chunkOut.write(v and 0xFF)
                                    chunkOut.write((v ushr 8) and 0xFF)

                                    val amp = abs(v) / 32768f
                                    if (amp > peakInBucket) peakInBucket = amp
                                    samplesInBucket++
                                    if (samplesInBucket >= bucketSize && bucketIdx < waveformBuckets.size) {
                                        waveformBuckets[bucketIdx++] = peakInBucket.coerceIn(0.05f, 1f)
                                        peakInBucket = 0f
                                        samplesInBucket = 0
                                    }
                                }
                                fileOut.write(chunkOut.toByteArray())
                                samplesWritten += resampled.size
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }

            if (bucketIdx < waveformBuckets.size && samplesInBucket > 0) {
                waveformBuckets[bucketIdx] = peakInBucket.coerceIn(0.05f, 1f)
            }
            onProgress(1f)

            val computedDuration = if (meta.durationMs > 0L) meta.durationMs else {
                (samplesWritten * 1000L) / targetRate
            }

            DecodedAudioResult(
                metadata = meta.copy(durationMs = computedDuration),
                pcm16Mono16kFile = outFile,
                waveformPeaks = normalizeWaveform(waveformBuckets.toList()),
                totalSamples16k = samplesWritten,
            )
        } catch (e: CancellationException) {
            outFile.delete()
            throw e
        } catch (e: AudioDecodeException) {
            outFile.delete()
            throw e
        } catch (_: OutOfMemoryError) {
            outFile.delete()
            throw AudioDecodeException.FileTooLarge("Not enough memory to decode this audio file.")
        } catch (e: Exception) {
            outFile.delete()
            throw AudioDecodeException.CorruptedFile("Audio decoding failed: ${e.message ?: "corrupted or unsupported stream"}")
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private suspend fun tryDecodeWavDirect(
        context: Context,
        uri: Uri,
        meta: AudioFileMetadata,
        outFile: File,
        onProgress: (Float) -> Unit,
    ): DecodedAudioResult? {
        val header = context.contentResolver.openInputStream(uri)?.use {
            WavUtils.parseWavHeader(it, meta.sizeBytes)
        } ?: return null
        if (header.audioFormat != 1 && header.audioFormat != 3) return null
        if (header.audioFormat == 1 && header.bitsPerSample != 16) return null
        if (header.audioFormat == 3 && header.bitsPerSample != 32) return null

        val targetRate = TinyAsrNative.REQUIRED_SAMPLE_RATE
        val waveformBuckets = FloatArray(64)
        var bucketIdx = 0
        var peakInBucket = 0f
        var samplesInBucket = 0
        var samplesWritten = 0L
        val estimatedTotal = ((header.durationMs / 1000.0) * targetRate).toLong().coerceAtLeast(64L)
        val bucketSize = (estimatedTotal / 64L).toInt().coerceAtLeast(1)

        context.contentResolver.openInputStream(uri)?.buffered()?.use { ins ->
            var skipLeft = header.dataOffset
            while (skipLeft > 0) {
                val s = ins.skip(skipLeft)
                if (s > 0) skipLeft -= s else break
            }

            val bytesPerRead = if (header.audioFormat == 3) 16384 else 8192
            val readBuf = ByteArray(bytesPerRead)
            val chunkOut = ByteArrayOutputStream(8192)
            var bytesReadTotal = 0L

            outFile.outputStream().buffered().use { fileOut ->
                while (true) {
                    coroutineContext.ensureActive()
                    val n = ins.read(readBuf)
                    if (n <= 0) break
                    bytesReadTotal += n
                    val rawShorts = if (header.audioFormat == 3) {
                        val bb = ByteBuffer.wrap(readBuf, 0, n - (n % 4)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                        val floats = FloatArray(bb.remaining())
                        bb.get(floats)
                        ShortArray(floats.size) { i ->
                            (floats[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
                        }
                    } else {
                        val bb = ByteBuffer.wrap(readBuf, 0, n - (n % 2)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        ShortArray(bb.remaining()).also { bb.get(it) }
                    }

                    val mono = downmixToMono(rawShorts, header.channels)
                    val resampled = WavUtils.resampleWithAntiAliasing(mono, header.sampleRate, targetRate)

                    chunkOut.reset()
                    for (s in resampled) {
                        val v = s.toInt()
                        chunkOut.write(v and 0xFF)
                        chunkOut.write((v ushr 8) and 0xFF)
                        val amp = abs(v) / 32768f
                        if (amp > peakInBucket) peakInBucket = amp
                        samplesInBucket++
                        if (samplesInBucket >= bucketSize && bucketIdx < waveformBuckets.size) {
                            waveformBuckets[bucketIdx++] = peakInBucket.coerceIn(0.05f, 1f)
                            peakInBucket = 0f
                            samplesInBucket = 0
                        }
                    }
                    fileOut.write(chunkOut.toByteArray())
                    samplesWritten += resampled.size
                    if (header.dataSize > 0L) {
                        onProgress((bytesReadTotal.toFloat() / header.dataSize.toFloat()).coerceIn(0f, 0.98f))
                    }
                }
            }
        }
        onProgress(1f)
        val durationMs = if (header.durationMs > 0L) header.durationMs else (samplesWritten * 1000L) / targetRate
        return DecodedAudioResult(
            metadata = meta.copy(durationMs = durationMs, sampleRate = header.sampleRate, channels = header.channels),
            pcm16Mono16kFile = outFile,
            waveformPeaks = normalizeWaveform(waveformBuckets.toList()),
            totalSamples16k = samplesWritten,
        )
    }

    private fun decodeBufferToShorts(slice: ByteBuffer, pcmEncoding: Int): ShortArray {
        slice.order(ByteOrder.LITTLE_ENDIAN)
        return if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
            val fb = slice.asFloatBuffer()
            val floats = FloatArray(fb.remaining())
            fb.get(floats)
            ShortArray(floats.size) { i ->
                (floats[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
            }
        } else {
            val sb = slice.asShortBuffer()
            ShortArray(sb.remaining()).also { sb.get(it) }
        }
    }

    private fun downmixToMono(rawShorts: ShortArray, channels: Int): ShortArray {
        val ch = channels.coerceAtLeast(1)
        if (ch == 1) return rawShorts
        val monoCount = rawShorts.size / ch
        val mono = ShortArray(monoCount)
        for (i in 0 until monoCount) {
            var sum = 0
            val base = i * ch
            for (c in 0 until ch) {
                sum += rawShorts[base + c].toInt()
            }
            mono[i] = (sum / ch).toShort()
        }
        return mono
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun normalizeWaveform(raw: List<Float>): List<Float> {
        val peak = raw.maxOrNull() ?: 1f
        if (peak <= 0.01f) return raw.map { 0.12f }
        return raw.map { (it / peak).coerceIn(0.08f, 1f) }
    }

    private fun guessMimeFromName(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".wav") -> "audio/wav"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".m4a") -> "audio/mp4"
            lower.endsWith(".aac") -> "audio/aac"
            lower.endsWith(".flac") -> "audio/flac"
            lower.endsWith(".ogg") || lower.endsWith(".opus") -> "audio/ogg"
            else -> "audio/*"
        }
    }
}
