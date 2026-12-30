package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.engine.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject

object SourceTypes {
    const val LIVE = "LIVE"
    const val FILE = "FILE"
    const val RECORDING = "RECORDING"
}

@Entity(tableName = "transcriptions")
data class TranscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    val languageCode: String,
    val languageName: String,
    val sourceType: String,
    val engineName: String,
    val audioPath: String? = null,
    val durationMs: Long = 0L,
    val wordCount: Int = 0,
    val isFavorite: Boolean = false,
    val segmentsJson: String? = null, // Only populated when engine returns genuine timestamps
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun hasRealTimestamps(): Boolean = !segmentsJson.isNullOrBlank() && parsedSegments().isNotEmpty()

    fun parsedSegments(): List<TranscriptSegment> {
        val raw = segmentsJson ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val s = o.optLong("start_ms", -1L)
                    val e = o.optLong("end_ms", -1L)
                    val t = o.optString("text", "").trim()
                    if (s >= 0 && e >= s && t.isNotEmpty()) {
                        add(TranscriptSegment(s, e, t))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        fun encodeSegments(segments: List<TranscriptSegment>): String? {
            if (segments.isEmpty()) return null
            val arr = JSONArray()
            segments.forEach { seg ->
                arr.put(
                    JSONObject().apply {
                        put("start_ms", seg.startMs)
                        put("end_ms", seg.endMs)
                        put("text", seg.text)
                    }
                )
            }
            return arr.toString()
        }

        fun countWords(text: String): Int {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return 0
            return trimmed.split(Regex("\\s+")).size
        }
    }
}

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val filePath: String,
    val durationMs: Long,
    val sampleRate: Int = 16_000,
    val sizeBytes: Long,
    val isTranscribed: Boolean = false,
    val transcriptionId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)
