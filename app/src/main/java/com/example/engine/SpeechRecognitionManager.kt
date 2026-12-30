package com.example.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.audio.WavUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

enum class ActiveEngineKind(val title: String, val badge: String) {
    TINYASR_NATIVE("TinyASR Native (INT4)", "TINYASR"),
    ANDROID_ON_DEVICE("On-Device Speech Engine", "OFFLINE"),
}

sealed interface LiveSpeechState {
    data object Idle : LiveSpeechState
    data object Listening : LiveSpeechState
    data object Paused : LiveSpeechState
    data object Processing : LiveSpeechState
    data class Error(val message: String, val recoverable: Boolean = true) : LiveSpeechState
}

/**
 * Coordinates real-time microphone speech-to-text.
 *
 * Priority:
 * 1. TinyASR Native JNI streaming loop (AudioRecord 16 kHz mono -> FloatArray -> nativeStreamFeed).
 * 2. Android On-Device SpeechRecognizer (respecting preferOfflineOnly, dedicated restart token).
 */
class SpeechRecognitionManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val nativeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var speechRecognizer: SpeechRecognizer? = null
    private var nativeHandle: Long = 0L
    private var nativeStreamHandle: Long = 0L
    private var nativeAudioRecord: AudioRecord? = null
    private var nativeReadJob: Job? = null

    private var activeLanguageBcp47: String = "en-US"
    private var activeLanguageCode: String = "en"
    private var activeModelPath: String? = null
    private var preferOfflineOnly: Boolean = true

    private val isSessionActive = AtomicBoolean(false)
    private val isPausedFlag = AtomicBoolean(false)
    private val isEditLocked = AtomicBoolean(false)
    private val bufferedDuringEdit = StringBuilder()

    private var restartScheduled = false
    private val restartRunnable = Runnable {
        restartScheduled = false
        if (isSessionActive.get() && !isPausedFlag.get() && _activeEngine.value == ActiveEngineKind.ANDROID_ON_DEVICE) {
            beginAndroidListeningCycle()
        }
    }

    private val _state = MutableStateFlow<LiveSpeechState>(LiveSpeechState.Idle)
    val state: StateFlow<LiveSpeechState> = _state.asStateFlow()

    private val _committedText = MutableStateFlow("")
    val committedText: StateFlow<String> = _committedText.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _waveformBars = MutableStateFlow<List<Float>>(List(48) { 0.08f })
    val waveformBars: StateFlow<List<Float>> = _waveformBars.asStateFlow()

    private val _silenceDetected = MutableStateFlow(false)
    val silenceDetected: StateFlow<Boolean> = _silenceDetected.asStateFlow()

    private val _activeEngine = MutableStateFlow(ActiveEngineKind.ANDROID_ON_DEVICE)
    val activeEngine: StateFlow<ActiveEngineKind> = _activeEngine.asStateFlow()

    private val _lastConfidenceNote = MutableStateFlow<String?>(null)
    val lastConfidenceNote: StateFlow<String?> = _lastConfidenceNote.asStateFlow()

    private val _bufferedCount = MutableStateFlow(0)
    val bufferedCount: StateFlow<Int> = _bufferedCount.asStateFlow()

    fun resolveEngine(languageCode: String, downloadedModelFile: File?): ActiveEngineKind {
        activeLanguageCode = languageCode
        activeModelPath = downloadedModelFile?.takeIf { it.exists() && !it.name.endsWith(".gz") }?.absolutePath
        val engine = if (TinyAsrNative.isAvailable && activeModelPath != null) {
            ActiveEngineKind.TINYASR_NATIVE
        } else {
            ActiveEngineKind.ANDROID_ON_DEVICE
        }
        _activeEngine.value = engine
        return engine
    }

    fun setEditModeLocked(locked: Boolean) {
        isEditLocked.set(locked)
        if (!locked && bufferedDuringEdit.isNotEmpty()) {
            appendCommittedDirect(bufferedDuringEdit.toString())
            bufferedDuringEdit.setLength(0)
            _bufferedCount.value = 0
        }
    }

    fun start(
        language: SupportedLanguage,
        downloadedModelFile: File?,
        preferOffline: Boolean = true,
    ) {
        activeLanguageBcp47 = language.bcp47
        activeLanguageCode = language.code
        preferOfflineOnly = preferOffline
        val engine = resolveEngine(language.code, downloadedModelFile)
        isSessionActive.set(true)
        isPausedFlag.set(false)
        _silenceDetected.value = false
        _partialText.value = ""

        if (engine == ActiveEngineKind.TINYASR_NATIVE && activeModelPath != null) {
            startTinyAsrNativeStream(activeModelPath!!, language.code)
        } else {
            startAndroidRecognizer()
        }
    }

    private fun startAndroidRecognizer() {
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                _state.value = LiveSpeechState.Error(
                    "No on-device speech recognition service is installed on this phone. Install Google Speech Services or build TinyScribe with libtinyasr_jni.so.",
                    recoverable = false,
                )
                isSessionActive.set(false)
                return@post
            }
            ensureRecognizer()
            beginAndroidListeningCycle()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startTinyAsrNativeStream(modelPath: String, langCode: String) {
        _state.value = LiveSpeechState.Processing
        nativeReadJob?.cancel()
        nativeReadJob = nativeScope.launch {
            val handle = TinyAsrNative.nativeCreate(modelPath, 4)
            if (handle == 0L) {
                _state.value = LiveSpeechState.Error("Failed to load TinyASR model pack. Falling back to device speech engine.")
                _activeEngine.value = ActiveEngineKind.ANDROID_ON_DEVICE
                startAndroidRecognizer()
                return@launch
            }
            val stream = TinyAsrNative.nativeStreamCreate(handle, langCode)
            if (stream == 0L) {
                TinyAsrNative.nativeDestroy(handle)
                _state.value = LiveSpeechState.Error("Failed to start TinyASR stream session.")
                isSessionActive.set(false)
                return@launch
            }
            nativeHandle = handle
            nativeStreamHandle = stream

            val sampleRate = TinyAsrNative.REQUIRED_SAMPLE_RATE
            val minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf * 2, 4096),
                )
            } catch (_: SecurityException) {
                releaseNativeHandles()
                _state.value = LiveSpeechState.Error("Microphone permission is required.")
                isSessionActive.set(false)
                return@launch
            }
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                releaseNativeHandles()
                _state.value = LiveSpeechState.Error("Microphone unavailable for TinyASR streaming.")
                isSessionActive.set(false)
                return@launch
            }
            nativeAudioRecord = record
            record.startRecording()
            _state.value = LiveSpeechState.Listening

            val buf = ByteArray(3200) // 100 ms chunks at 16 kHz PCM16
            var silenceTicks = 0
            try {
                while (isActive && isSessionActive.get()) {
                    if (isPausedFlag.get()) {
                        _audioLevel.value = 0f
                        Thread.sleep(60L)
                        continue
                    }
                    val n = record.read(buf, 0, buf.size)
                    if (n > 0) {
                        val level = WavUtils.calculateRmsLevel(buf, n)
                        _audioLevel.value = level
                        val bars = _waveformBars.value
                        _waveformBars.value = if (bars.size >= 48) bars.drop(1) + level else bars + level

                        if (level < 0.08f) {
                            silenceTicks++
                            if (silenceTicks > 20) _silenceDetected.value = true
                        } else {
                            silenceTicks = 0
                            _silenceDetected.value = false
                        }

                        val floats = WavUtils.pcm16ToFloat32Normalized(buf, n)
                        val json = TinyAsrNative.nativeStreamFeed(stream, floats)
                        if (!json.isNullOrBlank()) {
                            applyNativeHypothesis(json)
                        }
                    }
                }
            } catch (_: InterruptedException) {
            } finally {
                val finalJson = runCatching { TinyAsrNative.nativeStreamFinish(stream) }.getOrNull()
                if (!finalJson.isNullOrBlank()) {
                    applyNativeHypothesis(finalJson, forceCommit = true)
                }
                releaseNativeHandles()
            }
        }
    }

    private fun applyNativeHypothesis(json: String, forceCommit: Boolean = false) {
        runCatching {
            val obj = JSONObject(json)
            val text = obj.optString("text", "").trim()
            val isFinal = forceCommit || obj.optBoolean("is_final", false)
            if (isFinal && text.isNotEmpty()) {
                appendCommittedOrBuffer(text)
                _partialText.value = ""
            } else if (text.isNotEmpty()) {
                _partialText.value = text
            }
        }.onFailure {
            val clean = json.trim()
            if (forceCommit && clean.isNotEmpty()) {
                appendCommittedOrBuffer(clean)
                _partialText.value = ""
            } else if (clean.isNotEmpty()) {
                _partialText.value = clean
            }
        }
    }

    private fun releaseNativeHandles() {
        runCatching { nativeAudioRecord?.stop() }
        runCatching { nativeAudioRecord?.release() }
        nativeAudioRecord = null
        if (nativeStreamHandle != 0L) {
            runCatching { TinyAsrNative.nativeStreamDestroy(nativeStreamHandle) }
            nativeStreamHandle = 0L
        }
        if (nativeHandle != 0L) {
            runCatching { TinyAsrNative.nativeDestroy(nativeHandle) }
            nativeHandle = 0L
        }
    }

    fun pause() {
        if (!isSessionActive.get()) return
        isPausedFlag.set(true)
        _audioLevel.value = 0f
        _state.value = LiveSpeechState.Paused
        if (_activeEngine.value == ActiveEngineKind.TINYASR_NATIVE) {
            runCatching { nativeAudioRecord?.stop() }
        } else {
            mainHandler.post {
                cancelPendingRestart()
                runCatching { speechRecognizer?.stopListening() }
                runCatching { speechRecognizer?.cancel() }
            }
        }
    }

    fun resume() {
        if (!isSessionActive.get()) return
        isPausedFlag.set(false)
        _silenceDetected.value = false
        if (_activeEngine.value == ActiveEngineKind.TINYASR_NATIVE) {
            runCatching { nativeAudioRecord?.startRecording() }
            _state.value = LiveSpeechState.Listening
        } else {
            mainHandler.post {
                ensureRecognizer()
                beginAndroidListeningCycle()
            }
        }
    }

    fun stop() {
        isSessionActive.set(false)
        isPausedFlag.set(false)
        val partial = _partialText.value.trim()
        if (partial.isNotEmpty()) {
            appendCommittedOrBuffer(partial)
            _partialText.value = ""
        }
        _audioLevel.value = 0f
        _state.value = LiveSpeechState.Idle
        nativeReadJob?.cancel()
        nativeReadJob = null
        mainHandler.post {
            cancelPendingRestart()
            runCatching { speechRecognizer?.stopListening() }
            runCatching { speechRecognizer?.cancel() }
        }
    }

    fun clearTranscript() {
        _committedText.value = ""
        _partialText.value = ""
        _lastConfidenceNote.value = null
        bufferedDuringEdit.setLength(0)
        _bufferedCount.value = 0
    }

    fun setTranscriptText(text: String) {
        _committedText.value = text
    }

    fun release() {
        stop()
        releaseNativeHandles()
        mainHandler.post {
            cancelPendingRestart()
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
    }

    private fun ensureRecognizer() {
        if (speechRecognizer != null) return
        val recognizer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        ) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer.setRecognitionListener(listener)
        speechRecognizer = recognizer
    }

    private fun beginAndroidListeningCycle() {
        if (!isSessionActive.get() || isPausedFlag.get()) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, activeLanguageBcp47)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, activeLanguageBcp47)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOfflineOnly)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        _state.value = LiveSpeechState.Listening
        try {
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            _state.value = LiveSpeechState.Error(
                "Unable to start microphone recognition: ${e.message ?: "service unavailable"}",
                recoverable = true,
            )
        }
    }

    private fun scheduleRestart(delayMs: Long = 220L) {
        if (!isSessionActive.get() || isPausedFlag.get() || restartScheduled) return
        restartScheduled = true
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun cancelPendingRestart() {
        restartScheduled = false
        mainHandler.removeCallbacks(restartRunnable)
    }

    private fun appendCommittedOrBuffer(segment: String) {
        val clean = segment.trim()
        if (clean.isEmpty()) return
        if (isEditLocked.get()) {
            if (bufferedDuringEdit.isNotEmpty()) bufferedDuringEdit.append(' ')
            bufferedDuringEdit.append(clean)
            _bufferedCount.value += 1
        } else {
            appendCommittedDirect(clean)
        }
    }

    private fun appendCommittedDirect(segment: String) {
        val clean = segment.trim()
        if (clean.isEmpty()) return
        val current = _committedText.value
        _committedText.value = if (current.isBlank()) clean else "$current $clean"
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (isSessionActive.get() && !isPausedFlag.get()) {
                _state.value = LiveSpeechState.Listening
            }
        }

        override fun onBeginningOfSpeech() {
            _silenceDetected.value = false
        }

        override fun onRmsChanged(rmsdB: Float) {
            val norm = ((rmsdB + 2f) / 12f).coerceIn(0.04f, 1f)
            _audioLevel.value = norm
            val bars = _waveformBars.value
            _waveformBars.value = if (bars.size >= 48) bars.drop(1) + norm else bars + norm
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (isSessionActive.get() && !isPausedFlag.get()) {
                _state.value = LiveSpeechState.Processing
            }
        }

        override fun onError(error: Int) {
            if (!isSessionActive.get() || isPausedFlag.get()) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    _silenceDetected.value = true
                    scheduleRestart(180L)
                }
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    isSessionActive.set(false)
                    _state.value = LiveSpeechState.Error("Microphone permission is required for live transcription.")
                }
                SpeechRecognizer.ERROR_AUDIO -> {
                    _state.value = LiveSpeechState.Error("Microphone input error. Another app may be using the mic.")
                    scheduleRestart(1200L)
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> scheduleRestart(500L)
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                    _state.value = LiveSpeechState.Error(
                        "Offline language pack unavailable on this device. Download the offline speech pack in Android Speech settings or use TinyASR native engine.",
                        recoverable = true,
                    )
                    isSessionActive.set(false)
                }
                else -> {
                    val codeMsg = when (error) {
                        SpeechRecognizer.ERROR_CLIENT -> "Recognition session interrupted."
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "Selected language is not supported by the device speech engine."
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Language pack is not downloaded yet on this device."
                        else -> "Speech recognition error (code $error)."
                    }
                    _state.value = LiveSpeechState.Error(codeMsg, recoverable = true)
                    if (error != SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED &&
                        error != SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                    ) {
                        scheduleRestart(800L)
                    } else {
                        isSessionActive.set(false)
                    }
                }
            }
        }

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val confidences = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
            val best = matches?.firstOrNull()?.trim().orEmpty()
            if (best.isNotEmpty()) {
                appendCommittedOrBuffer(best)
                _silenceDetected.value = false
                confidences?.firstOrNull()?.takeIf { it > 0f }?.let { score ->
                    _lastConfidenceNote.value = "Confidence ${(score * 100).toInt()}%"
                }
            }
            _partialText.value = ""
            if (isSessionActive.get() && !isPausedFlag.get()) {
                scheduleRestart(140L)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val partial = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            _partialText.value = partial
            if (partial.isNotEmpty()) _silenceDetected.value = false
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}
