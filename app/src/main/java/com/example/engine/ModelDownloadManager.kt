package com.example.engine

import android.content.Context
import android.os.StatFs
import com.example.audio.WavUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

sealed interface ModelInstallState {
    data object NotDownloaded : ModelInstallState
    data class Downloading(val progress: Float, val bytesRead: Long, val totalBytes: Long, val resumed: Boolean = false) : ModelInstallState
    data object Extracting : ModelInstallState
    data class Downloaded(val fileSizeBytes: Long, val filePath: String, val sha256Short: String) : ModelInstallState
    data class Failed(val message: String) : ModelInstallState
}

/**
 * Downloads, resumes (HTTP Range), unpacks (.gz -> .tzf/.bin/.tpar/.onnx), and checksums
 * TinyASR model packs from Hugging Face (TelegramMessenger/TinyASR) for offline reuse.
 */
class ModelDownloadManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val activeCalls = ConcurrentHashMap<String, Call>()

    val modelsDir: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    private val _states = MutableStateFlow<Map<String, ModelInstallState>>(emptyMap())
    val states: StateFlow<Map<String, ModelInstallState>> = _states.asStateFlow()

    init {
        refreshInstalledStates()
    }

    /** Final unpacked filename expected by TinyASR native loader (e.g. en-ru-uk.tzf). */
    fun unpackedFileName(spec: TinyAsrModelSpec): String =
        spec.fileName.removeSuffix(".gz")

    fun unpackedModelFile(spec: TinyAsrModelSpec): File = File(modelsDir, unpackedFileName(spec))
    fun compressedPartFile(spec: TinyAsrModelSpec): File = File(modelsDir, "${spec.fileName}.part")
    fun shaFile(spec: TinyAsrModelSpec): File = File(modelsDir, "${unpackedFileName(spec)}.sha256")

    fun refreshInstalledStates() {
        val map = TinyAsrCatalog.models.associate { spec ->
            val target = unpackedModelFile(spec)
            spec.id to if (target.exists() && target.length() > 1024L) {
                val sha = runCatching { shaFile(spec).readText().trim() }.getOrDefault("").take(12)
                ModelInstallState.Downloaded(target.length(), target.absolutePath, sha)
            } else {
                ModelInstallState.NotDownloaded
            }
        }
        _states.value = map
    }

    fun getDownloadedModelFileForLanguage(languageCode: String): File? {
        val spec = TinyAsrCatalog.findPackForLanguage(languageCode) ?: return null
        val file = unpackedModelFile(spec)
        return file.takeIf { it.exists() && it.length() > 1024L }
    }

    fun totalDownloadedBytes(): Long {
        return modelsDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".sha256") }
            ?.sumOf { it.length() } ?: 0L
    }

    fun availableStorageBytes(): Long {
        return runCatching {
            StatFs(context.filesDir.absolutePath).availableBytes
        }.getOrDefault(0L)
    }

    suspend fun downloadModel(spec: TinyAsrModelSpec) = withContext(Dispatchers.IO) {
        val requiredBytes = spec.approxSizeBytes * 3L + 20L * 1024 * 1024 // compressed + unpacked + buffer
        val freeBytes = availableStorageBytes()
        if (freeBytes in 1L until requiredBytes) {
            _states.update {
                it + (spec.id to ModelInstallState.Failed("Insufficient storage. Free at least ${(requiredBytes / (1024 * 1024))} MB for download & extraction."))
            }
            return@withContext
        }

        val partFile = compressedPartFile(spec)
        val existingBytes = if (partFile.exists()) partFile.length() else 0L
        val finalFile = unpackedModelFile(spec)

        _states.update {
            it + (spec.id to ModelInstallState.Downloading(0f, existingBytes, spec.approxSizeBytes, resumed = existingBytes > 0L))
        }

        val reqBuilder = Request.Builder()
            .url(spec.downloadUrl)
            .header("User-Agent", "TinyScribe-Android/1.0")
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val call = client.newCall(reqBuilder.build())
        activeCalls[spec.id] = call

        try {
            call.execute().use { response ->
                val isPartial = response.code == 206 && existingBytes > 0L
                if (!response.isSuccessful && response.code != 416) {
                    val reason = when (response.code) {
                        404 -> "Model pack not found at repository (HTTP 404)."
                        429 -> "Rate limited by Hugging Face. Please retry in a moment."
                        else -> "Download failed (HTTP ${response.code})."
                    }
                    _states.update { it + (spec.id to ModelInstallState.Failed(reason)) }
                    return@withContext
                }

                if (response.code != 416) {
                    val body = response.body ?: run {
                        _states.update { it + (spec.id to ModelInstallState.Failed("Empty response from server.")) }
                        return@withContext
                    }
                    val startOffset = if (isPartial) existingBytes else 0L
                    val remainingLength = body.contentLength().takeIf { it > 0 } ?: (spec.approxSizeBytes - startOffset).coerceAtLeast(1L)
                    val totalBytes = startOffset + remainingLength
                    var bytesRead = startOffset
                    var lastEmit = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile, isPartial).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                bytesRead += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmit > 120L || bytesRead >= totalBytes) {
                                    lastEmit = now
                                    val progress = (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    _states.update {
                                        it + (spec.id to ModelInstallState.Downloading(progress, bytesRead, totalBytes, resumed = isPartial))
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                }

                if (!partFile.exists() || partFile.length() < 1024L) {
                    partFile.delete()
                    _states.update { it + (spec.id to ModelInstallState.Failed("Downloaded file was unexpectedly small or corrupted.")) }
                    return@withContext
                }

                // Unpack .gz -> final model file
                _states.update { it + (spec.id to ModelInstallState.Extracting) }
                val extractTemp = File(modelsDir, "${unpackedFileName(spec)}.tmp")
                extractTemp.delete()
                try {
                    if (spec.fileName.endsWith(".gz")) {
                        extractGzip(partFile, extractTemp)
                    } else {
                        partFile.copyTo(extractTemp, overwrite = true)
                    }
                } catch (e: Exception) {
                    extractTemp.delete()
                    partFile.delete()
                    _states.update { it + (spec.id to ModelInstallState.Failed("Extraction failed (corrupted archive): ${e.message ?: "unknown"}")) }
                    return@withContext
                }

                if (finalFile.exists()) finalFile.delete()
                if (!extractTemp.renameTo(finalFile)) {
                    extractTemp.copyTo(finalFile, overwrite = true)
                    extractTemp.delete()
                }
                partFile.delete()

                val shaFull = WavUtils.computeSha256(finalFile)
                runCatching { shaFile(spec).writeText(shaFull) }

                _states.update {
                    it + (spec.id to ModelInstallState.Downloaded(finalFile.length(), finalFile.absolutePath, shaFull.take(12)))
                }
            }
        } catch (e: CancellationException) {
            // Keep .part file so user can resume interrupted downloads later!
            _states.update { it + (spec.id to ModelInstallState.NotDownloaded) }
            throw e
        } catch (e: Exception) {
            val msg = if (call.isCanceled()) {
                null
            } else {
                when {
                    e is java.net.UnknownHostException -> "No internet connection. Connect once to download for offline use."
                    e is java.net.SocketTimeoutException -> "Connection timed out. Tap Retry to resume where it paused."
                    else -> e.message ?: "Download failed."
                }
            }
            _states.update {
                it + (spec.id to if (msg == null) ModelInstallState.NotDownloaded else ModelInstallState.Failed(msg))
            }
        } finally {
            activeCalls.remove(spec.id)
        }
    }

    fun cancelDownload(specId: String, job: Job? = null) {
        activeCalls.remove(specId)?.cancel()
        job?.cancel()
        _states.update { it + (specId to ModelInstallState.NotDownloaded) }
    }

    fun deleteModel(spec: TinyAsrModelSpec): Boolean {
        activeCalls.remove(spec.id)?.cancel()
        val deleted = if (unpackedModelFile(spec).exists()) unpackedModelFile(spec).delete() else true
        compressedPartFile(spec).delete()
        shaFile(spec).delete()
        _states.update { it + (spec.id to ModelInstallState.NotDownloaded) }
        return deleted
    }

    fun deleteAllModels() {
        activeCalls.values.forEach { it.cancel() }
        activeCalls.clear()
        modelsDir.listFiles()?.forEach { it.delete() }
        refreshInstalledStates()
    }

    companion object {
        fun extractGzip(sourceGz: File, destFile: File) {
            GZIPInputStream(sourceGz.inputStream().buffered()).use { gzip ->
                FileOutputStream(destFile).buffered().use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = gzip.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
        }
    }
}
