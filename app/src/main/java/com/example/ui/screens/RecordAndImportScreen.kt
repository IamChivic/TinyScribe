package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Transcribe
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.audio.AudioDecoder
import com.example.audio.RecorderError
import com.example.data.RecordingEntity
import com.example.engine.FileTranscriptionStage
import com.example.ui.FileImportUiState
import com.example.ui.components.WaveformVisualizer
import com.example.ui.components.formatBytes
import com.example.ui.components.formatDurationTimer
import com.example.ui.components.formatShortDate
import java.io.File

@Composable
fun RecordAndImportScreen(
    initialTab: Int = 0,
    fileImportState: FileImportUiState,
    recordings: List<RecordingEntity>,
    isRecording: Boolean,
    isRecordingPaused: Boolean,
    recorderWaveform: List<Float>,
    recorderElapsedMs: Long,
    recorderError: RecorderError?,
    playingPath: String?,
    isPlaying: Boolean,
    playbackPositionMs: Long,
    playbackDurationMs: Long,
    onSelectAudioUri: (Uri) -> Unit,
    onStartFileTranscription: () -> Unit,
    onCancelFileTranscription: () -> Unit,
    onResetFileImport: () -> Unit,
    onOpenTranscription: (Long) -> Unit,
    onStartRecording: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopAndSaveRecording: () -> Unit,
    onClearRecorderError: () -> Unit,
    onPlayRecording: (File) -> Unit,
    onPlayUri: (Uri) -> Unit,
    onSeekPlayback: (Long) -> Unit,
    onTranscribeRecording: (RecordingEntity) -> Unit,
    onRenameRecording: (Long, String) -> Unit,
    onDeleteRecording: (RecordingEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var selectedTab by remember(initialTab) { mutableStateOf(initialTab) }
    var renamingTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    var showMicDialog by remember { mutableStateOf(false) }

    DisposableEffect(isRecording, isRecordingPaused) {
        val activeCapture = isRecording && !isRecordingPaused
        view.keepScreenOn = activeCapture
        onDispose { view.keepScreenOn = false }
    }

    val openAudioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onSelectAudioUri(uri)
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onStartRecording() else showMicDialog = true
    }

    fun startRecordingWithPermission() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) onStartRecording() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column {
                Text(
                    text = "Audio Studio",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Import existing files or record 16 kHz mono WAV",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    icon = { Icon(Icons.Rounded.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("tab_import_audio"),
                ) { Text("Import Audio") }
                SegmentedButton(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    icon = { Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.testTag("tab_voice_recorder"),
                ) { Text("Record & Files") }
            }

            if (selectedTab == 0) {
                ImportTabContent(
                    state = fileImportState,
                    playingPath = playingPath,
                    isPlaying = isPlaying,
                    onPickFile = { openAudioLauncher.launch(AudioDecoder.supportedMimeTypes) },
                    onStartTranscribe = onStartFileTranscription,
                    onCancel = onCancelFileTranscription,
                    onReset = onResetFileImport,
                    onPlayUri = onPlayUri,
                    onOpenTranscription = onOpenTranscription,
                )
            } else {
                RecorderTabContent(
                    recordings = recordings,
                    isRecording = isRecording,
                    isRecordingPaused = isRecordingPaused,
                    waveform = recorderWaveform,
                    elapsedMs = recorderElapsedMs,
                    error = recorderError,
                    playingPath = playingPath,
                    isPlaying = isPlaying,
                    playbackPositionMs = playbackPositionMs,
                    playbackDurationMs = playbackDurationMs,
                    onStart = { startRecordingWithPermission() },
                    onPause = onPauseRecording,
                    onResume = onResumeRecording,
                    onStopSave = onStopAndSaveRecording,
                    onClearError = onClearRecorderError,
                    onPlay = onPlayRecording,
                    onSeek = onSeekPlayback,
                    onTranscribe = onTranscribeRecording,
                    onRequestRename = {
                        renamingTarget = it
                        renameText = it.title
                    },
                    onDelete = onDeleteRecording,
                )
            }
        }
    }

    if (renamingTarget != null) {
        AlertDialog(
            onDismissRequest = { renamingTarget = null },
            title = { Text("Rename Recording") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Title") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(onClick = {
                    renamingTarget?.let { onRenameRecording(it.id, renameText) }
                    renamingTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingTarget = null }) { Text("Cancel") }
            },
        )
    }

    if (showMicDialog) {
        AlertDialog(
            onDismissRequest = { showMicDialog = false },
            title = { Text("Microphone permission required") },
            text = { Text("Allow microphone access in Android Settings to record audio notes offline.") },
            confirmButton = {
                Button(onClick = { showMicDialog = false }) { Text("OK") }
            },
        )
    }
}

@Composable
private fun ImportTabContent(
    state: FileImportUiState,
    playingPath: String?,
    isPlaying: Boolean,
    onPickFile: () -> Unit,
    onStartTranscribe: () -> Unit,
    onCancel: () -> Unit,
    onReset: () -> Unit,
    onPlayUri: (Uri) -> Unit,
    onOpenTranscription: (Long) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Select Audio File", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "WAV · MP3 · M4A · AAC · FLAC · OGG",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        "Files are decoded locally on your phone into mono 16 kHz PCM using the Android Storage Access Framework — zero storage permissions required.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onPickFile,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().testTag("pick_audio_file_button"),
                    ) {
                        Icon(Icons.Rounded.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (state is FileImportUiState.Idle) "Choose Audio File" else "Choose Different File")
                    }
                }
            }
        }

        when (state) {
            FileImportUiState.Idle -> Unit
            is FileImportUiState.Inspecting -> item {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Inspecting audio metadata…", style = MaterialTheme.typography.titleSmall)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            is FileImportUiState.Ready -> item {
                val meta = state.metadata
                val playingThis = playingPath == state.uri.toString() && isPlaying
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(meta.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${formatDurationTimer(meta.durationMs)} · ${meta.sampleRate} Hz · ${meta.channels}ch · ${formatBytes(meta.sizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onPlayUri(state.uri) }) {
                                Icon(if (playingThis) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Preview audio")
                            }
                        }
                        Button(
                            onClick = onStartTranscribe,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("start_file_transcription_button"),
                        ) {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Transcribe Audio")
                        }
                    }
                }
            }
            is FileImportUiState.Processing -> item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(state.metadata.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    when (state.stage) {
                                        FileTranscriptionStage.Decoding -> "Decoding to 16 kHz mono PCM…"
                                        FileTranscriptionStage.Transcribing -> "Transcribing on-device…"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Text(
                                "${(state.progress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { state.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().testTag("cancel_transcription_button")) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel")
                        }
                    }
                }
            }
            is FileImportUiState.Completed -> item {
                val res = state.result
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(res.metadata.displayName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${res.engineUsed} · ${formatDurationTimer(res.metadata.durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        WaveformVisualizer(
                            amplitudes = res.waveformPeaks,
                            activeColor = MaterialTheme.colorScheme.primary,
                            isActive = true,
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                        )
                        if (res.notice != null) {
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                    Text(res.notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (res.text.isNotBlank()) {
                            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = res.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 8,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(14.dp),
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            if (state.savedId != null) {
                                Button(
                                    onClick = { onOpenTranscription(state.savedId) },
                                    modifier = Modifier.weight(1f),
                                ) { Text("Open in Editor") }
                            }
                            OutlinedButton(onClick = onReset, modifier = Modifier.weight(if (state.savedId != null) 0.7f else 1f)) {
                                Text("Clear")
                            }
                        }
                    }
                }
            }
            is FileImportUiState.Error -> item {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Unable to process audio file", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text(state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                            TextButton(onClick = onReset) { Text("Dismiss") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecorderTabContent(
    recordings: List<RecordingEntity>,
    isRecording: Boolean,
    isRecordingPaused: Boolean,
    waveform: List<Float>,
    elapsedMs: Long,
    error: RecorderError?,
    playingPath: String?,
    isPlaying: Boolean,
    playbackPositionMs: Long,
    playbackDurationMs: Long,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStopSave: () -> Unit,
    onClearError: () -> Unit,
    onPlay: (File) -> Unit,
    onSeek: (Long) -> Unit,
    onTranscribe: (RecordingEntity) -> Unit,
    onRequestRename: (RecordingEntity) -> Unit,
    onDelete: (RecordingEntity) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (error != null) {
            item {
                val msg = when (error) {
                    RecorderError.PermissionMissing -> "Microphone permission is required."
                    RecorderError.InsufficientStorage -> "Insufficient free storage to save recordings."
                    RecorderError.MicrophoneUnavailable -> "Microphone is unavailable or in use by another app."
                    RecorderError.InterruptedBySystem -> "Recording paused due to audio focus interruption."
                    is RecorderError.WriteFailure -> "Disk write failure: ${error.detail}"
                }
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                        TextButton(onClick = onClearError) { Text("OK") }
                    }
                }
            }
        }

        // Recorder Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = formatDurationTimer(elapsedMs, showTenths = true),
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontFamily = com.example.ui.theme.JetBrainsMonoFont,
                        ),
                        color = if (isRecording && !isRecordingPaused) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                    )
                    WaveformVisualizer(
                        amplitudes = if (waveform.isEmpty()) List(40) { 0.08f } else waveform,
                        activeColor = if (isRecording && !isRecordingPaused) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        isActive = isRecording && !isRecordingPaused,
                        modifier = Modifier.fillMaxWidth().height(64.dp),
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!isRecording) {
                            FilledIconButton(
                                onClick = onStart,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = MaterialTheme.colorScheme.onSecondary,
                                ),
                                shape = CircleShape,
                                modifier = Modifier.size(64.dp).testTag("recorder_start_button"),
                            ) {
                                Icon(Icons.Rounded.Mic, contentDescription = "Start recording", modifier = Modifier.size(30.dp))
                            }
                        } else {
                            FilledIconButton(
                                onClick = { if (isRecordingPaused) onResume() else onPause() },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                                shape = CircleShape,
                                modifier = Modifier.size(56.dp).testTag("recorder_pause_button"),
                            ) {
                                Icon(if (isRecordingPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, contentDescription = if (isRecordingPaused) "Resume" else "Pause")
                            }
                            FilledIconButton(
                                onClick = onStopSave,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = MaterialTheme.colorScheme.onSecondary,
                                ),
                                shape = CircleShape,
                                modifier = Modifier.size(64.dp).testTag("recorder_stop_save_button"),
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = "Stop and save recording", modifier = Modifier.size(30.dp))
                            }
                        }
                    }
                    Text(
                        text = if (isRecording) {
                            if (isRecordingPaused) "Paused · Tap play to resume" else "Recording 16 kHz mono WAV"
                        } else "Ready · Stored locally in app-private storage",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Text(
                text = "Saved Recordings (${recordings.size})",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        if (recordings.isEmpty()) {
            item {
                Text(
                    "Recordings you capture will appear here for playback and transcription.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            items(recordings, key = { it.id }) { rec ->
                val isThisActive = playingPath == rec.filePath
                val isThisPlaying = isThisActive && isPlaying
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilledIconButton(
                                onClick = { onPlay(File(rec.filePath)) },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                            ) {
                                Icon(if (isThisPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = if (isThisPlaying) "Pause" else "Play")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rec.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${formatShortDate(rec.createdAt)} · ${formatDurationTimer(rec.durationMs)} · ${formatBytes(rec.sizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onRequestRename(rec) }) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Rename recording", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDelete(rec) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete recording", modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (isThisActive && playbackDurationMs > 0L) {
                            Slider(
                                value = playbackPositionMs.toFloat().coerceIn(0f, playbackDurationMs.toFloat()),
                                onValueChange = { onSeek(it.toLong()) },
                                valueRange = 0f..playbackDurationMs.toFloat(),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = if (rec.isTranscribed) "Transcribed" else "Not transcribed yet",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (rec.isTranscribed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = { onTranscribe(rec) }) {
                                Icon(Icons.Rounded.Transcribe, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Transcribe")
                            }
                        }
                    }
                }
            }
        }
    }
}
