package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.SourceTypes
import com.example.data.TranscriptionEntity
import com.example.engine.TranscriptSegment
import com.example.export.TranscriptExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun markdownJsonAndLibraryZipRoundTrip_preservesNotesAndTimestamps() {
    val segs = listOf(TranscriptSegment(500L, 2500L, "Offline speech test."))
    val item = TranscriptionEntity(
      id = 42L,
      title = "Standup Summary",
      body = "Offline speech test.",
      languageCode = "en",
      languageName = "English",
      sourceType = SourceTypes.RECORDING,
      engineName = "TinyASR Native (INT4)",
      durationMs = 2500L,
      wordCount = 3,
      isFavorite = true,
      segmentsJson = TranscriptionEntity.encodeSegments(segs),
    )

    val md = TranscriptExporter.formatMarkdown(item)
    assertTrue(md.contains("# Standup Summary"))
    assertTrue(md.contains("00:00:00.500"))

    val json = TranscriptExporter.formatJson(item)
    assertTrue(json.contains("\"Standup Summary\""))
    assertTrue(json.contains("\"start_ms\": 500"))

    val zipBytes = ByteArrayOutputStream()
    TranscriptExporter.writeLibraryZip(zipBytes, listOf(item))

    val restored = TranscriptExporter.readLibraryZip(ByteArrayInputStream(zipBytes.toByteArray()))
    assertEquals(1, restored.size)
    assertEquals("Standup Summary", restored[0].title)
    assertEquals("Offline speech test.", restored[0].body)
    assertTrue(restored[0].isFavorite)
    assertEquals(1, restored[0].parsedSegments().size)
    assertEquals(500L, restored[0].parsedSegments()[0].startMs)
  }
}
