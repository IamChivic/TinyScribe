package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.engine.TinyAsrCatalog
import com.example.ui.TinyScribeViewModel
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LiveTranscriptionScreen
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.RecordAndImportScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.TinyScribeTheme
import kotlinx.coroutines.launch

object Routes {
    const val HOME = "home"
    const val LIVE = "live"
    const val IMPORT_STUDIO = "import_studio"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val MODELS = "models"
    const val EDITOR = "editor/{id}"
    fun editor(id: Long) = "editor/$id"
}

private data class NavTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

private val primaryTabs = listOf(
    NavTab(Routes.HOME, "Home", Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
    NavTab(Routes.LIVE, "Live", Icons.Rounded.GraphicEq, Icons.Outlined.GraphicEq, "nav_live"),
    NavTab(Routes.IMPORT_STUDIO, "Audio", Icons.Rounded.AudioFile, Icons.Outlined.AudioFile, "nav_audio"),
    NavTab(Routes.LIBRARY, "Library", Icons.Rounded.Folder, Icons.Outlined.Folder, "nav_library"),
    NavTab(Routes.SETTINGS, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings"),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as TinyScribeApp
        setContent {
            val vm: TinyScribeViewModel = viewModel(
                factory = TinyScribeViewModel.Factory(app.container)
            )
            val settings by vm.settings.collectAsStateWithLifecycle()
            TinyScribeTheme(themeMode = settings.themeMode) {
                TinyScribeRoot(vm = vm)
            }
        }
    }
}

@Composable
private fun TinyScribeRoot(vm: TinyScribeViewModel) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: Routes.HOME
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var studioInitialTab by remember { mutableIntStateOf(0) }

    val settings by vm.settings.collectAsStateWithLifecycle()
    val transcriptions by vm.transcriptions.collectAsStateWithLifecycle()
    val recordings by vm.recordings.collectAsStateWithLifecycle()
    val modelStates by vm.modelStates.collectAsStateWithLifecycle()
    val storageStats by vm.storageStats.collectAsStateWithLifecycle()
    val toastMsg by vm.toastMessage.collectAsStateWithLifecycle()

    val liveState by vm.liveState.collectAsStateWithLifecycle()
    val liveCommitted by vm.liveCommitted.collectAsStateWithLifecycle()
    val livePartial by vm.livePartial.collectAsStateWithLifecycle()
    val liveWaveform by vm.liveWaveform.collectAsStateWithLifecycle()
    val liveElapsed by vm.liveElapsedMs.collectAsStateWithLifecycle()
    val liveSilence by vm.liveSilence.collectAsStateWithLifecycle()
    val activeEngine by vm.activeEngine.collectAsStateWithLifecycle()
    val liveConfidence by vm.liveConfidence.collectAsStateWithLifecycle()
    val liveBufferedCount by vm.liveBufferedCount.collectAsStateWithLifecycle()

    val fileImportState by vm.fileImportState.collectAsStateWithLifecycle()
    val isRecording by vm.isRecording.collectAsStateWithLifecycle()
    val isRecordingPaused by vm.isRecordingPaused.collectAsStateWithLifecycle()
    val recorderWaveform by vm.recorderWaveform.collectAsStateWithLifecycle()
    val recorderElapsed by vm.recorderElapsedMs.collectAsStateWithLifecycle()
    val recorderError by vm.recorderError.collectAsStateWithLifecycle()

    val playingPath by vm.playingPath.collectAsStateWithLifecycle()
    val isPlaying by vm.isPlaying.collectAsStateWithLifecycle()
    val playbackPos by vm.playbackPositionMs.collectAsStateWithLifecycle()
    val playbackDur by vm.playbackDurationMs.collectAsStateWithLifecycle()

    val libraryQuery by vm.libraryQuery.collectAsStateWithLifecycle()
    val libraryFilter by vm.libraryFilter.collectAsStateWithLifecycle()
    val librarySort by vm.librarySort.collectAsStateWithLifecycle()

    LaunchedEffect(toastMsg) {
        val msg = toastMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.consumeMessage()
    }

    val currentLanguage = remember(settings.languageCode) {
        TinyAsrCatalog.findLanguage(settings.languageCode)
    }

    val showNavigationChrome = currentRoute in primaryTabs.map { it.route }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(Routes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (showNavigationChrome && !isExpanded) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        primaryTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (showNavigationChrome && isExpanded) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        primaryTabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    NavHost(navController = navController, startDestination = Routes.HOME) {
                        composable(Routes.HOME) {
                            HomeScreen(
                                recentTranscriptions = transcriptions,
                                currentLanguage = currentLanguage,
                                storageStats = storageStats,
                                isNativeBundled = vm.isTinyAsrNativeBundled,
                                onStartLive = { navigateTopLevel(Routes.LIVE) },
                                onImportAudio = {
                                    studioInitialTab = 0
                                    navigateTopLevel(Routes.IMPORT_STUDIO)
                                },
                                onRecordAudio = {
                                    studioInitialTab = 1
                                    navigateTopLevel(Routes.IMPORT_STUDIO)
                                },
                                onOpenLibrary = { navigateTopLevel(Routes.LIBRARY) },
                                onOpenModels = { navController.navigate(Routes.MODELS) },
                                onOpenTranscription = { id -> navController.navigate(Routes.editor(id)) },
                                onToggleFavorite = { vm.toggleFavorite(it) },
                            )
                        }

                        composable(Routes.LIVE) {
                            LiveTranscriptionScreen(
                                liveState = liveState,
                                committedText = liveCommitted,
                                partialText = livePartial,
                                waveformBars = liveWaveform,
                                elapsedMs = liveElapsed,
                                silenceDetected = liveSilence,
                                confidenceNote = liveConfidence,
                                activeEngine = activeEngine,
                                currentLanguage = currentLanguage,
                                bufferedCount = liveBufferedCount,
                                onStart = { vm.startLiveTranscription() },
                                onPause = { vm.pauseLiveTranscription() },
                                onResume = { vm.resumeLiveTranscription() },
                                onStop = { vm.stopLiveTranscription() },
                                onClear = { vm.clearLiveTranscription() },
                                onSave = {
                                    scope.launch {
                                        val savedId = vm.saveLiveTranscription()
                                        if (savedId != null) {
                                            navController.navigate(Routes.editor(savedId))
                                        }
                                    }
                                },
                                onEditText = { vm.updateLiveText(it) },
                                onEditModeChanged = { vm.setLiveEditModeLocked(it) },
                                onSelectLanguage = { vm.setLanguage(it) },
                            )
                        }

                        composable(Routes.IMPORT_STUDIO) {
                            RecordAndImportScreen(
                                initialTab = studioInitialTab,
                                fileImportState = fileImportState,
                                recordings = recordings,
                                isRecording = isRecording,
                                isRecordingPaused = isRecordingPaused,
                                recorderWaveform = recorderWaveform,
                                recorderElapsedMs = recorderElapsed,
                                recorderError = recorderError,
                                playingPath = playingPath,
                                isPlaying = isPlaying,
                                playbackPositionMs = playbackPos,
                                playbackDurationMs = playbackDur,
                                onSelectAudioUri = { vm.selectAudioUri(it) },
                                onStartFileTranscription = { vm.startFileTranscription() },
                                onCancelFileTranscription = { vm.cancelFileTranscription() },
                                onResetFileImport = { vm.resetFileImport() },
                                onOpenTranscription = { id -> navController.navigate(Routes.editor(id)) },
                                onStartRecording = { vm.startRecording() },
                                onPauseRecording = { vm.pauseRecording() },
                                onResumeRecording = { vm.resumeRecording() },
                                onStopAndSaveRecording = { vm.stopAndSaveRecording() },
                                onClearRecorderError = { vm.clearRecorderError() },
                                onPlayRecording = { vm.togglePlayRecording(it) },
                                onPlayUri = { vm.togglePlayUri(it) },
                                onSeekPlayback = { vm.seekPlayback(it) },
                                onTranscribeRecording = { rec ->
                                    vm.transcribeRecording(rec) { id ->
                                        navController.navigate(Routes.editor(id))
                                    }
                                },
                                onRenameRecording = { id, t -> vm.renameRecording(id, t) },
                                onDeleteRecording = { vm.deleteRecording(it) },
                            )
                        }

                        composable(Routes.LIBRARY) {
                            LibraryScreen(
                                transcriptions = transcriptions,
                                query = libraryQuery,
                                filter = libraryFilter,
                                sort = librarySort,
                                onQueryChange = { vm.setLibraryQuery(it) },
                                onFilterChange = { vm.setLibraryFilter(it) },
                                onSortChange = { vm.setLibrarySort(it) },
                                onOpenTranscription = { id -> navController.navigate(Routes.editor(id)) },
                                onToggleFavorite = { vm.toggleFavorite(it) },
                                onRename = { id, t -> vm.renameTranscription(id, t) },
                                onDelete = { vm.deleteTranscription(it) },
                                onExportLibraryZip = { vm.exportLibraryZip(it) },
                            )
                        }

                        composable(Routes.SETTINGS) {
                            SettingsScreen(
                                settings = settings,
                                storageStats = storageStats,
                                isNativeBundled = vm.isTinyAsrNativeBundled,
                                onOpenModels = { navController.navigate(Routes.MODELS) },
                                onSelectLanguage = { vm.setLanguage(it) },
                                onSelectTheme = { vm.setThemeMode(it) },
                                onToggleAutoSave = { vm.setAutoSave(it) },
                                onToggleOfflineOnly = { vm.setPreferOffline(it) },
                                onToggleKeepAudio = { vm.setKeepAudioCopy(it) },
                                onDeleteAllModels = { vm.deleteAllModels() },
                                onClearAllTranscriptions = { vm.clearAllTranscriptions() },
                                onExportLibraryZip = { vm.exportLibraryZip(it) },
                                onImportLibraryZip = { vm.importLibraryZip(it) },
                            )
                        }

                        composable(Routes.MODELS) {
                            ModelsScreen(
                                modelStates = modelStates,
                                availableStorageBytes = storageStats.freeDeviceBytes,
                                isNativeBundled = vm.isTinyAsrNativeBundled,
                                onDownload = { vm.downloadModel(it) },
                                onCancel = { vm.cancelModelDownload(it) },
                                onDelete = { vm.deleteModel(it) },
                                onBack = { navController.popBackStack() },
                            )
                        }

                        composable(
                            route = Routes.EDITOR,
                            arguments = listOf(navArgument("id") { type = NavType.LongType }),
                        ) { entry ->
                            val id = entry.arguments?.getLong("id") ?: -1L
                            val entityFlow = remember(id) { vm.observeTranscription(id) }
                            val entity by entityFlow.collectAsStateWithLifecycle(initialValue = null)
                            EditorScreen(
                                entity = entity,
                                autoSaveEnabled = settings.autoSaveEditor,
                                playingPath = playingPath,
                                isPlaying = isPlaying,
                                playbackPositionMs = playbackPos,
                                playbackDurationMs = playbackDur,
                                onPlayAudio = { vm.togglePlayRecording(it) },
                                onSeekAudio = { vm.seekPlayback(it) },
                                onSave = { vm.saveTranscriptionEdits(it) },
                                onToggleFavorite = { vm.toggleFavorite(it) },
                                onBack = { navController.popBackStack() },
                                onShowMessage = { vm.showMessage(it) },
                            )
                        }
                    }
                }
            }
        }
    }
}
