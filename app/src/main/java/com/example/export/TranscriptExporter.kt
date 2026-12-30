package com.example.export

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.data.SourceTypes
import com.example.data.TranscriptionEntity
import com.example.engine.TranscriptSegment
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

enum class ExportFormat(
    val extension: String,
    val label: String,
    val mimeType: String,
    val requiresTimestamps: Boolean = false,
) {
    TXT("txt", "Plain Text (.txt)", "text/plain"),
    MD("md", "Markdown (.md)", "text/markdown"),
    JSON("json", "JSON Data (.json)", "application/json"),
    PDF("pdf", "PDF Document (.pdf)", "application/pdf"),
    DOCX("docx", "Word Document (.docx)", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    SRT("srt", "Subtitles (.srt)", "application/x-subrip", requiresTimestamps = true),
    VTT("vtt", "WebVTT (.vtt)", "text/vtt", requiresTimestamps = true),
}

object TranscriptExporter {

    fun suggestedFileName(entity: TranscriptionEntity, format: ExportFormat): String {
        val safeTitle = entity.title
            .replace(Regex("[^a-zA-Z0-9._-]+"), "_")
            .trim('_')
            .take(48)
            .ifBlank { "transcript" }
        return "$safeTitle.${format.extension}"
    }

    fun writeToUri(
        context: Context,
        uri: Uri,
        entity: TranscriptionEntity,
        format: ExportFormat,
    ): Result<Unit> = runCatching {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            when (format) {
                ExportFormat.TXT -> out.write(formatTxt(entity).toByteArray(Charsets.UTF_8))
                ExportFormat.MD -> out.write(formatMarkdown(entity).toByteArray(Charsets.UTF_8))
                ExportFormat.JSON -> out.write(formatJson(entity).toByteArray(Charsets.UTF_8))
                ExportFormat.PDF -> writePdf(out, entity)
                ExportFormat.DOCX -> writeDocx(out, entity)
                ExportFormat.SRT -> {
                    val segs = entity.parsedSegments()
                    require(segs.isNotEmpty()) { "This transcription has no genuine timestamps from the engine." }
                    out.write(formatSrt(segs).toByteArray(Charsets.UTF_8))
                }
                ExportFormat.VTT -> {
                    val segs = entity.parsedSegments()
                    require(segs.isNotEmpty()) { "This transcription has no genuine timestamps from the engine." }
                    out.write(formatVtt(segs).toByteArray(Charsets.UTF_8))
                }
            }
            out.flush()
        } ?: error("Unable to open output destination.")
    }

    fun formatTxt(entity: TranscriptionEntity): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(entity.createdAt))
        return buildString {
            appendLine(entity.title)
            appendLine("Date: $dateStr | Language: ${entity.languageName} | Source: ${entity.sourceType} | Engine: ${entity.engineName}")
            appendLine("—".repeat(48))
            appendLine()
            append(entity.body.trim())
            appendLine()
        }
    }

    fun formatMarkdown(entity: TranscriptionEntity): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(entity.createdAt))
        return buildString {
            appendLine("# ${entity.title}")
            appendLine()
            appendLine("- **Date:** $dateStr")
            appendLine("- **Language:** ${entity.languageName} (`${entity.languageCode}`)")
            appendLine("- **Source:** ${entity.sourceType}")
            appendLine("- **Engine:** ${entity.engineName}")
            appendLine("- **Words:** ${entity.wordCount}")
            appendLine()
            appendLine("---")
            appendLine()
            appendLine(entity.body.trim())
            val segs = entity.parsedSegments()
            if (segs.isNotEmpty()) {
                appendLine()
                appendLine("## Timestamped Segments")
                appendLine()
                segs.forEach { seg ->
                    appendLine("- **`${formatTimestamp(seg.startMs, '.')}` → `${formatTimestamp(seg.endMs, '.')}`** ${seg.text}")
                }
            }
        }
    }

    fun formatJson(entity: TranscriptionEntity): String {
        val obj = JSONObject().apply {
            put("title", entity.title)
            put("body", entity.body)
            put("language_code", entity.languageCode)
            put("language_name", entity.languageName)
            put("source_type", entity.sourceType)
            put("engine_name", entity.engineName)
            put("duration_ms", entity.durationMs)
            put("word_count", entity.wordCount)
            put("is_favorite", entity.isFavorite)
            put("created_at", entity.createdAt)
            put("updated_at", entity.updatedAt)
            val segArr = JSONArray()
            entity.parsedSegments().forEach { seg ->
                segArr.put(JSONObject().apply {
                    put("start_ms", seg.startMs)
                    put("end_ms", seg.endMs)
                    put("text", seg.text)
                })
            }
            if (segArr.length() > 0) put("segments", segArr)
        }
        return obj.toString(2)
    }

    fun formatSrt(segments: List<TranscriptSegment>): String {
        return buildString {
            segments.forEachIndexed { idx, seg ->
                appendLine(idx + 1)
                appendLine("${formatTimestamp(seg.startMs, ',')} --> ${formatTimestamp(seg.endMs, ',')}")
                appendLine(seg.text)
                appendLine()
            }
        }
    }

    fun formatVtt(segments: List<TranscriptSegment>): String {
        return buildString {
            appendLine("WEBVTT")
            appendLine()
            segments.forEach { seg ->
                appendLine("${formatTimestamp(seg.startMs, '.')} --> ${formatTimestamp(seg.endMs, '.')}")
                appendLine(seg.text)
                appendLine()
            }
        }
    }

    fun formatTimestamp(ms: Long, decimalSep: Char): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val mins = (safe % 3_600_000L) / 60_000L
        val secs = (safe % 60_000L) / 1_000L
        val millis = safe % 1_000L
        return "%02d:%02d:%02d%c%03d".format(hours, mins, secs, decimalSep, millis)
    }

    /** Exports the entire local transcription library as a portable ZIP archive (manifest JSON + readable Markdown files). */
    fun writeLibraryZip(out: OutputStream, items: List<TranscriptionEntity>) {
        val manifestArray = JSONArray()
        items.forEach { item -> manifestArray.put(JSONObject(formatJson(item))) }
        val manifest = JSONObject().apply {
            put("app", "TinyScribe")
            put("schema_version", 1)
            put("exported_at", System.currentTimeMillis())
            put("transcriptions", manifestArray)
        }.toString(2)

        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("tinyscribe_backup.json"))
            zip.write(manifest.toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            items.forEachIndexed { idx, item ->
                val safe = item.title.replace(Regex("[^a-zA-Z0-9._-]+"), "_").trim('_').take(40).ifBlank { "note" }
                zip.putNextEntry(ZipEntry("notes/${idx + 1}_$safe.md"))
                zip.write(formatMarkdown(item).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    /** Restores transcriptions from a TinyScribe ZIP backup archive. */
    fun readLibraryZip(input: InputStream): List<TranscriptionEntity> {
        var jsonPayload: String? = null
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "tinyscribe_backup.json") {
                    jsonPayload = zip.readBytes().toString(Charsets.UTF_8)
                    zip.closeEntry()
                    break
                }
                zip.closeEntry()
            }
        }
        val raw = jsonPayload ?: throw IllegalArgumentException("Not a valid TinyScribe backup archive (missing tinyscribe_backup.json).")
        val root = JSONObject(raw)
        val arr = root.optJSONArray("transcriptions") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val segArr = o.optJSONArray("segments")
                val body = o.optString("body", "")
                add(
                    TranscriptionEntity(
                        id = 0, // Auto-generate new local IDs to avoid overwriting existing notes
                        title = o.optString("title", "Imported Note"),
                        body = body,
                        languageCode = o.optString("language_code", "en"),
                        languageName = o.optString("language_name", "English"),
                        sourceType = o.optString("source_type", SourceTypes.FILE),
                        engineName = o.optString("engine_name", "Imported Backup"),
                        durationMs = o.optLong("duration_ms", 0L),
                        wordCount = TranscriptionEntity.countWords(body),
                        isFavorite = o.optBoolean("is_favorite", false),
                        segmentsJson = segArr?.takeIf { it.length() > 0 }?.toString(),
                        createdAt = o.optLong("created_at", System.currentTimeMillis()),
                        updatedAt = o.optLong("updated_at", System.currentTimeMillis()),
                    )
                )
            }
        }
    }

    private fun writePdf(out: OutputStream, entity: TranscriptionEntity) {
        val pageWidth = 595
        val pageHeight = 842
        val margin = 48
        val contentWidth = pageWidth - margin * 2

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F4C5C")
            textSize = 20f
            isFakeBoldText = true
        }
        val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#566064")
            textSize = 10f
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#161C1E")
            textSize = 12f
        }

        val dateStr = SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault()).format(Date(entity.createdAt))
        val metaText = "$dateStr  •  ${entity.languageName}  •  ${entity.wordCount} words  •  ${entity.engineName}"
        val bodyText = entity.body.ifBlank { "(Empty transcription)" }
        val bodyLayout = StaticLayout.Builder.obtain(bodyText, 0, bodyText.length, bodyPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(4f, 1.25f)
            .build()

        val pdf = PdfDocument()
        try {
            var lineIdx = 0
            var pageNum = 1
            while (lineIdx < bodyLayout.lineCount) {
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()
                val page = pdf.startPage(pageInfo)
                val canvas = page.canvas

                var y = margin.toFloat()
                if (pageNum == 1) {
                    canvas.drawText(entity.title.take(60), margin.toFloat(), y + 18f, titlePaint)
                    y += 32f
                    canvas.drawText(metaText, margin.toFloat(), y + 10f, metaPaint)
                    y += 22f
                    canvas.drawLine(margin.toFloat(), y, (pageWidth - margin).toFloat(), y, metaPaint)
                    y += 24f
                }

                val availableHeight = (pageHeight - margin - 24) - y
                var drawnHeight = 0f
                while (lineIdx < bodyLayout.lineCount) {
                    val lineTop = bodyLayout.getLineTop(lineIdx)
                    val lineBottom = bodyLayout.getLineBottom(lineIdx)
                    val lineHeight = (lineBottom - lineTop).toFloat()
                    if (drawnHeight > 0f && drawnHeight + lineHeight > availableHeight) break

                    val start = bodyLayout.getLineStart(lineIdx)
                    val end = bodyLayout.getLineEnd(lineIdx)
                    val lineText = bodyLayout.text.subSequence(start, end).toString().trimEnd('\n')
                    val baseline = y + drawnHeight + (bodyLayout.getLineBaseline(lineIdx) - lineTop)
                    canvas.drawText(lineText, margin.toFloat(), baseline, bodyPaint)
                    drawnHeight += lineHeight
                    lineIdx++
                }

                canvas.drawText("TinyScribe · Page $pageNum", margin.toFloat(), (pageHeight - 24).toFloat(), metaPaint)
                pdf.finishPage(page)
                pageNum++
            }
            pdf.writeTo(out)
        } finally {
            pdf.close()
        }
    }

    fun writeDocx(out: OutputStream, entity: TranscriptionEntity) {
        val dateStr = SimpleDateFormat("MMM d, yyyy HH:mm", Locale.getDefault()).format(Date(entity.createdAt))
        val paragraphs = buildList {
            add(paragraphXml(entity.title, bold = true, sizeHalfPt = 36))
            add(paragraphXml("$dateStr  |  ${entity.languageName}  |  ${entity.wordCount} words  |  ${entity.engineName}", bold = false, sizeHalfPt = 18, colorHex = "566064"))
            add(paragraphXml("", bold = false, sizeHalfPt = 20))
            entity.body.split("\n").forEach { line ->
                add(paragraphXml(line, bold = false, sizeHalfPt = 22))
            }
        }.joinToString("")

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""

        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>$paragraphs<w:sectPr/></w:body>
</w:document>"""

        ZipOutputStream(out).use { zip ->
            fun addEntry(name: String, xml: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            addEntry("[Content_Types].xml", contentTypes)
            addEntry("_rels/.rels", rels)
            addEntry("word/document.xml", documentXml)
        }
    }

    private fun paragraphXml(text: String, bold: Boolean, sizeHalfPt: Int, colorHex: String? = null): String {
        val escaped = escapeXml(text)
        val bTag = if (bold) "<w:b/>" else ""
        val cTag = if (colorHex != null) "<w:color w:val=\"$colorHex\"/>" else ""
        return "<w:p><w:r><w:rPr>$bTag<w:sz w:val=\"$sizeHalfPt\"/>$cTag</w:rPr><w:t xml:space=\"preserve\">$escaped</w:t></w:r></w:p>"
    }

    private fun escapeXml(input: String): String {
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    fun shareText(context: Context, title: String, body: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, "$title\n\n$body")
        }
        val chooser = Intent.createChooser(sendIntent, "Share transcription").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
