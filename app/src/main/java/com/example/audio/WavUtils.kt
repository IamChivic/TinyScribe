package com.example.audio

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.roundToInt

data class WavHeaderInfo(
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val audioFormat: Int, // 1 = PCM int, 3 = IEEE float
    val dataOffset: Long,
    val dataSize: Long,
) {
    val durationMs: Long
        get() {
            val bytesPerSecond = (sampleRate * channels * (bitsPerSample / 8)).toLong()
            if (bytesPerSecond <= 0L) return 0L
            return (dataSize * 1000L) / bytesPerSecond
        }
}

object WavUtils {
    const val HEADER_SIZE = 44

    fun writeWavHeader(
        out: RandomAccessFile,
        totalAudioBytes: Long,
        sampleRate: Int = 16_000,
        channels: Int = 1,
        bitsPerSample: Int = 16,
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val totalDataLen = totalAudioBytes + 36L

        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        header.put('R'.code.toByte())
        header.put('I'.code.toByte())
        header.put('F'.code.toByte())
        header.put('F'.code.toByte())
        header.putInt(totalDataLen.toInt())
        header.put('W'.code.toByte())
        header.put('A'.code.toByte())
        header.put('V'.code.toByte())
        header.put('E'.code.toByte())
        header.put('f'.code.toByte())
        header.put('m'.code.toByte())
        header.put('t'.code.toByte())
        header.put(' '.code.toByte())
        header.putInt(16) // PCM chunk size
        header.putShort(1) // PCM format
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign)
        header.putShort(bitsPerSample.toShort())
        header.put('d'.code.toByte())
        header.put('a'.code.toByte())
        header.put('t'.code.toByte())
        header.put('a'.code.toByte())
        header.putInt(totalAudioBytes.toInt())

        out.seek(0)
        out.write(header.array())
    }

    /** Parses RIFF/WAVE chunks cleanly even when non-standard metadata chunks precede 'data'. */
    fun parseWavHeader(input: InputStream, totalFileLength: Long = -1L): WavHeaderInfo? {
        val riff = ByteArray(12)
        if (input.read(riff) < 12) return null
        if (String(riff, 0, 4) != "RIFF" || String(riff, 8, 4) != "WAVE") return null

        var offset = 12L
        var sampleRate = 0
        var channels = 0
        var bitsPerSample = 0
        var audioFormat = 0
        var dataOffset = -1L
        var dataSize = 0L

        val chunkHeader = ByteArray(8)
        while (true) {
            val r = input.read(chunkHeader)
            if (r < 8) break
            val id = String(chunkHeader, 0, 4)
            val size = ByteBuffer.wrap(chunkHeader, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            offset += 8L

            when (id) {
                "fmt " -> {
                    val fmtBytes = ByteArray(size.toInt().coerceAtMost(64))
                    var readTotal = 0
                    while (readTotal < fmtBytes.size) {
                        val n = input.read(fmtBytes, readTotal, fmtBytes.size - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    if (readTotal >= 16) {
                        val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.short.toInt() and 0xFFFF
                        channels = bb.short.toInt() and 0xFFFF
                        sampleRate = bb.int
                        bb.int // byteRate
                        bb.short // blockAlign
                        bitsPerSample = bb.short.toInt() and 0xFFFF
                    }
                    val remaining = size - readTotal
                    if (remaining > 0) skipFully(input, remaining)
                    offset += size
                }
                "data" -> {
                    dataOffset = offset
                    dataSize = if (totalFileLength > offset && (size == 0L || size > totalFileLength - offset)) {
                        totalFileLength - offset
                    } else size
                    break
                }
                else -> {
                    skipFully(input, size)
                    offset += size
                }
            }
            if (size % 2L == 1L) {
                skipFully(input, 1L)
                offset += 1L
            }
        }

        if (dataOffset < 0 || sampleRate <= 0 || channels <= 0 || bitsPerSample <= 0) return null
        return WavHeaderInfo(
            sampleRate = sampleRate,
            channels = channels,
            bitsPerSample = bitsPerSample,
            audioFormat = audioFormat,
            dataOffset = dataOffset,
            dataSize = dataSize,
        )
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        var left = bytes
        while (left > 0L) {
            val skipped = input.skip(left)
            if (skipped > 0L) {
                left -= skipped
            } else {
                if (input.read() < 0) break
                left -= 1L
            }
        }
    }

    fun calculateRmsLevel(pcm16Buffer: ByteArray, bytesRead: Int): Float {
        if (bytesRead < 2) return 0f
        val sampleCount = bytesRead / 2
        var sumSq = 0.0
        var i = 0
        while (i + 1 < bytesRead) {
            val lo = pcm16Buffer[i].toInt() and 0xFF
            val hi = pcm16Buffer[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort()
            val normalized = sample / 32768.0
            sumSq += normalized * normalized
            i += 2
        }
        val rms = kotlin.math.sqrt(sumSq / sampleCount).toFloat()
        return (rms * 3.8f).coerceIn(0f, 1f)
    }

    fun pcm16ToFloat32Normalized(pcm16: ByteArray, length: Int = pcm16.size): FloatArray {
        val sampleCount = length / 2
        val floats = FloatArray(sampleCount)
        var i = 0
        var s = 0
        while (i + 1 < length && s < sampleCount) {
            val lo = pcm16[i].toInt() and 0xFF
            val hi = pcm16[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort()
            floats[s] = (sample / 32768f).coerceIn(-1f, 1f)
            i += 2
            s++
        }
        return floats
    }

    /**
     * Downsamples or upsamples mono PCM16 to targetRate using a lightweight anti-aliasing
     * boxcar low-pass filter when downsampling (reduces aliasing noise on speech sibilants).
     */
    fun resampleWithAntiAliasing(input: ShortArray, inputRate: Int, targetRate: Int): ShortArray {
        if (input.isEmpty() || inputRate <= 0 || inputRate == targetRate) return input
        val ratio = inputRate.toDouble() / targetRate.toDouble()
        val outLen = (input.size / ratio).roundToInt().coerceAtLeast(1)
        val out = ShortArray(outLen)

        if (inputRate > targetRate) {
            // Simple windowed average over each source span [start, end)
            for (i in 0 until outLen) {
                val startD = i * ratio
                val endD = (i + 1) * ratio
                val start = startD.toInt().coerceIn(0, input.lastIndex)
                val end = endD.toInt().coerceIn(start + 1, input.size)
                var sum = 0L
                var count = 0
                for (j in start until end) {
                    sum += input[j].toLong()
                    count++
                }
                val avg = if (count > 0) (sum / count).toInt() else input[start].toInt()
                out[i] = avg.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        } else {
            // Linear interpolation for upsampling
            for (i in 0 until outLen) {
                val pos = i * ratio
                val idx0 = pos.toInt().coerceIn(0, input.lastIndex)
                val idx1 = (idx0 + 1).coerceIn(0, input.lastIndex)
                val frac = pos - idx0
                val interpolated = input[idx0] * (1.0 - frac) + input[idx1] * frac
                out[i] = interpolated.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
        return out
    }

    fun isWavFile(file: File): Boolean {
        if (!file.exists() || file.length() < HEADER_SIZE) return false
        return runCatching {
            file.inputStream().use { ins ->
                val tag = ByteArray(12)
                if (ins.read(tag) < 12) return false
                String(tag, 0, 4) == "RIFF" && String(tag, 8, 4) == "WAVE"
            }
        }.getOrDefault(false)
    }

    fun durationMsFromPcmBytes(bytes: Long, sampleRate: Int = 16_000, channels: Int = 1, bitsPerSample: Int = 16): Long {
        val bytesPerSecond = (sampleRate * channels * bitsPerSample / 8).toLong()
        if (bytesPerSecond <= 0L) return 0L
        return (bytes * 1000L) / bytesPerSecond
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { ins ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
