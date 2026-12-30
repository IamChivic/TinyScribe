package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.StatFs
import com.example.engine.TinyAsrNative
import com.example.service.RecordingForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class RecordingSessionResult(
    val file: File,
    val durationMs: Long,
    val sizeBytes: Long,
    val sampleRate: Int,
)

sealed interface RecorderError {
    data object PermissionMissing : RecorderError
    data object InsufficientStorage : RecorderError
    data object MicrophoneUnavailable : RecorderError
    data object InterruptedBySystem : RecorderError
    data class WriteFailure(val detail: String) : RecorderError
}

/**
 * Records directly to 16 kHz mono PCM16 WAV — the native sample rate and channel layout
 * required by TinyASR (include/tinyasr.h).
 *
 * Fixes:
 * - True AudioRecord.stop() on pause (saves battery and clears Android mic indicator dot).
 * - Thread-safe AtomicLong byte counter + awaited IO job teardown before finalizing WAV header.
 * - Foreground service integration for long background sessions.
 */
class AudioRecorder(private val context: Context) {

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val fileLock = Any()
    private var audioRecord: AudioRecord? = null
    private var recordingFile: File? = null
    private var raf: RandomAccessFile? = null
    private var readJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null

    private val totalAudioBytes = AtomicLong(0L)
    private val isActiveSession = AtomicBoolean(false)
    private val isPausedAtomic = AtomicBoolean(false)

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _waveformHistory = MutableStateFlow<List<Float>>(emptyList())
    val waveformHistory: StateFlow<List<Float>> = _waveformHistory.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _error = MutableStateFlow<RecorderError?>(null)
    val error: StateFlow<RecorderError?> = _error.asStateFlow()

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            if (_isRecording.value && !_isPaused.value) {
                pause()
                _error.value = RecorderError.InterruptedBySystem
            }
        }
    }

    fun recordingsDir(): File = File(context.filesDir, "recordings").apply { mkdirs() }

    private fun hasMinimumStorage(): Boolean {
        return runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes > 10L * 1024 * 1024
        }.getOrDefault(true)
    }

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope): Boolean {
        if (isActiveSession.get()) return true
        _error.value = null

        if (!hasMinimumStorage()) {
            _error.value = RecorderError.InsufficientStorage
            return false
        }

        val sampleRate = TinyAsrNative.REQUIRED_SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) {
            _error.value = RecorderError.MicrophoneUnavailable
            return false
        }
        val bufferSize = maxOf(minBuf * 2, 4096)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
        } catch (_: SecurityException) {
            _error.value = RecorderError.PermissionMissing
            return false
        } catch (_: IllegalArgumentException) {
            _error.value = RecorderError.MicrophoneUnavailable
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            _error.value = RecorderError.MicrophoneUnavailable
            return false
        }

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(recordingsDir(), "recording_$stamp.wav")
        val randomAccessFile = try {
            RandomAccessFile(outFile, "rw").also {
                it.setLength(0)
                WavUtils.writeWavHeader(it, 0L, sampleRate, 1, 16)
            }
        } catch (e: Exception) {
            record.release()
            _error.value = RecorderError.WriteFailure(e.message ?: "Unable to create audio file")
            return false
        }

        requestFocus()
        synchronized(fileLock) {
            recordingFile = outFile
            raf = randomAccessFile
        }
        audioRecord = record
        totalAudioBytes.set(0L)
        _waveformHistory.value = emptyList()
        _elapsedMs.value = 0L
        isPausedAtomic.set(false)
        _isPaused.value = false
        isActiveSession.set(true)
        _isRecording.value = true

        try {
            record.startRecording()
        } catch (_: IllegalStateException) {
            releaseInternal()
            outFile.delete()
            _error.value = RecorderError.MicrophoneUnavailable
            return false
        }

        RecordingForegroundService.startOrUpdate(
            context = context,
            title = "Recording 16 kHz audio",
            subtitle = "Stored locally on this device",
            isPaused = false,
        )

        readJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(2048)
            var tickCounter = 0
            while (isActive && isActiveSession.get()) {
                if (isPausedAtomic.get()) {
                    _audioLevel.value = 0f
                    try {
                        Thread.sleep(60L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }
                val read = try {
                    record.read(buffer, 0, buffer.size)
                } catch (_: Exception) {
                    -1
                }
                if (read > 0 && !isPausedAtomic.get() && isActiveSession.get()) {
                    val bytesNow = synchronized(fileLock) {
                        val activeRaf = raf ?: return@synchronized -1L
                        try {
                            activeRaf.write(buffer, 0, read)
                            totalAudioBytes.addAndGet(read.toLong())
                        } catch (e: Exception) {
                            _error.value = RecorderError.WriteFailure(e.message ?: "Disk write error")
                            -1L
                        }
                    }
                    if (bytesNow < 0L) break

                    val level = WavUtils.calculateRmsLevel(buffer, read)
                    _audioLevel.value = level
                    tickCounter++
                    if (tickCounter % 2 == 0) {
                        val current = _waveformHistory.value
                        val next = if (current.size >= 72) current.drop(1) + level else current + level
                        _waveformHistory.value = next
                    }
                    _elapsedMs.value = WavUtils.durationMsFromPcmBytes(bytesNow, sampleRate, 1, 16)
                }
            }
        }

        return true
    }

    fun pause() {
        if (!isActiveSession.get() || isPausedAtomic.get()) return
        isPausedAtomic.set(true)
        _isPaused.value = true
        _audioLevel.value = 0f
        // Actually stop AudioRecord so the mic privacy dot turns off and battery is saved
        runCatching { audioRecord?.stop() }
        RecordingForegroundService.startOrUpdate(
            context = context,
            title = "Recording paused",
            subtitle = "Tap Resume to continue",
            isPaused = true,
        )
    }

    fun resume() {
        if (!isActiveSession.get() || !isPausedAtomic.get()) return
        _error.value = null
        try {
            audioRecord?.startRecording()
        } catch (_: IllegalStateException) {
            _error.value = RecorderError.MicrophoneUnavailable
            return
        }
        isPausedAtomic.set(false)
        _isPaused.value = false
        RecordingForegroundService.startOrUpdate(
            context = context,
            title = "Recording 16 kHz audio",
            subtitle = "Stored locally on this device",
            isPaused = false,
        )
    }

    /** Thread-safe suspend teardown ensuring the IO coroutine exits before rewriting the WAV header. */
    suspend fun stopAndJoin(): RecordingSessionResult? {
        if (!isActiveSession.getAndSet(false)) return null
        isPausedAtomic.set(false)
        _isRecording.value = false
        _isPaused.value = false
        _audioLevel.value = 0f

        val job = readJob
        readJob = null
        runCatching { audioRecord?.stop() }
        if (job != null) {
            job.cancel()
            withTimeoutOrNull(1500L) { job.join() }
        }

        return finalizeRecordingLocked()
    }

    /** Synchronous fallback for lifecycle `onCleared()`. */
    fun stop(): RecordingSessionResult? {
        return runBlocking { stopAndJoin() }
    }

    private fun finalizeRecordingLocked(): RecordingSessionResult? {
        val outFile: File?
        val bytesWritten: Long
        synchronized(fileLock) {
            outFile = recordingFile
            bytesWritten = totalAudioBytes.get()
            try {
                raf?.let {
                    WavUtils.writeWavHeader(it, bytesWritten, TinyAsrNative.REQUIRED_SAMPLE_RATE, 1, 16)
                    it.close()
                }
            } catch (_: Exception) {
            }
            raf = null
            recordingFile = null
        }

        releaseInternal()
        RecordingForegroundService.stop(context)

        val finalDuration = WavUtils.durationMsFromPcmBytes(bytesWritten, TinyAsrNative.REQUIRED_SAMPLE_RATE, 1, 16)
        return if (outFile != null && outFile.exists() && bytesWritten > 0L) {
            RecordingSessionResult(
                file = outFile,
                durationMs = finalDuration,
                sizeBytes = outFile.length(),
                sampleRate = TinyAsrNative.REQUIRED_SAMPLE_RATE,
            )
        } else {
            outFile?.delete()
            null
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun release() {
        if (isActiveSession.get()) {
            stop()
        } else {
            releaseInternal()
            RecordingForegroundService.stop(context)
        }
    }

    private fun releaseInternal() {
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        synchronized(fileLock) {
            runCatching { raf?.close() }
            raf = null
        }
        abandonFocus()
        isActiveSession.set(false)
        isPausedAtomic.set(false)
        _isRecording.value = false
        _isPaused.value = false
        _audioLevel.value = 0f
    }

    private fun requestFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = req
            audioManager?.requestAudioFocus(req)
        }
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
            focusRequest = null
        }
    }
}
