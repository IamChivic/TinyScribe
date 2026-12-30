package com.example.engine

/**
 * JNI bridge for dkaraush/tinyasr (https://github.com/dkaraush/tinyasr).
 *
 * Audio contract from include/tinyasr.h:
 * - Mono 32-bit float PCM samples normalized to [-1.0f, 1.0f]
 * - Sample rate: 16,000 Hz
 * - Model format: quantized INT4 Zipformer/Zapformer packs (.tzf / .tzf.gz)
 *
 * License: Apache-2.0
 */
object TinyAsrNative {
    const val REQUIRED_SAMPLE_RATE = 16_000
    const val REQUIRED_CHANNELS = 1

    enum class EngineStatus {
        NATIVE_AVAILABLE,
        NATIVE_NOT_BUNDLED,
    }

    val status: EngineStatus by lazy {
        try {
            System.loadLibrary("tinyasr_jni")
            EngineStatus.NATIVE_AVAILABLE
        } catch (_: UnsatisfiedLinkError) {
            EngineStatus.NATIVE_NOT_BUNDLED
        } catch (_: SecurityException) {
            EngineStatus.NATIVE_NOT_BUNDLED
        }
    }

    val isAvailable: Boolean
        get() = status == EngineStatus.NATIVE_AVAILABLE

    /** Loads a decompressed .tzf model pack into memory (~46 MB RAM). Returns native handle or 0 on failure. */
    @JvmStatic
    external fun nativeCreate(modelPath: String, threads: Int): Long

    /** Frees a previously allocated TinyASR handle. */
    @JvmStatic
    external fun nativeDestroy(handle: Long)

    /** Runs full-context beam-search transcription on mono 16 kHz float32 PCM [-1, 1]. Returns JSON payload with text and optional word timestamps. */
    @JvmStatic
    external fun nativeTranscribe(handle: Long, samples: FloatArray, languageCode: String): String?

    /** Creates a streaming recognition session handle for live audio. */
    @JvmStatic
    external fun nativeStreamCreate(handle: Long, languageCode: String): Long

    /** Feeds a chunk of mono 16 kHz float32 PCM [-1, 1] into a live stream and returns current partial/final hypothesis. */
    @JvmStatic
    external fun nativeStreamFeed(streamHandle: Long, samples: FloatArray): String?

    /** Finalizes a live streaming session and returns the completed transcript. */
    @JvmStatic
    external fun nativeStreamFinish(streamHandle: Long): String?

    /** Destroys a streaming session handle. */
    @JvmStatic
    external fun nativeStreamDestroy(streamHandle: Long)

    /** Returns the TinyASR library version string compiled into libtinyasr_jni.so. */
    @JvmStatic
    external fun nativeVersion(): String
}
