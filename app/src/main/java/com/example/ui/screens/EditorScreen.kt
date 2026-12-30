package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.example.data.TranscriptionEntity
import com.example.export.ExportFormat
import com.example.export.TranscriptExporter
import com.example.ui.components.formatDurationTimer
import com.example.ui.components.formatShortDate
import kotlinx.coroutines.delay
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    entity: TranscriptionEntity?,
    autoSaveEnabled: Boolean,
    playingPath: String? = null,
    isPlaying: Boolean = false,
    playbackPositionMs: Long = 0L,
    playbackDurationMs: Long = 0L,
    onPlayAudio: ((File) -> Unit)? = null,
    onSeekAudio: ((Long) -> Unit)? = null,
    onSave: (TranscriptionEntity) -> Unit,
    onToggleFavorite: (TranscriptionEntity) -> Unit,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    if (entity == null) {
        BackHandler(onBack = onBack)
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Transcription not found.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }

    var title by remember(entity.id) { mutableStateOf(entity.title) }
    var fieldValue by remember(entity.id) { mutableStateOf(TextFieldValue(entity.body)) }
    val undoStack = remember(entity.id) { mutableStateListOf<String>() }
    val redoStack = remember(entity.id) { mutableStateListOf<String>() }
    var lastUndoSnapshotMs by remember(entity.id) { mutableLongStateOf(0L) }
    var hasUnsavedChanges by remember(entity.id) { mutableStateOf(false) }
    var saveStatusText by remember(entity.id) { mutableStateOf("Saved locally") }

    var showFindReplace by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }

    var showExportSheet by remember { mutableStateOf(false) }
    var pendingExportFormat by remember { mutableStateOf(ExportFormat.TXT) }

    fun handleBack() {
        if (hasUnsavedChanges) {
            onSave(entity.copy(title = title.ifBlank { "Untitled" }, body = fieldValue.text))
            hasUnsavedChanges = false
        }
        onBack()
    }

    BackHandler(onBack = { handleBack() })

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val uri = if (res.resultCode == Activity.RESULT_OK) res.data?.data else null
        if (uri != null) {
            val latest = entity.copy(
                title = title.ifBlank { "Untitled" },
                body = fieldValue.text,
                wordCount = TranscriptionEntity.countWords(fieldValue.text),
            )
            val result = TranscriptExporter.writeToUri(context, uri, latest, pendingExportFormat)
            if (result.isSuccess) {
                onShowMessage("Exported as ${pendingExportFormat.label}.")
            } else {
                onShowMessage("Export failed: ${result.exceptionOrNull()?.message ?: "unknown error"}")
            }
        }
    }

    // Debounced auto-save
    LaunchedEffect(title, fieldValue.text, autoSaveEnabled) {
        if (!hasUnsavedChanges) return@LaunchedEffect
        if (autoSaveEnabled) {
            saveStatusText = "Saving…"
            delay(750L)
            onSave(entity.copy(title = title.ifBlank { "Untitled" }, body = fieldValue.text))
            hasUnsavedChanges = false
            saveStatusText = "Saved locally"
        } else {
            saveStatusText = "Unsaved edits"
        }
    }

    fun pushUndoSnapshotIfNeeded(previousText: String, newText: String, force: Boolean = false) {
        if (previousText == newText) return
        val now = System.currentTimeMillis()
        val isWordBoundary = kotlin.math.abs(newText.length - previousText.length) > 1 ||
            newText.endsWith(" ") || newText.endsWith("\n")
        if (force || undoStack.isEmpty() || isWordBoundary || now - lastUndoSnapshotMs > 800L) {
            if (undoStack.size >= 40) undoStack.removeAt(0)
            undoStack.add(previousText)
            lastUndoSnapshotMs = now
        }
        redoStack.clear()
        hasUnsavedChanges = true
    }

    fun applyBodyChange(newText: String, selection: TextRange = TextRange(newText.length)) {
        if (newText != fieldValue.text) {
            pushUndoSnapshotIfNeeded(fieldValue.text, newText, force = true)
        }
        fieldValue = TextFieldValue(text = newText, selection = selection)
    }

    fun performUndo() {
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeAt(undoStack.lastIndex)
        redoStack.add(fieldValue.text)
        fieldValue = TextFieldValue(prev, TextRange(prev.length))
        hasUnsavedChanges = true
    }

    fun performRedo() {
        if (redoStack.isEmpty()) return
        val next = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(fieldValue.text)
        fieldValue = TextFieldValue(next, TextRange(next.length))
        hasUnsavedChanges = true
    }

    fun copyToClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(title, fieldValue.text))
        onShowMessage("Copied to clipboard.")
    }

    val matchCount = remember(fieldValue.text, findQuery) {
        if (findQuery.isEmpty()) 0
        else Regex(Regex.escape(findQuery), RegexOption.IGNORE_CASE).findAll(fieldValue.text).count()
    }

    val wordCount = remember(fieldValue.text) { TranscriptionEntity.countWords(fieldValue.text) }
    val hasTimestamps = remember(entity.segmentsJson) { entity.hasRealTimestamps() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        TopAppBar(
            title = {
                Column {
                    Text(saveStatusText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    Text(
                        "${entity.languageName} · $wordCount words · ${formatDurationTimer(entity.durationMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = { handleBack() }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                IconButton(onClick = { onToggleFavorite(entity) }) {
                    Icon(
                        imageVector = if (entity.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Toggle favorite",
                        tint = if (entity.isFavorite) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        onSave(entity.copy(title = title.ifBlank { "Untitled" }, body = fieldValue.text))
                        hasUnsavedChanges = false
                        saveStatusText = "Saved locally"
                        onShowMessage("Changes saved.")
                    },
                    modifier = Modifier.testTag("editor_save_button"),
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = "Save transcription")
                }
                IconButton(onClick = { showExportSheet = true }, modifier = Modifier.testTag("editor_export_button")) {
                    Icon(Icons.Rounded.Download, contentDescription = "Export transcription")
                }
                IconButton(
                    onClick = { TranscriptExporter.shareText(context, title, fieldValue.text) },
                    modifier = Modifier.testTag("editor_share_button"),
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = "Share transcription")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )

        // Editor Action Toolbar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { performUndo() }, enabled = undoStack.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                }
                IconButton(onClick = { performRedo() }, enabled = redoStack.isNotEmpty()) {
                    Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
                }
                IconButton(onClick = {
                    fieldValue = fieldValue.copy(selection = TextRange(0, fieldValue.text.length))
                }) {
                    Icon(Icons.Rounded.SelectAll, contentDescription = "Select all")
                }
                IconButton(onClick = { copyToClipboard() }, modifier = Modifier.testTag("editor_copy_button")) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy text")
                }
                IconButton(onClick = { showFindReplace = !showFindReplace }, modifier = Modifier.testTag("editor_find_button")) {
                    Icon(
                        Icons.Rounded.FindReplace,
                        contentDescription = "Find and replace",
                        tint = if (showFindReplace) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Expandable Find & Replace Bar
        AnimatedVisibility(visible = showFindReplace) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it },
                            label = { Text("Find ($matchCount matches)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("editor_find_input"),
                        )
                        OutlinedTextField(
                            value = replaceQuery,
                            onValueChange = { replaceQuery = it },
                            label = { Text("Replace with") },
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("editor_replace_input"),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (findQuery.isEmpty()) return@OutlinedButton
                                val regex = Regex(Regex.escape(findQuery), RegexOption.IGNORE_CASE)
                                val startIdx = fieldValue.selection.end.coerceIn(0, fieldValue.text.length)
                                val match = regex.find(fieldValue.text, startIndex = startIdx)
                                    ?: regex.find(fieldValue.text, startIndex = 0)
                                if (match != null) {
                                    val updated = fieldValue.text.replaceRange(match.range, replaceQuery)
                                    applyBodyChange(updated, TextRange(match.range.first + replaceQuery.length))
                                } else {
                                    onShowMessage("No match found.")
                                }
                            },
                            enabled = matchCount > 0,
                        ) { Text("Replace Next") }
                        Button(
                            onClick = {
                                if (findQuery.isEmpty()) return@Button
                                val updated = Regex(Regex.escape(findQuery), RegexOption.IGNORE_CASE)
                                    .replace(fieldValue.text, replaceQuery)
                                applyBodyChange(updated)
                                onShowMessage("Replaced $matchCount occurrence(s).")
                            },
                            enabled = matchCount > 0,
                        ) { Text("Replace All") }
                    }
                }
            }
        }

        // Editable Document Surface
        Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BasicTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        hasUnsavedChanges = true
                    },
                    textStyle = MaterialTheme.typography.headlineMedium.copy(
                        color = MaterialTheme.colorScheme.onBackground,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        if (title.isEmpty()) {
                            Text("Untitled transcription", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.outline)
                        }
                        inner()
                    },
                    modifier = Modifier.fillMaxWidth().testTag("editor_title_input"),
                )

                Text(
                    text = "${formatShortDate(entity.createdAt)} · ${entity.sourceType} · ${entity.engineName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val linkedAudioFile = remember(entity.audioPath) {
                    entity.audioPath?.let { File(it) }?.takeIf { it.exists() }
                }
                if (linkedAudioFile != null && onPlayAudio != null) {
                    val activeThis = playingPath == linkedAudioFile.absolutePath
                    val playingThis = activeThis && isPlaying
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth().testTag("editor_audio_player"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledTonalIconButton(onClick = { onPlayAudio(linkedAudioFile) }) {
                                Icon(
                                    imageVector = if (playingThis) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (playingThis) "Pause linked audio" else "Play linked audio",
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                if (activeThis && playbackDurationMs > 0L && onSeekAudio != null) {
                                    Slider(
                                        value = playbackPositionMs.toFloat().coerceIn(0f, playbackDurationMs.toFloat()),
                                        onValueChange = { onSeekAudio(it.toLong()) },
                                        valueRange = 0f..playbackDurationMs.toFloat(),
                                    )
                                } else {
                                    Text(
                                        text = "Linked Audio · ${formatDurationTimer(entity.durationMs)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "Tap play to review while editing",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                BasicTextField(
                    value = fieldValue,
                    onValueChange = { newVal ->
                        if (newVal.text != fieldValue.text) {
                            pushUndoSnapshotIfNeeded(fieldValue.text, newVal.text)
                        }
                        fieldValue = newVal
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onBackground,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    decorationBox = { inner ->
                        if (fieldValue.text.isEmpty()) {
                            Text(
                                "Start typing or editing your transcription…",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                        inner()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 360.dp)
                        .testTag("editor_body_input"),
                )
            }
        }
    }

    if (showExportSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showExportSheet = false }, sheetState = sheetState) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Export Transcription", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Choose a document format to save anywhere on your device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                ExportFormat.entries.forEach { format ->
                    val enabled = !format.requiresTimestamps || hasTimestamps
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (enabled) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = enabled) {
                                pendingExportFormat = format
                                showExportSheet = false
                                val draft = entity.copy(title = title.ifBlank { "Untitled" }, body = fieldValue.text)
                                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = format.mimeType
                                    putExtra(Intent.EXTRA_TITLE, TranscriptExporter.suggestedFileName(draft, format))
                                }
                                exportLauncher.launch(intent)
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    format.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                )
                                if (!enabled) {
                                    Text(
                                        "Unavailable — engine did not provide genuine word timestamps.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    )
                                }
                            }
                            if (enabled) {
                                Icon(Icons.Rounded.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}
