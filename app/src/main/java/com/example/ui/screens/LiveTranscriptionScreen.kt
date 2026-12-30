package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.engine.ActiveEngineKind
import com.example.engine.LiveSpeechState
import com.example.engine.SupportedLanguage
import com.example.engine.TinyAsrCatalog
import com.example.ui.components.OfflineStatusPill
import com.example.ui.components.WaveformVisualizer
import com.example.ui.components.formatDurationTimer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveTranscriptionScreen(
    liveState: LiveSpeechState,
    committedText: String,
    partialText: String,
    waveformBars: List<Float>,
    elapsedMs: Long,
    silenceDetected: Boolean,
    confidenceNote: String?,
    activeEngine: ActiveEngineKind,
    currentLanguage: SupportedLanguage,
    bufferedCount: Int = 0,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onSave: () -> Unit,
    onEditText: (String) -> Unit,
    onEditModeChanged: (Boolean) -> Unit = {},
    onSelectLanguage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var showPermissionDialog by remember { mutableStateOf(false) }
    var permissionDeniedPermanently by remember { mutableStateOf(false) }
    var showLanguageSheet by remember { mutableStateOf(false) }
    var isEditMode by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        onStart()
    }

    fun startWithOptionalNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onStart()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            permissionDeniedPermanently = false
            startWithOptionalNotificationPermission()
        } else {
            permissionDeniedPermanently = true
            showPermissionDialog = true
        }
    }

    fun requestStartWithPermission() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startWithOptionalNotificationPermission()
        } else {
            showPermissionDialog = true
        }
    }

    val isListening = liveState is LiveSpeechState.Listening || liveState is LiveSpeechState.Processing
    val isPaused = liveState is LiveSpeechState.Paused
    val isIdle = liveState is LiveSpeechState.Idle
    val isError = liveState is LiveSpeechState.Error

    DisposableEffect(isListening) {
        view.keepScreenOn = isListening
        onDispose { view.keepScreenOn = false }
    }

    DisposableEffect(Unit) {
        onDispose { onEditModeChanged(false) }
    }

    val statusText = when (liveState) {
        LiveSpeechState.Idle -> "Ready to listen"
        LiveSpeechState.Listening -> if (silenceDetected) "Waiting for speech…" else "Listening live"
        LiveSpeechState.Processing -> "Refining phrase…"
        LiveSpeechState.Paused -> "Paused"
        is LiveSpeechState.Error -> "Attention needed"
    }

    val scrollState = rememberScrollState()

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Top Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "Live Studio",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = activeEngine.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OfflineStatusPill(
                    label = if (isListening) "LIVE · ${activeEngine.badge}" else activeEngine.badge,
                    isLiveActive = isListening,
                )
            }

            // Status + Language Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.clickable { showLanguageSheet = true }.testTag("live_language_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = "Select language",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "${currentLanguage.name} · ${currentLanguage.code.uppercase()}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                Text(
                    text = formatDurationTimer(elapsedMs, showTenths = true),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = com.example.ui.theme.JetBrainsMonoFont,
                    ),
                    color = if (isListening) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("live_timer"),
                )
            }

            // Error banner
            AnimatedVisibility(visible = isError) {
                val err = liveState as? LiveSpeechState.Error
                if (err != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = err.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                if (err.recoverable) {
                                    TextButton(onClick = { requestStartWithPermission() }) {
                                        Text("Try again")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Transcript Canvas
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Inner header strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(
                                        color = when {
                                            isListening -> MaterialTheme.colorScheme.secondary
                                            isPaused -> MaterialTheme.colorScheme.tertiary
                                            else -> MaterialTheme.colorScheme.outline
                                        },
                                        shape = CircleShape,
                                    )
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                            confidenceNote?.let {
                                Text(
                                    text = "· $it",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                        if (committedText.isNotEmpty() || isEditMode) {
                            TextButton(
                                onClick = {
                                    isEditMode = !isEditMode
                                    onEditModeChanged(isEditMode)
                                },
                                modifier = Modifier.testTag("live_toggle_edit_button"),
                            ) {
                                Icon(
                                    imageVector = if (isEditMode) Icons.Rounded.Check else Icons.Rounded.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (isEditMode) "Done" else "Edit")
                            }
                        }
                    }

                    AnimatedVisibility(visible = isEditMode && bufferedCount > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = "$bufferedCount new phrase(s) buffered — tap Done to append",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }

                    // Transcript body
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 18.dp, vertical = 6.dp)
                            .verticalScroll(scrollState),
                    ) {
                        when {
                            isEditMode -> {
                                BasicTextField(
                                    value = committedText,
                                    onValueChange = onEditText,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("live_editable_transcript"),
                                )
                            }
                            committedText.isBlank() && partialText.isBlank() -> {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 48.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isListening) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                        modifier = Modifier.size(40.dp),
                                    )
                                    Text(
                                        text = if (isListening) {
                                            "Start speaking naturally — words appear here as they are recognized."
                                        } else {
                                            "Tap the microphone button below to begin live speech-to-text."
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                    )
                                }
                            }
                            else -> {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (committedText.isNotBlank()) {
                                        Text(
                                            text = committedText,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    if (partialText.isNotBlank()) {
                                        Text(
                                            text = partialText,
                                            style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Waveform Strip inside bottom of studio card
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        WaveformVisualizer(
                            amplitudes = waveformBars,
                            activeColor = if (isListening) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                            isActive = isListening,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                        )
                    }
                }
            }

            // Bottom Studio Transport Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Clear
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FilledTonalIconButton(
                        onClick = { if (committedText.isNotBlank() || partialText.isNotBlank()) showClearConfirm = true },
                        enabled = committedText.isNotBlank() || partialText.isNotBlank(),
                        modifier = Modifier.size(52.dp).testTag("live_clear_button"),
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear transcript")
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("Clear", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // Pause / Resume (when active) or Primary Start
                if (isIdle || isError) {
                    FilledIconButton(
                        onClick = { requestStartWithPermission() },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary,
                        ),
                        shape = CircleShape,
                        modifier = Modifier.size(76.dp).testTag("live_start_button"),
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = "Start listening", modifier = Modifier.size(34.dp))
                    }
                } else {
                    FilledIconButton(
                        onClick = { if (isPaused) onResume() else onPause() },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (isPaused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            contentColor = if (isPaused) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary,
                        ),
                        shape = CircleShape,
                        modifier = Modifier.size(76.dp).testTag("live_pause_resume_button"),
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = if (isPaused) "Resume listening" else "Pause listening",
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }

                // Stop / Save
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!isIdle && !isError) {
                        FilledTonalIconButton(
                            onClick = onStop,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                            modifier = Modifier.size(52.dp).testTag("live_stop_button"),
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = "Stop listening")
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Stop", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        FilledTonalIconButton(
                            onClick = onSave,
                            enabled = committedText.isNotBlank() || partialText.isNotBlank(),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                            modifier = Modifier.size(52.dp).testTag("live_save_button"),
                        ) {
                            Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Save transcription")
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("Save", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (showPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showPermissionDialog = false },
            icon = { Icon(Icons.Rounded.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            title = { Text(stringResource(R.string.mic_permission_title)) },
            text = { Text(stringResource(R.string.mic_permission_rationale)) },
            confirmButton = {
                Button(
                    onClick = {
                        showPermissionDialog = false
                        if (permissionDeniedPermanently) {
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                            context.startActivity(intent)
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                ) {
                    Text(if (permissionDeniedPermanently) stringResource(R.string.action_open_settings) else stringResource(R.string.action_grant_permission))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear current transcript?") },
            text = { Text("Unsaved text from this live session will be removed.") },
            confirmButton = {
                Button(onClick = {
                    showClearConfirm = false
                    onClear()
                }) { Text("Clear") }
            },
            dismissButton = {
                OutlinedButton(onClick = { showClearConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    if (showLanguageSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showLanguageSheet = false }, sheetState = sheetState) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    text = "Recognition Language",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
                LazyColumn(modifier = Modifier.fillMaxWidth().height(360.dp)) {
                    items(TinyAsrCatalog.supportedLanguages, key = { it.code }) { lang ->
                        val selected = lang.code == currentLanguage.code
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectLanguage(lang.code)
                                    showLanguageSheet = false
                                }
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(lang.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${lang.nativeName} · Pack: ${lang.recommendedPackId}.tzf.gz",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (selected) {
                                Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}
