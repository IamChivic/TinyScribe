package com.example.engine

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.audio.AudioDecodeException
import com.example.audio.AudioDecoder
import com.example.audio.AudioFileMetadata
import com.example.audio.WavUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TranscriptSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

data class FileTranscriptionResult(
    val metadata: AudioFileMetadata,
    val text: String,
    val waveformPeaks: List<Float>,
    val segments: List<TranscriptSegment>, // Populated strictly when engine emits real timestamps
    val engineUsed: String,
    val notice: String? = null,
)

sealed interface FileTranscriptionStage {
    data object Decoding : FileTranscriptionStage
    data object Transcribing : FileTranscriptionStage
}

/**
 * Memory-safe, chunked audio file transcriber (placed in proper com.example.engine package).
 *
 * - TinyASR Native path streams 20-second PCM16 windows converted on the fly to float32 [-1, 1],
 *   preventing OOM on long recordings.
 * - Android 13+ on-device fallback splits files into ~25-second chunks fed via structured coroutine
 *   pipe so multi-minute recordings don't cut off after the first utterance timeout.
 */
class AudioFileTranscriber(private val context: Context) {

    companion object {
        // 16,000 samples/sec * 2 bytes/sample = 32,000 bytes/sec
        private const val BYTES_PER_SEC_16K = 32_000L
        private const val NATIVE_CHUNK_BYTES = (BYTES_PER_SEC_16K * 20).toInt() // 20 s per window
        private const val ANDROID_PIPE_CHUNK_BYTES = (BYTES_PER_SEC_16K * 25).toInt() // 25 s per window
    }

    suspend fun transcribeUri(
        uri: Uri,
        language: SupportedLanguage,
        downloadedModelFile: File?,
        preferOfflineOnly: Boolean = true,
        onStage: (FileTranscriptionStage, Float) -> Unit,
    ): FileTranscriptionResult {
        onStage(FileTranscriptionStage.Decoding, 0f)
        val decoded = AudioDecoder.decodeToMono16kPcm(context, uri) { progress ->
            onStage(FileTranscriptionStage.Decoding, progress)
        }
        return try {
            onStage(FileTranscriptionStage.Transcribing, 0.04f)
            runRecognitionOnPcm(
                pcmFile = decoded.pcm16Mono16kFile,
                metadata = decoded.metadata,
                waveform = decoded.waveformPeaks,
                language = language,
                downloadedModelFile = downloadedModelFile,
                preferOfflineOnly = preferOfflineOnly,
                onProgress = { onStage(FileTranscriptionStage.Transcribing, it) },
            )
        } finally {
            decoded.pcm16Mono16kFile.delete()
        }
    }

    suspend fun transcribeLocalRecording(
        file: File,
        language: SupportedLanguage,
        downloadedModelFile: File?,
        preferOfflineOnly: Boolean = true,
        onStage: (FileTranscriptionStage, Float) -> Unit,
    ): FileTranscriptionResult = transcribeUri(
        uri = Uri.fromFile(file),
        language = language,
        downloadedModelFile = downloadedModelFile,
        preferOfflineOnly = preferOfflineOnly,
        onStage = onStage,
    )

    private suspend fun runRecognitionOnPcm(
        pcmFile: File,
        metadata: AudioFileMetadata,
        waveform: List<Float>,
        language: SupportedLanguage,
        downloadedModelFile: File?,
        preferOfflineOnly: Boolean,
        onProgress: (Float) -> Unit,
    ): FileTranscriptionResult {
        // Path 1: TinyASR native library (chunked streaming -> constant low memory)
        if (TinyAsrNative.isAvailable && downloadedModelFile != null && downloadedModelFile.exists()) {
            return transcribeWithTinyAsrChunked(pcmFile, metadata, waveform, language, downloadedModelFile, onProgress)
        }

        // Path 2: Android 13+ (API 33+) On-Device SpeechRecognizer fed in 25 s chunks
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SpeechRecognizer.isRecognitionAvailable(context)
        ) {
            val totalBytes = pcmFile.length().coerceAtLeast(1L)
            val collected = StringBuilder()
            var offset = 0L

            RandomAccessFile(pcmFile, "r").use { raf ->
                while (offset < totalBytes) {
                    currentCoroutineContext().ensureActive()
                    val chunkLen = minOf(ANDROID_PIPE_CHUNK_BYTES.toLong(), totalBytes - offset).toInt()
                    val chunkBytes = ByteArray(chunkLen)
                    raf.seek(offset)
                    val read = raf.read(chunkBytes)
                    if (read <= 0) break

                    val chunkText = feedChunkToAndroidRecognizerApi33(
                        chunkBytes = if (read == chunkBytes.size) chunkBytes else chunkBytes.copyOf(read),
                        language = language,
                        preferOfflineOnly = preferOfflineOnly,
                    )
                    if (chunkText.isNotBlank()) {
                        if (collected.isNotEmpty()) collected.append(' ')
                        collected.append(chunkText.trim())
                    }
                    offset += read
                    onProgress((offset.toFloat() / totalBytes.toFloat()).coerceIn(0.05f, 0.99f))
                }
            }
            onProgress(1f)
            val finalText = collected.toString().trim()
            return FileTranscriptionResult(
                metadata = metadata,
                text = finalText,
                waveformPeaks = waveform,
                segments = emptyList(), // Android SpeechRecognizer does not supply timestamps
                engineUsed = "Android On-Device Speech Engine",
                notice = if (finalText.isBlank()) {
                    "No speech was detected in this audio file."
                } else {
                    "Transcribed on-device in 25 s windows. Word-level SRT/VTT timestamps require the compiled TinyASR native library."
                },
            )
        }

        onProgress(1f)
        return FileTranscriptionResult(
            metadata = metadata,
            text = "",
            waveformPeaks = waveform,
            segments = emptyList(),
            engineUsed = "Decoder Only (Native TinyASR not bundled)",
            notice = "Audio decoded cleanly to 16 kHz mono PCM (${formatDuration(metadata.durationMs)}). " +
                "Direct file-to-text requires either Android 13+ (on-device audio pipe) or compiling libtinyasr_jni.so into the APK. " +
                "See Settings → Engine Integration Status for build steps.",
        )
    }

    private suspend fun transcribeWithTinyAsrChunked(
        pcmFile: File,
        metadata: AudioFileMetadata,
        waveform: List<Float>,
        language: SupportedLanguage,
        modelFile: File,
        onProgress: (Float) -> Unit,
    ): FileTranscriptionResult = withContext(Dispatchers.Default) {
        val handle = TinyAsrNative.nativeCreate(modelFile.absolutePath, 4)
        if (handle == 0L) {
            throw AudioDecodeException.CorruptedFile("Failed to load TinyASR model pack into memory.")
        }
        val totalBytes = pcmFile.length().coerceAtLeast(1L)
        val combinedText = StringBuilder()
        val combinedSegments = mutableListOf<TranscriptSegment>()
        var offsetBytes = 0L

        try {
            pcmFile.inputStream().buffered().use { ins ->
                val buffer = ByteArray(NATIVE_CHUNK_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = readChunkFully(ins, buffer)
                    if (read <= 0) break

                    val chunkOffsetMs = (offsetBytes * 1000L) / BYTES_PER_SEC_16K
                    val floats = WavUtils.pcm16ToFloat32Normalized(buffer, read)
                    val json = TinyAsrNative.nativeTranscribe(handle, floats, language.code)
                    if (!json.isNullOrBlank()) {
                        val (chunkText, chunkSegs) = parseTinyAsrResult(json)
                        if (chunkText.isNotBlank()) {
                            if (combinedText.isNotEmpty()) combinedText.append(' ')
                            combinedText.append(chunkText)
                        }
                        chunkSegs.forEach { seg ->
                            combinedSegments.add(
                                seg.copy(
                                    startMs = seg.startMs + chunkOffsetMs,
                                    endMs = seg.endMs + chunkOffsetMs,
                                )
                            )
                        }
                    }
                    offsetBytes += read
                    onProgress((offsetBytes.toFloat() / totalBytes.toFloat()).coerceIn(0.05f, 1f))
                }
            }
            onProgress(1f)
            FileTranscriptionResult(
                metadata = metadata,
                text = combinedText.toString().trim(),
                waveformPeaks = waveform,
                segments = combinedSegments,
                engineUsed = "TinyASR Native (INT4)",
            )
        } finally {
            TinyAsrNative.nativeDestroy(handle)
        }
    }

    private fun readChunkFully(ins: java.io.InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = ins.read(buf, total, buf.size - total)
            if (n < 0) break
            total += n
        }
        return total - (total % 2) // Ensure even PCM16 sample alignment
    }

    private suspend fun feedChunkToAndroidRecognizerApi33(
        chunkBytes: ByteArray,
        language: SupportedLanguage,
        preferOfflineOnly: Boolean,
    ): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return ""
        return withTimeoutOrNull(45_000L) {
            val pipe = ParcelFileDescriptor.createPipe()
            val readEnd = pipe[0]
            val writeEnd = pipe[1]
            val handler = Handler(Looper.getMainLooper())
            val writerJob = kotlinx.coroutines.CoroutineScope(Dispatchers.IO)

            suspendCancellableCoroutine<String> { cont ->
                var recognizer: SpeechRecognizer? = null
                var writeCoroutine: kotlinx.coroutines.Job? = null

                fun cleanupPipeAndRecognizer() {
                    writeCoroutine?.cancel()
                    runCatching { writeEnd.close() }
                    runCatching { readEnd.close() }
                    handler.post {
                        runCatching { recognizer?.cancel() }
                        runCatching { recognizer?.destroy() }
                        recognizer = null
                    }
                }

                handler.post {
                    try {
                        recognizer = if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                        } else {
                            SpeechRecognizer.createSpeechRecognizer(context)
                        }
                        val collected = StringBuilder()
                        recognizer?.setRecognitionListener(object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) {
                                writeCoroutine = writerJob.launch {
                                    try {
                                        FileOutputStream(writeEnd.fileDescriptor).use { out ->
                                            var pos = 0
                                            while (pos < chunkBytes.size) {
                                                ensureActive()
                                                val count = minOf(4096, chunkBytes.size - pos)
                                                out.write(chunkBytes, pos, count)
                                                pos += count
                                            }
                                            out.flush()
                                        }
                                    } catch (_: Exception) {
                                    } finally {
                                        runCatching { writeEnd.close() }
                                    }
                                }
                            }

                            override fun onBeginningOfSpeech() = Unit
                            override fun onRmsChanged(rmsdB: Float) = Unit
                            override fun onBufferReceived(buffer: ByteArray?) = Unit
                            override fun onEndOfSpeech() = Unit

                            override fun onError(error: Int) {
                                cleanupPipeAndRecognizer()
                                if (cont.isActive) {
                                    if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                                    ) {
                                        cont.resume(collected.toString().trim())
                                    } else {
                                        cont.resumeWithException(
                                            IllegalStateException("On-device recognizer stopped with error code $error.")
                                        )
                                    }
                                }
                            }

                            override fun onResults(results: Bundle?) {
                                val best = results
                                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                    .orEmpty()
                                if (best.isNotBlank()) {
                                    if (collected.isNotEmpty()) collected.append(' ')
                                    collected.append(best.trim())
                                }
                                cleanupPipeAndRecognizer()
                                if (cont.isActive) cont.resume(collected.toString().trim())
                            }

                            override fun onPartialResults(partialResults: Bundle?) = Unit
                            override fun onEvent(eventType: Int, params: Bundle?) = Unit
                        })

                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.bcp47)
                            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOfflineOnly)
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readEnd)
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, TinyAsrNative.REQUIRED_SAMPLE_RATE)
                        }
                        recognizer?.startListening(intent)
                    } catch (e: Exception) {
                        cleanupPipeAndRecognizer()
                        if (cont.isActive) cont.resumeWithException(e)
                    }
                }

                cont.invokeOnCancellation {
                    cleanupPipeAndRecognizer()
                }
            }
        } ?: ""
    }

    private fun parseTinyAsrResult(json: String): Pair<String, List<TranscriptSegment>> {
        return runCatching {
            val obj = JSONObject(json)
            val text = obj.optString("text", "").trim()
            val segments = mutableListOf<TranscriptSegment>()
            val arr = obj.optJSONArray("segments")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val startMs = item.optLong("start_ms", -1L)
                    val endMs = item.optLong("end_ms", -1L)
                    val segText = item.optString("text", "").trim()
                    if (startMs >= 0 && endMs >= startMs && segText.isNotEmpty()) {
                        segments.add(TranscriptSegment(startMs, endMs, segText))
                    }
                }
            }
            text to segments
        }.getOrElse { json.trim() to emptyList() }
    }

    private fun formatDuration(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        return "%d:%02d".format(sec / 60L, sec % 60L)
    }
}
