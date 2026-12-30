# TinyScribe

**Free, private, offline-first Speech-to-Text for Android**, built around the [TinyASR](https://github.com/dkaraush/tinyasr) architecture (INT4-quantized Zipformer2/Zapformer models from `TelegramMessenger/TinyASR`).

TinyScribe requires **no account, no API keys, no paid cloud services, no ads, and no analytics**. Recordings and transcriptions stay strictly in local, app-private storage with Android cloud Auto Backup explicitly disabled.

---

## Key Features

### Live Transcription Studio
- Real-time microphone speech-to-text with visual waveform & audio level monitoring
- Start, **Pause**, **Resume**, Stop, and Clear controls with elapsed timer
- Keeps the screen awake during active listening and runs with a microphone **foreground service** (`Pause`/`Resume` and `Stop` notification actions)
- Inline edit mode with **phrase buffering** — incoming speech is safely queued while you edit and appended when you tap **Done**
- Handles silence, background noise, audio interruptions, and clear microphone permission rationale
- TalkBack-friendly live status updates (`LiveRegionMode.Polite`)

### Audio File Import & Transcription
- Pick audio directly via Android's **Storage Access Framework** (zero storage permissions required)
- Supports decoding **WAV, MP3, M4A, AAC, FLAC, and OGG** to mono 16 kHz PCM
- Fast direct WAV reader (PCM16 & IEEE float32) plus anti-aliased resampling for other sample rates
- Streams long recordings in chunks (20 s windows for native TinyASR, 25 s windows on Android 13+ on-device pipe) to keep memory usage low
- Displays filename, duration, sample rate, channels, file size, live progress, waveform peaks, and cancel support

### Voice Recorder
- Records directly to **16 kHz mono PCM16 WAV** (the native audio format required by TinyASR)
- True hardware **Pause** (`AudioRecord.stop()`) and **Resume**, turning off the Android mic indicator dot while paused
- Handles audio focus loss and foreground service persistence
- Local recording management: playback with seek slider, rename, delete, and one-tap transcribe
- Optional setting to auto-delete the local audio file after transcription completes

### Dedicated Transcription Editor
- Auto-saving local edits with manual Save button and unsaved-change save on system Back
- Coalesced **Undo / Redo** (word-boundary & pause-grouped snapshots), Select All, Copy, and Share
- **Find & Replace** with match counter, cursor-aware **Replace Next** (with wrap-around), and **Replace All**
- Built-in **linked-audio mini-player** when a source recording exists locally
- Export in multiple formats with accurate MIME types:
  - **TXT** (Plain Text)
  - **MD** (Markdown, including timestamped segments when present)
  - **JSON** (Structured transcript + metadata + segments)
  - **PDF** (Paginated A4 document)
  - **DOCX** (Valid OpenXML Word document)
  - **SRT** & **VTT** *(enabled strictly when the recognition engine supplies genuine segment timestamps — timestamps are never fabricated)*

### Local Library & Portable Backups
- Search saved transcriptions by title, text, or language
- Filter by All, Favorites, Live, Imported, or Recorded
- Sort by Newest, Oldest, Title A–Z, or Duration
- Favorite, rename, delete, and reopen any note in the editor
- **Manual ZIP Backup & Restore** (portable archive containing `tinyscribe_backup.json` and readable Markdown files) accessible from both Library and Settings

### Model Manager (TinyASR Packs)
- On-demand downloads from [TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR) on Hugging Face so the APK stays small
- **Resumable downloads** via HTTP `Range` requests
- Automatic `.gz` extraction into unpacked model files with free-storage checks and **SHA-256 checksum** verification
- Supports 13 ASR language packs covering **39 languages**, plus 3 companion utility packs

### Adaptive Material 3 Interface
- Clean Material 3 design with Light, Dark, and System theme modes
- Responsive navigation: bottom `NavigationBar` on compact phones, side `NavigationRail` on tablets/foldables (`>= 600.dp`)
- Bundled local typography: Space Grotesk, Inter, and JetBrains Mono
- Custom adaptive launcher icon

---

## Supported TinyASR Model Packs

All ASR weights are published under the **Apache License 2.0** (~32–38 MB compressed per pack, ~46–54 MB RAM when loaded).

| Pack File | Languages | Approx. Size |
|---|---|---|
| `en-ru-uk.tzf.gz` | English, Russian, Ukrainian | ~34 MB |
| `en-es-it-pt.tzf.gz` | English, Spanish, Italian, Portuguese | ~36 MB |
| `fr-de.tzf.gz` | French, German | ~34 MB |
| `nl-sv-no-da-is-af.tzf.gz` | Dutch, Swedish, Norwegian, Danish, Icelandic, Afrikaans | ~37 MB |
| `bg-sr-hr-bs-sl-mk.tzf.gz` | Bulgarian, Serbian, Croatian, Bosnian, Slovenian, Macedonian | ~37 MB |
| `tr-az.tzf.gz` | Turkish, Azerbaijani | ~33 MB |
| `ar.tzf.gz` | Arabic | ~32 MB |
| `hi-mr-ur.tzf.gz` | Hindi, Marathi, Urdu | ~36 MB |
| `ta-te-kn-ml.tzf.gz` | Tamil, Telugu, Kannada, Malayalam | ~37 MB |
| `gu-bn-pa-si-or-as.tzf.gz` | Gujarati, Bengali, Punjabi, Sinhala, Odia, Assamese | ~38 MB |
| `zh.tzf.gz` | Chinese (Mandarin) | ~35 MB |
| `ja.tzf.gz` | Japanese | ~34 MB |
| `ko.tzf.gz` | Korean | ~33 MB |

**Companion Utility Packs**

| Pack File | Purpose | License |
|---|---|---|
| `tinylid.bin.gz` | 78-language spoken language identification (~4 MB) | Apache-2.0 |
| `tinypar.tpar.gz` | Paragraph and line-break segmentation (~700 KB) | Apache-2.0 |
| `silero_vad.onnx.gz` | Voice Activity Detection (~2 MB) | MIT |

---

## Recognition Engine Architecture

TinyScribe supports a two-tier recognition pipeline so the app works reliably out of the box with no mock or fake output:

1. **Primary — TinyASR Native JNI (`libtinyasr_jni.so`)**:
   - Audio contract: `16,000 Hz`, mono, normalized 32-bit float PCM `[-1.0, 1.0]`.
   - When `libtinyasr_jni.so` is bundled under `app/src/main/jniLibs/<abi>/` and the matching language pack is downloaded, `SpeechRecognitionManager` and `AudioFileTranscriber` route directly through TinyASR native inference and emit genuine segment timestamps for SRT/VTT export.
2. **Active Fallback — Android On-Device Speech Engine**:
   - If `libtinyasr_jni.so` is not compiled into the APK, live transcription uses Android's real `SpeechRecognizer` (respecting the **Prefer offline recognition** setting with `EXTRA_PREFER_OFFLINE`).
   - On Android 13+ (API 33+), file transcription feeds decoded 16 kHz mono PCM16 chunks through `EXTRA_AUDIO_SOURCE`.
   - Because Android's `SpeechRecognizer` does not supply word-level timestamps, SRT/VTT exports stay intentionally disabled on this path.

See [`docs/TINYASR_INTEGRATION.md`](docs/TINYASR_INTEGRATION.md) for full details and native compilation steps.

---

## Privacy & Permissions

| Permission | Purpose |
|---|---|
| `RECORD_AUDIO` | Live transcription and local voice recording |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MICROPHONE` | Keep active audio capture running when switching apps or locking the screen |
| `POST_NOTIFICATIONS` | Show Pause/Resume/Stop controls during active capture (Android 13+, optional) |
| `INTERNET` / `ACCESS_NETWORK_STATE` | Used strictly when you manually tap **Download** in the Model Manager to fetch packs from Hugging Face |

- **Zero storage permissions** (`READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE` are never requested).
- **Cloud backup disabled**: `android:allowBackup="false"` with explicit exclusions in `backup_rules.xml` and `data_extraction_rules.xml`.

---

## Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                  # Edge-to-edge scaffold, adaptive nav, NavHost
├── TinyScribeApp.kt                 # Manual AppContainer & foreground service callbacks
├── audio/
│   ├── AudioDecoder.kt              # Direct WAV reader + MediaCodec decoder to 16 kHz mono PCM
│   ├── AudioPlaybackController.kt   # Local playback with position/seek state
│   ├── AudioRecorder.kt             # Thread-safe 16 kHz mono WAV recorder with true pause/resume
│   └── WavUtils.kt                  # RIFF/WAVE header parser, resampler, RMS, SHA-256
├── data/                            # Room database, DAOs, entities, repository, DataStore prefs
├── engine/
│   ├── AudioFileTranscriber.kt      # Chunked native & API 33+ file transcription
│   ├── ModelDownloadManager.kt      # Resumable HTTP Range downloader, gzip extractor, SHA-256
│   ├── SpeechRecognitionManager.kt  # Live TinyASR stream / Android SpeechRecognizer + edit lock
│   ├── TinyAsrModels.kt             # Verified Hugging Face catalog & language definitions
│   └── TinyAsrNative.kt             # JNI bridge contract for libtinyasr_jni.so
├── export/
│   └── TranscriptExporter.kt        # TXT, MD, JSON, PDF, DOCX, SRT, VTT, and library ZIP I/O
├── service/
│   └── RecordingForegroundService.kt
└── ui/
    ├── TinyScribeViewModel.kt       # Unified UI state & coroutine orchestration
    ├── components/                  # Waveform visualizer, status pills, formatters
    ├── screens/                     # Home, Live, Record & Import, Library, Editor, Models, Settings
    └── theme/                       # Material 3 colors, typography, shapes, light/dark themes
```

---

## Tech Stack

- **Language:** Kotlin (Java 11 target)
- **UI:** Jetpack Compose, Material Design 3, Navigation Compose
- **Local Storage:** Room (with KSP), Jetpack DataStore Preferences
- **Concurrency:** Kotlin Coroutines & StateFlow
- **Networking & Media:** OkHttp (model downloads only), Coil (local assets)
- **Testing:** JUnit 4 & Robolectric
- **Requirements:** Android 7.0+ (`minSdk 24`), `compileSdk` / `targetSdk 37`

---

## Building & Testing

### Build the App
```bash
./gradlew assembleDebug
```

### Run Unit & Robolectric Tests
```bash
./gradlew :app:testDebugUnitTest
```

Tests cover PCM16 normalization, WAV chunk header parsing, anti-aliased resampling, `.gz` extraction, DOCX OpenXML generation, SRT/VTT timestamp formatting, Markdown/JSON formatting, and full library ZIP export/restore round-trips.

### Enabling Native TinyASR (`libtinyasr_jni.so`)
On a workstation with Rust, `cargo-ndk`, and the Android NDK installed:

```bash
git clone https://github.com/dkaraush/tinyasr
cd tinyasr
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo build --release --features c-api
```

Link `libtinyasr.a` with a thin JNI wrapper matching the external functions declared in `app/src/main/java/com/example/engine/TinyAsrNative.kt`, and place the compiled shared libraries in:
- `app/src/main/jniLibs/arm64-v8a/libtinyasr_jni.so`
- `app/src/main/jniLibs/x86_64/libtinyasr_jni.so`

Then rebuild with `./gradlew assembleDebug`. TinyScribe automatically detects `libtinyasr_jni.so` at runtime and switches its active badge to `TINYASR`.

---

## Licences & Acknowledgements

- **[TinyASR](https://github.com/dkaraush/tinyasr)** & **[TelegramMessenger/TinyASR](https://huggingface.co/TelegramMessenger/TinyASR)** — Apache License 2.0
- **[Silero VAD](https://github.com/snakers4/silero-vad)** — MIT License
- **AndroidX (Compose, Room, Navigation, DataStore)**, **OkHttp**, **Coil** — Apache License 2.0
- **Space Grotesk, Inter, JetBrains Mono** — SIL Open Font License 1.1

App ID: `com.aistudio.tinyscribe.vqmrkx` · Version `1.0`
