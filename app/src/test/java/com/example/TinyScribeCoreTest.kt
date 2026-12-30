package com.example

import com.example.audio.WavUtils
import com.example.data.SourceTypes
import com.example.data.TranscriptionEntity
import com.example.engine.ModelDownloadManager
import com.example.engine.TinyAsrCatalog
import com.example.engine.TranscriptSegment
import com.example.export.TranscriptExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

class TinyScribeCoreTest {

    @Test
    fun pcm16ToFloat32_normalizesRangeCorrectly() {
        // 0, 16384 (~0.5), -32768 (-1.0) in little-endian PCM16
        val pcm = byteArrayOf(
            0x00, 0x00,
            0x00, 0x40,
            0x00, 0x80.toByte(),
        )
        val out = WavUtils.pcm16ToFloat32Normalized(pcm)
        assertEquals(3, out.size)
        assertEquals(0f, out[0], 0.001f)
        assertEquals(0.5f, out[1], 0.001f)
        assertEquals(-1f, out[2], 0.001f)
    }

    @Test
    fun durationFromPcmBytes_matches16kMono16Bit() {
        // 16000 samples/sec * 2 bytes = 32000 bytes per second
        assertEquals(1000L, WavUtils.durationMsFromPcmBytes(32_000L))
        assertEquals(5000L, WavUtils.durationMsFromPcmBytes(160_000L))
    }

    @Test
    fun wordCount_handlesWhitespaceAndEmpty() {
        assertEquals(0, TranscriptionEntity.countWords(""))
        assertEquals(0, TranscriptionEntity.countWords("   \n\t  "))
        assertEquals(4, TranscriptionEntity.countWords("Hello offline   TinyASR\nworld"))
    }

    @Test
    fun srtAndVttFormatting_preservesGenuineTimestamps() {
        val segs = listOf(
            TranscriptSegment(0L, 1500L, "Hello world."),
            TranscriptSegment(2120L, 4800L, "TinyASR runs locally."),
        )
        val srt = TranscriptExporter.formatSrt(segs)
        assertTrue(srt.contains("00:00:00,000 --> 00:00:01,500"))
        assertTrue(srt.contains("00:00:02,120 --> 00:00:04,800"))

        val vtt = TranscriptExporter.formatVtt(segs)
        assertTrue(vtt.startsWith("WEBVTT"))
        assertTrue(vtt.contains("00:00:00.000 --> 00:00:01.500"))
    }

    @Test
    fun docxExport_createsValidOpenXmlEntries() {
        val entity = TranscriptionEntity(
            id = 1L,
            title = "Meeting & Notes",
            body = "First line.\nSecond <line>.",
            languageCode = "en",
            languageName = "English",
            sourceType = SourceTypes.LIVE,
            engineName = "On-Device Speech Engine",
            wordCount = 4,
        )
        val out = ByteArrayOutputStream()
        TranscriptExporter.writeDocx(out, entity)

        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                zip.closeEntry()
            }
        }
        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("_rels/.rels"))
        assertTrue(entries.containsKey("word/document.xml"))
        assertTrue(entries["word/document.xml"]!!.contains("Meeting &amp; Notes"))
        assertTrue(entries["word/document.xml"]!!.contains("Second &lt;line&gt;."))
    }

    @Test
    fun tinyAsrCatalog_containsVerifiedModelsAndEnglishPack() {
        val enPack = TinyAsrCatalog.findPackForLanguage("en")
        assertEquals("en-ru-uk", enPack?.id)
        assertEquals("en-ru-uk.tzf.gz", enPack?.fileName)
        assertTrue(enPack!!.downloadUrl.startsWith("https://huggingface.co/TelegramMessenger/TinyASR/"))
        assertFalse(TinyAsrCatalog.supportedLanguages.isEmpty())
    }

    @Test
    fun parseWavHeader_skipsMetadataChunkAndReadsDataOffset() {
        val pcmBytes = ByteArray(3200) // 0.1 s at 16 kHz mono PCM16
        val metaPayload = "INFO".toByteArray(Charsets.US_ASCII)
        val totalAfterRiff = 4 + (8 + 16) + (8 + metaPayload.size) + (8 + pcmBytes.size)
        val buf = ByteBuffer.allocate(8 + totalAfterRiff).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(totalAfterRiff)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // Mono
        buf.putInt(16_000)
        buf.putInt(32_000)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("LIST".toByteArray(Charsets.US_ASCII))
        buf.putInt(metaPayload.size)
        buf.put(metaPayload)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(pcmBytes.size)
        buf.put(pcmBytes)

        val info = WavUtils.parseWavHeader(ByteArrayInputStream(buf.array()), buf.capacity().toLong())
        assertNotNull(info)
        assertEquals(16_000, info!!.sampleRate)
        assertEquals(1, info.channels)
        assertEquals(16, info.bitsPerSample)
        assertEquals(1, info.audioFormat)
        assertEquals(3200L, info.dataSize)
        assertEquals(100L, info.durationMs)
    }

    @Test
    fun resampleWithAntiAliasing_downsamples48kTo16kWithinBounds() {
        val input = ShortArray(4800) { idx ->
            if (idx % 2 == 0) 20_000 else (-20_000)
        }
        val out = WavUtils.resampleWithAntiAliasing(input, 48_000, 16_000)
        assertEquals(1600, out.size)
        assertTrue(out.all { it in Short.MIN_VALUE..Short.MAX_VALUE })
    }

    @Test
    fun extractGzip_unpacksPayloadAccurately() {
        val tmpDir = kotlin.io.path.createTempDirectory("tinyscribe_gz_test").toFile()
        try {
            val gzFile = File(tmpDir, "pack.tzf.gz")
            val destFile = File(tmpDir, "pack.tzf")
            val expected = "TinyASR quantized INT4 header payload".repeat(20)
            GZIPOutputStream(gzFile.outputStream()).use { it.write(expected.toByteArray(Charsets.UTF_8)) }

            ModelDownloadManager.extractGzip(gzFile, destFile)
            assertEquals(expected, destFile.readText(Charsets.UTF_8))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
