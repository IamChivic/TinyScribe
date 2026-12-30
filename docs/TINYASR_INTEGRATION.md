# TinyASR Integration & Architecture Notes

## Repository Inspection Summary
- **Source**: https://github.com/dkaraush/tinyasr
- **Models**: https://huggingface.co/TelegramMessenger/TinyASR
- **Architecture**: Quantized INT4 Zipformer2/Zapformer encoders with RNN-T and TDT (Token-Duration Transducer) decoders.
- **Footprint**: ~30–38 MiB compressed `.tzf.gz` per language pack, ~46–54 MB RAM per loaded model.
- **Audio Contract (`include/tinyasr.h`)**:
  - Sample rate: `16,000 Hz`
  - Channels: `1` (mono)
  - Format: 32-bit float PCM normalized to `[-1.0f, 1.0f]`
- **Companion Models**:
  - `tinylid.bin.gz` (~4 MiB) — 78-language spoken language identification
  - `tinypar.tpar.gz` (~700 KB) — paragraph and line-break segmentation
  - `silero_vad.onnx.gz` (~2 MiB) — Voice Activity Detection (MIT License)

## Licensing & Redistribution
- **TinyASR engine & `.tzf.gz` runtime weights**: Apache License 2.0 (free to download and use commercially/non-commercially with attribution).
- **Silero VAD**: MIT License.
- Rather than inflating the APK with hundreds of megabytes of language packs, TinyScribe downloads packs on demand from Hugging Face into app-private storage (`filesDir/models/`) so users can download once and reuse offline.

## Current Android Build Note
This cloud Android build container does not include Rust (`rustc` / `cargo-ndk`) or the Android NDK/CMake toolchain, so `libtinyasr_jni.so` is not pre-compiled into this APK.

To keep TinyScribe genuinely functional on real Android devices out of the box without any fake/mock transcription:
1. **Primary path**: `com.example.engine.TinyAsrNative` detects `libtinyasr_jni.so` at runtime and routes live streaming and full-context file transcription directly through TinyASR INT4 models when bundled.
2. **Active fallback path**: Uses Android's real on-device `SpeechRecognizer` (`EXTRA_PREFER_OFFLINE = true` and `EXTRA_PARTIAL_RESULTS = true`) for live microphone transcription, and on Android 13+ (API 33+) streams decoded 16 kHz mono PCM16 via `EXTRA_AUDIO_SOURCE` pipe for local file transcription.
3. **Zero fabricated timestamps**: SRT and VTT exports remain disabled unless the recognition engine supplies genuine segment timestamps.

## Building `libtinyasr_jni.so` Locally
On a workstation with Rust, `cargo-ndk`, and Android NDK installed:

```bash
git clone https://github.com/dkaraush/tinyasr
cd tinyasr
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo build --release --features c-api
# Link libtinyasr.a with a thin JNI wrapper exporting the methods declared in:
# app/src/main/java/com/example/engine/TinyAsrNative.kt
# Place resulting .so files into:
# app/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so
# app/src/main/jniLibs/x86_64/libtinyasr_jni.so
```

Rebuild the Android app with `./gradlew assembleDebug` (or `assembleRelease`). TinyScribe will automatically detect `libtinyasr_jni.so` and switch its active engine badge to `TINYASR`.
