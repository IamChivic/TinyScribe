package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.UserSettings
import com.example.engine.TinyAsrCatalog
import com.example.engine.TinyAsrNative
import com.example.ui.StorageStats
import com.example.ui.components.formatBytes
import com.example.ui.theme.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    storageStats: StorageStats,
    isNativeBundled: Boolean,
    onOpenModels: () -> Unit,
    onSelectLanguage: (String) -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onToggleAutoSave: (Boolean) -> Unit,
    onToggleOfflineOnly: (Boolean) -> Unit,
    onToggleKeepAudio: (Boolean) -> Unit,
    onDeleteAllModels: () -> Unit,
    onClearAllTranscriptions: () -> Unit,
    onExportLibraryZip: ((Uri) -> Unit)? = null,
    onImportLibraryZip: ((Uri) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var showLanguageSheet by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }
    var showNativeGuideDialog by remember { mutableStateOf(false) }
    var confirmClearModels by remember { mutableStateOf(false) }
    var confirmClearTranscripts by remember { mutableStateOf(false) }

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) onExportLibraryZip?.invoke(uri)
    }

    val importZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onImportLibraryZip?.invoke(uri)
    }

    val currentLang = TinyAsrCatalog.findLanguage(settings.languageCode)

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Column {
                    Text("Settings", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Recognition engine, privacy & storage",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Recognition & Models Section
            item {
                SettingsSectionCard(title = "Speech Engine & Language") {
                    SettingsNavRow(
                        icon = Icons.Rounded.Language,
                        title = "Recognition Language",
                        subtitle = "${currentLang.name} (${currentLang.nativeName})",
                        onClick = { showLanguageSheet = true },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsNavRow(
                        icon = Icons.Rounded.Memory,
                        title = "TinyASR Model Manager",
                        subtitle = "${storageStats.downloadedModelCount} downloaded · ${formatBytes(storageStats.modelsBytes)}",
                        onClick = onOpenModels,
                        modifier = Modifier.testTag("settings_models_row"),
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsNavRow(
                        icon = Icons.Rounded.Code,
                        title = "Engine Integration Status",
                        subtitle = if (isNativeBundled) "libtinyasr_jni.so active (16 kHz float32)" else "Android on-device engine active · tap for NDK build guide",
                        onClick = { showNativeGuideDialog = true },
                    )
                }
            }

            // Appearance Section
            item {
                SettingsSectionCard(title = "Appearance") {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Palette, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Theme", style = MaterialTheme.typography.titleSmall)
                    }
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        ThemeMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = settings.themeMode == mode,
                                onClick = { onSelectTheme(mode) },
                                shape = SegmentedButtonDefaults.itemShape(idx, ThemeMode.entries.size),
                            ) {
                                Text(mode.name.lowercase().replaceFirstChar { it.uppercase() })
                            }
                        }
                    }
                }
            }

            // Preferences
            item {
                SettingsSectionCard(title = "Editor & Privacy Preferences") {
                    SettingsSwitchRow(
                        title = "Auto-save edits",
                        subtitle = "Persist changes automatically while editing",
                        checked = settings.autoSaveEditor,
                        onCheckedChange = onToggleAutoSave,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow(
                        title = "Prefer offline recognition",
                        subtitle = "Keep speech processing strictly on-device",
                        checked = settings.preferOfflineOnly,
                        onCheckedChange = onToggleOfflineOnly,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsSwitchRow(
                        title = "Save local audio copies",
                        subtitle = "Store recorded 16 kHz WAV files privately",
                        checked = settings.keepLocalAudioCopy,
                        onCheckedChange = onToggleKeepAudio,
                    )
                }
            }

            // Storage
            item {
                SettingsSectionCard(title = "Local Storage") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Free device space: ${formatBytes(storageStats.freeDeviceBytes)}", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            "Models: ${formatBytes(storageStats.modelsBytes)} · Recordings: ${formatBytes(storageStats.recordingsBytes)} (${storageStats.recordingCount}) · Transcripts: ${storageStats.transcriptionCount}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
                            OutlinedButton(
                                onClick = { confirmClearModels = true },
                                enabled = storageStats.downloadedModelCount > 0,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Clear Models")
                            }
                            OutlinedButton(
                                onClick = { confirmClearTranscripts = true },
                                enabled = storageStats.transcriptionCount > 0,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(4.dp))
                                Text("Clear Notes")
                            }
                        }
                        if (onExportLibraryZip != null && onImportLibraryZip != null) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))
                            Text(
                                "Manual Local Backup (ZIP)",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                "Android cloud Auto Backup is disabled for privacy. Export or restore your library manually as a portable ZIP archive (JSON + Markdown).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 2.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        val stamp = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
                                        exportZipLauncher.launch("tinyscribe_backup_$stamp.zip")
                                    },
                                    enabled = storageStats.transcriptionCount > 0,
                                    modifier = Modifier.weight(1f).testTag("settings_export_zip_button"),
                                ) {
                                    Icon(Icons.Rounded.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Export ZIP")
                                }
                                OutlinedButton(
                                    onClick = {
                                        importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                                    },
                                    modifier = Modifier.weight(1f).testTag("settings_import_zip_button"),
                                ) {
                                    Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Restore ZIP")
                                }
                            }
                        }
                    }
                }
            }

            // Privacy & About
            item {
                SettingsSectionCard(title = "Privacy & Legal") {
                    SettingsNavRow(
                        icon = Icons.Rounded.Shield,
                        title = "Privacy Guarantee",
                        subtitle = "Zero accounts, zero analytics, zero audio uploads",
                        onClick = { showPrivacyDialog = true },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsNavRow(
                        icon = Icons.Rounded.Gavel,
                        title = "Open-Source Acknowledgements",
                        subtitle = "TinyASR (Apache-2.0), Silero VAD (MIT), AndroidX",
                        onClick = { showLicensesDialog = true },
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("TinyScribe v1.0", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Free · Offline-First · Open Architecture", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                }
            }
        }
    }

    if (showLanguageSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { showLanguageSheet = false }, sheetState = sheetState) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text("Default Language", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
                LazyColumn(modifier = Modifier.fillMaxWidth().height(360.dp)) {
                    items(TinyAsrCatalog.supportedLanguages, key = { it.code }) { lang ->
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
                                Text("${lang.nativeName} · ${lang.recommendedPackId}.tzf.gz", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (lang.code == settings.languageCode) {
                                Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            icon = { Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) },
            title = { Text("Your Voice Stays Yours") },
            text = {
                Text(
                    "TinyScribe requires no account, no subscription, and no API keys. " +
                        "All recordings and transcriptions are stored locally inside private app storage, and Android cloud Auto Backup is explicitly disabled (allowBackup=\"false\") so your voice data never leaves your device without your consent. " +
                        "The app requests INTERNET permission strictly when you manually tap Download in the Model Manager to fetch Apache-2.0 TinyASR model packs from Hugging Face. " +
                        "No analytics, trackers, or advertisements are included."
                )
            },
            confirmButton = { Button(onClick = { showPrivacyDialog = false }) { Text("Got it") } },
        )
    }

    if (showLicensesDialog) {
        AlertDialog(
            onDismissRequest = { showLicensesDialog = false },
            title = { Text("Open-Source Licences") },
            text = {
                Text(
                    "• TinyASR (dkaraush/tinyasr & TelegramMessenger/TinyASR) — Apache License 2.0\n" +
                        "• Silero VAD — MIT License\n" +
                        "• Jetpack Compose, Room, Navigation, DataStore — Apache License 2.0\n" +
                        "• OkHttp & Coil — Apache License 2.0\n" +
                        "• Google Fonts (Space Grotesk, Inter, JetBrains Mono) — SIL Open Font License 1.1"
                )
            },
            confirmButton = { Button(onClick = { showLicensesDialog = false }) { Text("Close") } },
        )
    }

    if (showNativeGuideDialog) {
        AlertDialog(
            onDismissRequest = { showNativeGuideDialog = false },
            title = { Text("TinyASR Native Bridge") },
            text = {
                Text(
                    "Status: ${if (TinyAsrNative.isAvailable) "libtinyasr_jni.so loaded" else "Not bundled in this APK"}.\n\n" +
                        "Audio Contract (include/tinyasr.h):\n" +
                        "• Sample rate: 16,000 Hz mono\n" +
                        "• Format: 32-bit float PCM [-1.0, 1.0]\n" +
                        "• Model format: quantized INT4 .tzf packs (~30–38 MiB compressed, ~46 MB RAM)\n\n" +
                        "When built with Rust + cargo-ndk (`cargo build --release --features c-api`) and placed under app/src/main/jniLibs/<abi>/libtinyasr_jni.so, TinyScribe automatically routes both Live Studio and Audio File transcription directly through TinyASR native inference."
                )
            },
            confirmButton = { Button(onClick = { showNativeGuideDialog = false }) { Text("Close") } },
        )
    }

    if (confirmClearModels) {
        AlertDialog(
            onDismissRequest = { confirmClearModels = false },
            title = { Text("Delete all downloaded models?") },
            text = { Text("You can re-download any language pack later from the Model Manager.") },
            confirmButton = {
                Button(onClick = {
                    confirmClearModels = false
                    onDeleteAllModels()
                }) { Text("Delete All") }
            },
            dismissButton = { TextButton(onClick = { confirmClearModels = false }) { Text("Cancel") } },
        )
    }

    if (confirmClearTranscripts) {
        AlertDialog(
            onDismissRequest = { confirmClearTranscripts = false },
            title = { Text("Delete all transcriptions?") },
            text = { Text("This permanently removes all saved notes from your local library.") },
            confirmButton = {
                Button(onClick = {
                    confirmClearTranscripts = false
                    onClearAllTranscriptions()
                }) { Text("Delete All") }
            },
            dismissButton = { TextButton(onClick = { confirmClearTranscripts = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp),
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) { content() }
        }
    }
}

@Composable
private fun SettingsNavRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
