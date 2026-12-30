package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.audio.AudioDecodeException
import com.example.audio.AudioDecoder
import com.example.audio.AudioFileMetadata
import com.example.audio.RecorderError
import com.example.data.RecordingEntity
import com.example.data.SourceTypes
import com.example.data.TranscriptionEntity
import com.example.data.UserSettings
import com.example.engine.ActiveEngineKind
import com.example.engine.FileTranscriptionResult
import com.example.engine.FileTranscriptionStage
import com.example.engine.LiveSpeechState
import com.example.engine.ModelInstallState
import com.example.engine.SupportedLanguage
import com.example.engine.TinyAsrCatalog
import com.example.engine.TinyAsrModelSpec
import com.example.engine.TinyAsrNative
import com.example.export.TranscriptExporter
import com.example.service.RecordingForegroundService
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class LibraryFilter(val label: String) {
    ALL("All"),
    FAVORITES("Favorites"),
    LIVE("Live"),
    FILE("Imported"),
    RECORDING("Recorded"),
}

enum class LibrarySort(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    TITLE("Title A–Z"),
    DURATION("Duration"),
}

sealed interface FileImportUiState {
    data object Idle : FileImportUiState
    data class Inspecting(val fileName: String) : FileImportUiState
    data class Ready(val uri: Uri, val metadata: AudioFileMetadata) : FileImportUiState
    data class Processing(
        val uri: Uri,
        val metadata: AudioFileMetadata,
        val stage: FileTranscriptionStage,
        val progress: Float,
    ) : FileImportUiState
    data class Completed(val uri: Uri, val result: FileTranscriptionResult, val savedId: Long?) : FileImportUiState
    data class Error(val message: String, val uri: Uri? = null) : FileImportUiState
}

data class StorageStats(
    val modelsBytes: Long = 0L,
    val recordingsBytes: Long = 0L,
    val freeDeviceBytes: Long = 0L,
    val downloadedModelCount: Int = 0,
    val recordingCount: Int = 0,
    val transcriptionCount: Int = 0,
)

class TinyScribeViewModel(private val container: AppContainer) : ViewModel() {

    val settings: StateFlow<UserSettings> = container.preferences.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    val transcriptions: StateFlow<List<TranscriptionEntity>> = container.repository.allTranscriptions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recordings: StateFlow<List<RecordingEntity>> = container.repository.allRecordings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val modelStates: StateFlow<Map<String, ModelInstallState>> = container.modelManager.states

    // Live Speech flows
    val liveState: StateFlow<LiveSpeechState> = container.speechManager.state
    val liveCommitted: StateFlow<String> = container.speechManager.committedText
    val livePartial: StateFlow<String> = container.speechManager.partialText
    val liveAudioLevel: StateFlow<Float> = container.speechManager.audioLevel
    val liveWaveform: StateFlow<List<Float>> = container.speechManager.waveformBars
    val liveSilence: StateFlow<Boolean> = container.speechManager.silenceDetected
    val activeEngine: StateFlow<ActiveEngineKind> = container.speechManager.activeEngine
    val liveConfidence: StateFlow<String?> = container.speechManager.lastConfidenceNote
    val liveBufferedCount: StateFlow<Int> = container.speechManager.bufferedCount

    private val _liveElapsedMs = MutableStateFlow(0L)
    val liveElapsedMs: StateFlow<Long> = _liveElapsedMs.asStateFlow()
    private var liveTimerJob: Job? = null

    // Recorder flows
    val isRecording: StateFlow<Boolean> = container.audioRecorder.isRecording
    val isRecordingPaused: StateFlow<Boolean> = container.audioRecorder.isPaused
    val recorderLevel: StateFlow<Float> = container.audioRecorder.audioLevel
    val recorderWaveform: StateFlow<List<Float>> = container.audioRecorder.waveformHistory
    val recorderElapsedMs: StateFlow<Long> = container.audioRecorder.elapsedMs
    val recorderError: StateFlow<RecorderError?> = container.audioRecorder.error

    // Playback flows
    val playingPath: StateFlow<String?> = container.playbackController.playingPath
    val isPlaying: StateFlow<Boolean> = container.playbackController.isPlaying
    val playbackPositionMs: StateFlow<Long> = container.playbackController.positionMs
    val playbackDurationMs: StateFlow<Long> = container.playbackController.durationMs

    // File Import state
    private val _fileImportState = MutableStateFlow<FileImportUiState>(FileImportUiState.Idle)
    val fileImportState: StateFlow<FileImportUiState> = _fileImportState.asStateFlow()
    private var fileTranscriptionJob: Job? = null

    // Active model download jobs
    private val downloadJobs = mutableMapOf<String, Job>()

    // Library filter & search
    private val _libraryQuery = MutableStateFlow("")
    val libraryQuery: StateFlow<String> = _libraryQuery.asStateFlow()

    private val _libraryFilter = MutableStateFlow(LibraryFilter.ALL)
    val libraryFilter: StateFlow<LibraryFilter> = _libraryFilter.asStateFlow()

    private val _librarySort = MutableStateFlow(LibrarySort.NEWEST)
    val librarySort: StateFlow<LibrarySort> = _librarySort.asStateFlow()

    // One-shot snackbar message
    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private val _storageStats = MutableStateFlow(StorageStats())
    val storageStats: StateFlow<StorageStats> = _storageStats.asStateFlow()

    val isTinyAsrNativeBundled: Boolean get() = TinyAsrNative.isAvailable

    init {
        refreshStorageStats()
        viewModelScope.launch {
            transcriptions.collect { list ->
                _storageStats.value = _storageStats.value.copy(transcriptionCount = list.size)
            }
        }
    }

    fun showMessage(msg: String) {
        _toastMessage.value = msg
    }

    fun consumeMessage() {
        _toastMessage.value = null
    }

    fun currentLanguage(): SupportedLanguage = TinyAsrCatalog.findLanguage(settings.value.languageCode)

    // --- Live Transcription ---
    fun startLiveTranscription() {
        val lang = currentLanguage()
        val modelFile = container.modelManager.getDownloadedModelFileForLanguage(lang.code)
        container.playbackController.stop()
        container.speechManager.start(lang, modelFile, preferOffline = settings.value.preferOfflineOnly)
        RecordingForegroundService.startOrUpdate(
            context = container.appContext,
            title = "Live transcription active",
            subtitle = "${lang.name} · processing on-device",
            isPaused = false,
        )
        startLiveTimer(reset = true)
    }

    fun pauseLiveTranscription() {
        container.speechManager.pause()
        RecordingForegroundService.startOrUpdate(
            context = container.appContext,
            title = "Live transcription paused",
            subtitle = "Tap Resume to continue",
            isPaused = true,
        )
        liveTimerJob?.cancel()
    }

    fun resumeLiveTranscription() {
        container.speechManager.resume()
        val lang = currentLanguage()
        RecordingForegroundService.startOrUpdate(
            context = container.appContext,
            title = "Live transcription active",
            subtitle = "${lang.name} · processing on-device",
            isPaused = false,
        )
        startLiveTimer(reset = false)
    }

    fun stopLiveTranscription() {
        container.speechManager.stop()
        RecordingForegroundService.stop(container.appContext)
        liveTimerJob?.cancel()
    }

    fun setLiveEditModeLocked(locked: Boolean) {
        container.speechManager.setEditModeLocked(locked)
    }

    fun clearLiveTranscription() {
        container.speechManager.clearTranscript()
        if (liveState.value is LiveSpeechState.Idle) {
            _liveElapsedMs.value = 0L
        }
    }

    fun updateLiveText(text: String) {
        container.speechManager.setTranscriptText(text)
    }

    suspend fun saveLiveTranscription(): Long? {
        stopLiveTranscription()
        val text = (liveCommitted.value + " " + livePartial.value).trim()
        if (text.isEmpty()) {
            showMessage("No transcribed text to save yet.")
            return null
        }
        val lang = currentLanguage()
        val stamp = SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date())
        val entity = TranscriptionEntity(
            title = "Live note · $stamp",
            body = text,
            languageCode = lang.code,
            languageName = lang.name,
            sourceType = SourceTypes.LIVE,
            engineName = activeEngine.value.title,
            durationMs = _liveElapsedMs.value,
            wordCount = TranscriptionEntity.countWords(text),
        )
        val id = container.repository.saveTranscription(entity)
        container.speechManager.clearTranscript()
        _liveElapsedMs.value = 0L
        refreshStorageStats()
        showMessage("Saved to Library.")
        return id
    }

    private fun startLiveTimer(reset: Boolean) {
        if (reset) _liveElapsedMs.value = 0L
        liveTimerJob?.cancel()
        liveTimerJob = viewModelScope.launch {
            while (isActive) {
                delay(200L)
                if (liveState.value is LiveSpeechState.Listening || liveState.value is LiveSpeechState.Processing) {
                    _liveElapsedMs.value += 200L
                }
            }
        }
    }

    // --- Audio Recording ---
    fun startRecording() {
        container.playbackController.stop()
        container.audioRecorder.start(viewModelScope)
    }

    fun pauseRecording() = container.audioRecorder.pause()
    fun resumeRecording() = container.audioRecorder.resume()

    fun stopAndSaveRecording() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                container.audioRecorder.stopAndJoin()
            } ?: run {
                showMessage("Recording was too short or empty.")
                return@launch
            }
            val stamp = SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date())
            container.repository.saveRecording(
                RecordingEntity(
                    title = "Recording · $stamp",
                    filePath = result.file.absolutePath,
                    durationMs = result.durationMs,
                    sampleRate = result.sampleRate,
                    sizeBytes = result.sizeBytes,
                )
            )
            refreshStorageStats()
            showMessage("Recording saved locally (16 kHz mono WAV).")
        }
    }

    fun clearRecorderError() = container.audioRecorder.clearError()

    fun renameRecording(id: Long, newTitle: String) {
        viewModelScope.launch { container.repository.renameRecording(id, newTitle) }
    }

    fun deleteRecording(recording: RecordingEntity) {
        if (playingPath.value == recording.filePath) container.playbackController.stop()
        viewModelScope.launch {
            container.repository.deleteRecording(recording)
            refreshStorageStats()
            showMessage("Recording deleted.")
        }
    }

    fun transcribeRecording(recording: RecordingEntity, onOpenEditor: (Long) -> Unit) {
        val file = File(recording.filePath)
        if (!file.exists()) {
            showMessage("Recording file is missing on disk.")
            return
        }
        fileTranscriptionJob?.cancel()
        fileTranscriptionJob = viewModelScope.launch {
            val lang = currentLanguage()
            val modelFile = container.modelManager.getDownloadedModelFileForLanguage(lang.code)
            val meta = runCatching { AudioDecoder.inspectFile(file) }.getOrElse {
                showMessage("Could not read recording: ${it.message}")
                return@launch
            }
            val uri = Uri.fromFile(file)
            _fileImportState.value = FileImportUiState.Processing(uri, meta, FileTranscriptionStage.Decoding, 0f)
            try {
                val res = container.fileTranscriber.transcribeLocalRecording(
                    file = file,
                    language = lang,
                    downloadedModelFile = modelFile,
                    preferOfflineOnly = settings.value.preferOfflineOnly,
                ) { stage, prog ->
                    _fileImportState.value = FileImportUiState.Processing(uri, meta, stage, prog)
                }
                val savedId = if (res.text.isNotBlank()) {
                    val keepAudio = settings.value.keepLocalAudioCopy
                    val id = container.repository.saveTranscription(
                        TranscriptionEntity(
                            title = recording.title,
                            body = res.text,
                            languageCode = lang.code,
                            languageName = lang.name,
                            sourceType = SourceTypes.RECORDING,
                            engineName = res.engineUsed,
                            audioPath = if (keepAudio) recording.filePath else null,
                            durationMs = res.metadata.durationMs,
                            segmentsJson = TranscriptionEntity.encodeSegments(res.segments),
                        )
                    )
                    if (keepAudio) {
                        container.repository.markRecordingTranscribed(recording.id, id)
                    } else {
                        if (playingPath.value == recording.filePath) container.playbackController.stop()
                        container.repository.deleteRecording(recording)
                        withContext(Dispatchers.IO) { file.delete() }
                    }
                    refreshStorageStats()
                    id
                } else null
                _fileImportState.value = FileImportUiState.Completed(uri, res, savedId)
                if (savedId != null) {
                    onOpenEditor(savedId)
                } else if (res.notice != null) {
                    showMessage(res.notice)
                }
            } catch (_: CancellationException) {
                _fileImportState.value = FileImportUiState.Ready(uri, meta)
            } catch (e: Exception) {
                _fileImportState.value = FileImportUiState.Error(e.message ?: "Transcription failed.", uri)
            }
        }
    }

    // --- File Import & Transcription ---
    fun selectAudioUri(uri: Uri) {
        fileTranscriptionJob?.cancel()
        container.playbackController.stop()
        _fileImportState.value = FileImportUiState.Inspecting("audio file")
        viewModelScope.launch {
            try {
                val meta = AudioDecoder.inspectUri(container.appContext, uri)
                _fileImportState.value = FileImportUiState.Ready(uri, meta)
            } catch (e: AudioDecodeException) {
                _fileImportState.value = FileImportUiState.Error(e.message ?: "Unsupported or corrupted audio file.", uri)
            } catch (e: Exception) {
                _fileImportState.value = FileImportUiState.Error("Could not open selected audio file: ${e.message ?: "unknown error"}", uri)
            }
        }
    }

    fun startFileTranscription() {
        val current = _fileImportState.value
        val (uri, meta) = when (current) {
            is FileImportUiState.Ready -> current.uri to current.metadata
            is FileImportUiState.Completed -> current.uri to current.result.metadata
            else -> return
        }
        fileTranscriptionJob?.cancel()
        fileTranscriptionJob = viewModelScope.launch {
            val lang = currentLanguage()
            val modelFile = container.modelManager.getDownloadedModelFileForLanguage(lang.code)
            _fileImportState.value = FileImportUiState.Processing(uri, meta, FileTranscriptionStage.Decoding, 0f)
            try {
                val result = container.fileTranscriber.transcribeUri(
                    uri = uri,
                    language = lang,
                    downloadedModelFile = modelFile,
                    preferOfflineOnly = settings.value.preferOfflineOnly,
                ) { stage, progress ->
                    _fileImportState.value = FileImportUiState.Processing(uri, meta, stage, progress)
                }
                val savedId = if (result.text.isNotBlank()) {
                    val id = container.repository.saveTranscription(
                        TranscriptionEntity(
                            title = meta.displayName.substringBeforeLast('.').ifBlank { meta.displayName },
                            body = result.text,
                            languageCode = lang.code,
                            languageName = lang.name,
                            sourceType = SourceTypes.FILE,
                            engineName = result.engineUsed,
                            durationMs = result.metadata.durationMs,
                            segmentsJson = TranscriptionEntity.encodeSegments(result.segments),
                        )
                    )
                    refreshStorageStats()
                    id
                } else null
                _fileImportState.value = FileImportUiState.Completed(uri, result, savedId)
            } catch (_: CancellationException) {
                _fileImportState.value = FileImportUiState.Ready(uri, meta)
                showMessage("Transcription cancelled.")
            } catch (e: AudioDecodeException) {
                _fileImportState.value = FileImportUiState.Error(e.message ?: "Audio decoding error.", uri)
            } catch (e: Exception) {
                _fileImportState.value = FileImportUiState.Error(e.message ?: "Transcription failed.", uri)
            }
        }
    }

    fun cancelFileTranscription() {
        fileTranscriptionJob?.cancel()
        fileTranscriptionJob = null
    }

    fun resetFileImport() {
        fileTranscriptionJob?.cancel()
        container.playbackController.stop()
        _fileImportState.value = FileImportUiState.Idle
    }

    // --- Playback ---
    fun togglePlayRecording(file: File) = container.playbackController.togglePlayFile(file, viewModelScope)
    fun togglePlayUri(uri: Uri) = container.playbackController.togglePlayUri(uri, viewModelScope)
    fun seekPlayback(ms: Long) = container.playbackController.seekTo(ms)
    fun stopPlayback() = container.playbackController.stop()

    // --- Library & Editor ---
    fun setLibraryQuery(query: String) { _libraryQuery.value = query }
    fun setLibraryFilter(filter: LibraryFilter) { _libraryFilter.value = filter }
    fun setLibrarySort(sort: LibrarySort) { _librarySort.value = sort }

    fun observeTranscription(id: Long) = container.repository.observeTranscription(id)

    fun saveTranscriptionEdits(entity: TranscriptionEntity) {
        viewModelScope.launch { container.repository.updateTranscription(entity) }
    }

    fun toggleFavorite(entity: TranscriptionEntity) {
        viewModelScope.launch { container.repository.toggleFavorite(entity.id, entity.isFavorite) }
    }

    fun renameTranscription(id: Long, title: String) {
        viewModelScope.launch { container.repository.renameTranscription(id, title) }
    }

    fun deleteTranscription(id: Long) {
        viewModelScope.launch {
            container.repository.deleteTranscription(id)
            refreshStorageStats()
            showMessage("Transcription deleted.")
        }
    }

    fun clearAllTranscriptions() {
        viewModelScope.launch {
            container.repository.clearAllTranscriptions()
            refreshStorageStats()
            showMessage("All transcriptions cleared.")
        }
    }

    // --- Backup & Restore ---
    fun exportLibraryZip(uri: Uri) {
        val snapshot = transcriptions.value
        if (snapshot.isEmpty()) {
            showMessage("No transcriptions to export yet.")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    container.appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        TranscriptExporter.writeLibraryZip(out, snapshot)
                    } ?: error("Unable to open backup destination.")
                }
            }
            if (result.isSuccess) {
                showMessage("Exported ${snapshot.size} transcription(s) to ZIP backup.")
            } else {
                showMessage("Backup failed: ${result.exceptionOrNull()?.message ?: "unknown error"}")
            }
        }
    }

    fun importLibraryZip(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    container.appContext.contentResolver.openInputStream(uri)?.use { ins ->
                        TranscriptExporter.readLibraryZip(ins)
                    } ?: error("Unable to read backup archive.")
                }
            }
            result.onSuccess { items ->
                if (items.isEmpty()) {
                    showMessage("Backup archive contained no transcriptions.")
                    return@onSuccess
                }
                items.forEach { entity ->
                    container.repository.saveTranscription(entity)
                }
                refreshStorageStats()
                showMessage("Restored ${items.size} transcription(s) locally.")
            }.onFailure { err ->
                showMessage("Restore failed: ${err.message ?: "invalid archive"}")
            }
        }
    }

    // --- Models ---
    fun downloadModel(spec: TinyAsrModelSpec) {
        if (downloadJobs[spec.id]?.isActive == true) return
        val job = viewModelScope.launch {
            try {
                container.modelManager.downloadModel(spec)
                refreshStorageStats()
            } finally {
                downloadJobs.remove(spec.id)
            }
        }
        downloadJobs[spec.id] = job
    }

    fun cancelModelDownload(spec: TinyAsrModelSpec) {
        container.modelManager.cancelDownload(spec.id, downloadJobs.remove(spec.id))
    }

    fun deleteModel(spec: TinyAsrModelSpec) {
        container.modelManager.deleteModel(spec)
        refreshStorageStats()
        showMessage("Deleted ${spec.displayName}.")
    }

    fun deleteAllModels() {
        container.modelManager.deleteAllModels()
        refreshStorageStats()
        showMessage("All downloaded models removed.")
    }

    // --- Settings ---
    fun setLanguage(code: String) {
        viewModelScope.launch {
            container.preferences.setLanguageCode(code)
            val model = container.modelManager.getDownloadedModelFileForLanguage(code)
            container.speechManager.resolveEngine(code, model)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { container.preferences.setThemeMode(mode) }
    }

    fun setAutoSave(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setAutoSave(enabled) }
    }

    fun setPreferOffline(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setPreferOfflineOnly(enabled) }
    }

    fun setKeepAudioCopy(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setKeepLocalAudioCopy(enabled) }
    }

    fun refreshStorageStats() {
        viewModelScope.launch {
            val modelsBytes = container.modelManager.totalDownloadedBytes()
            val recs = container.audioRecorder.recordingsDir().listFiles()?.filter { it.isFile } ?: emptyList()
            val recBytes = recs.sumOf { it.length() }
            val downloadedCount = container.modelManager.states.value.values.count { it is ModelInstallState.Downloaded }
            _storageStats.value = StorageStats(
                modelsBytes = modelsBytes,
                recordingsBytes = recBytes,
                freeDeviceBytes = container.modelManager.availableStorageBytes(),
                downloadedModelCount = downloadedCount,
                recordingCount = recs.size,
                transcriptionCount = transcriptions.value.size,
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        container.speechManager.release()
        container.audioRecorder.release()
        container.playbackController.stop()
        fileTranscriptionJob?.cancel()
    }

    class Factory(
        private val container: AppContainer,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return TinyScribeViewModel(container) as T
        }
    }
}
