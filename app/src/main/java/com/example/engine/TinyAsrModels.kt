package com.example.engine

enum class ModelCategory(val label: String) {
    ASR_PACK("Speech Recognition Pack"),
    UTILITY("Companion Utility"),
}

data class TinyAsrModelSpec(
    val id: String,
    val fileName: String,
    val displayName: String,
    val description: String,
    val languages: List<SupportedLanguage>,
    val approxSizeBytes: Long,
    val approxRamMb: Int,
    val category: ModelCategory = ModelCategory.ASR_PACK,
    val license: String = "Apache-2.0",
) {
    val downloadUrl: String
        get() = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/$fileName"

    val formattedSize: String
        get() {
            val mb = approxSizeBytes / (1024.0 * 1024.0)
            return if (mb >= 1.0) "%.1f MB".format(mb) else "${approxSizeBytes / 1024} KB"
        }

    val languageCodesLabel: String
        get() = languages.joinToString(", ") { it.code.uppercase() }
}

data class SupportedLanguage(
    val code: String,
    val bcp47: String,
    val name: String,
    val nativeName: String,
    val recommendedPackId: String,
)

/**
 * Verified catalog of language packs from TelegramMessenger/TinyASR on Hugging Face.
 * Packs are downloaded individually on demand so the APK stays small and models can be reused offline.
 * All weights are published under the Apache-2.0 license.
 */
object TinyAsrCatalog {
    const val REPO_URL = "https://github.com/dkaraush/tinyasr"
    const val HF_MODEL_URL = "https://huggingface.co/TelegramMessenger/TinyASR"

    val models: List<TinyAsrModelSpec> = listOf(
        TinyAsrModelSpec(
            id = "en-ru-uk",
            fileName = "en-ru-uk.tzf.gz",
            displayName = "English · Russian · Ukrainian",
            description = "Quantized INT4 Zipformer pack optimized for fast offline CPU transcription.",
            languages = listOf(
                SupportedLanguage("en", "en-US", "English", "English", "en-ru-uk"),
                SupportedLanguage("ru", "ru-RU", "Russian", "Русский", "en-ru-uk"),
                SupportedLanguage("uk", "uk-UA", "Ukrainian", "Українська", "en-ru-uk"),
            ),
            approxSizeBytes = 34L * 1024 * 1024,
            approxRamMb = 48,
        ),
        TinyAsrModelSpec(
            id = "en-es-it-pt",
            fileName = "en-es-it-pt.tzf.gz",
            displayName = "English · Spanish · Italian · Portuguese",
            description = "Romance languages & English INT4 pack with punctuation and casing.",
            languages = listOf(
                SupportedLanguage("es", "es-ES", "Spanish", "Español", "en-es-it-pt"),
                SupportedLanguage("it", "it-IT", "Italian", "Italiano", "en-es-it-pt"),
                SupportedLanguage("pt", "pt-BR", "Portuguese", "Português", "en-es-it-pt"),
            ),
            approxSizeBytes = 36L * 1024 * 1024,
            approxRamMb = 50,
        ),
        TinyAsrModelSpec(
            id = "fr-de",
            fileName = "fr-de.tzf.gz",
            displayName = "French · German",
            description = "Western European INT4 speech recognition pack.",
            languages = listOf(
                SupportedLanguage("fr", "fr-FR", "French", "Français", "fr-de"),
                SupportedLanguage("de", "de-DE", "German", "Deutsch", "fr-de"),
            ),
            approxSizeBytes = 34L * 1024 * 1024,
            approxRamMb = 48,
        ),
        TinyAsrModelSpec(
            id = "nl-sv-no-da-is-af",
            fileName = "nl-sv-no-da-is-af.tzf.gz",
            displayName = "Dutch · Nordic · Afrikaans",
            description = "Covers Dutch, Swedish, Norwegian, Danish, Icelandic, and Afrikaans.",
            languages = listOf(
                SupportedLanguage("nl", "nl-NL", "Dutch", "Nederlands", "nl-sv-no-da-is-af"),
                SupportedLanguage("sv", "sv-SE", "Swedish", "Svenska", "nl-sv-no-da-is-af"),
                SupportedLanguage("no", "nb-NO", "Norwegian", "Norsk", "nl-sv-no-da-is-af"),
                SupportedLanguage("da", "da-DK", "Danish", "Dansk", "nl-sv-no-da-is-af"),
                SupportedLanguage("is", "is-IS", "Icelandic", "Íslenska", "nl-sv-no-da-is-af"),
                SupportedLanguage("af", "af-ZA", "Afrikaans", "Afrikaans", "nl-sv-no-da-is-af"),
            ),
            approxSizeBytes = 37L * 1024 * 1024,
            approxRamMb = 52,
        ),
        TinyAsrModelSpec(
            id = "bg-sr-hr-bs-sl-mk",
            fileName = "bg-sr-hr-bs-sl-mk.tzf.gz",
            displayName = "South Slavic Languages",
            description = "Bulgarian, Serbian, Croatian, Bosnian, Slovenian, and Macedonian.",
            languages = listOf(
                SupportedLanguage("bg", "bg-BG", "Bulgarian", "Български", "bg-sr-hr-bs-sl-mk"),
                SupportedLanguage("sr", "sr-RS", "Serbian", "Српски", "bg-sr-hr-bs-sl-mk"),
                SupportedLanguage("hr", "hr-HR", "Croatian", "Hrvatski", "bg-sr-hr-bs-sl-mk"),
                SupportedLanguage("bs", "bs-BA", "Bosnian", "Bosanski", "bg-sr-hr-bs-sl-mk"),
                SupportedLanguage("sl", "sl-SI", "Slovenian", "Slovenščina", "bg-sr-hr-bs-sl-mk"),
                SupportedLanguage("mk", "mk-MK", "Macedonian", "Македонски", "bg-sr-hr-bs-sl-mk"),
            ),
            approxSizeBytes = 37L * 1024 * 1024,
            approxRamMb = 52,
        ),
        TinyAsrModelSpec(
            id = "tr-az",
            fileName = "tr-az.tzf.gz",
            displayName = "Turkish · Azerbaijani",
            description = "Quantized INT4 pack for Turkish and Azerbaijani speech.",
            languages = listOf(
                SupportedLanguage("tr", "tr-TR", "Turkish", "Türkçe", "tr-az"),
                SupportedLanguage("az", "az-AZ", "Azerbaijani", "Azərbaycanca", "tr-az"),
            ),
            approxSizeBytes = 33L * 1024 * 1024,
            approxRamMb = 46,
        ),
        TinyAsrModelSpec(
            id = "ar",
            fileName = "ar.tzf.gz",
            displayName = "Arabic",
            description = "Single-language quantized INT4 Arabic recognition pack.",
            languages = listOf(
                SupportedLanguage("ar", "ar-SA", "Arabic", "العربية", "ar"),
            ),
            approxSizeBytes = 32L * 1024 * 1024,
            approxRamMb = 46,
        ),
        TinyAsrModelSpec(
            id = "hi-mr-ur",
            fileName = "hi-mr-ur.tzf.gz",
            displayName = "Hindi · Marathi · Urdu",
            description = "Indo-Aryan language pack supporting Devanagari and Urdu scripts.",
            languages = listOf(
                SupportedLanguage("hi", "hi-IN", "Hindi", "हिन्दी", "hi-mr-ur"),
                SupportedLanguage("mr", "mr-IN", "Marathi", "मराठी", "hi-mr-ur"),
                SupportedLanguage("ur", "ur-PK", "Urdu", "اردو", "hi-mr-ur"),
            ),
            approxSizeBytes = 36L * 1024 * 1024,
            approxRamMb = 50,
        ),
        TinyAsrModelSpec(
            id = "ta-te-kn-ml",
            fileName = "ta-te-kn-ml.tzf.gz",
            displayName = "Dravidian Languages",
            description = "Tamil, Telugu, Kannada, and Malayalam speech recognition pack.",
            languages = listOf(
                SupportedLanguage("ta", "ta-IN", "Tamil", "தமிழ்", "ta-te-kn-ml"),
                SupportedLanguage("te", "te-IN", "Telugu", "తెలుగు", "ta-te-kn-ml"),
                SupportedLanguage("kn", "kn-IN", "Kannada", "ಕನ್ನಡ", "ta-te-kn-ml"),
                SupportedLanguage("ml", "ml-IN", "Malayalam", "മലയാളം", "ta-te-kn-ml"),
            ),
            approxSizeBytes = 37L * 1024 * 1024,
            approxRamMb = 52,
        ),
        TinyAsrModelSpec(
            id = "gu-bn-pa-si-or-as",
            fileName = "gu-bn-pa-si-or-as.tzf.gz",
            displayName = "South Asian Pack",
            description = "Gujarati, Bengali, Punjabi, Sinhala, Odia, and Assamese.",
            languages = listOf(
                SupportedLanguage("gu", "gu-IN", "Gujarati", "ગુજરાતી", "gu-bn-pa-si-or-as"),
                SupportedLanguage("bn", "bn-IN", "Bengali", "বাংলা", "gu-bn-pa-si-or-as"),
                SupportedLanguage("pa", "pa-IN", "Punjabi", "ਪੰਜਾਬੀ", "gu-bn-pa-si-or-as"),
                SupportedLanguage("si", "si-LK", "Sinhala", "සිංහල", "gu-bn-pa-si-or-as"),
                SupportedLanguage("or", "or-IN", "Odia", "ଓଡ଼ିଆ", "gu-bn-pa-si-or-as"),
                SupportedLanguage("as", "as-IN", "Assamese", "অসমীয়া", "gu-bn-pa-si-or-as"),
            ),
            approxSizeBytes = 38L * 1024 * 1024,
            approxRamMb = 54,
        ),
        TinyAsrModelSpec(
            id = "zh",
            fileName = "zh.tzf.gz",
            displayName = "Chinese (Mandarin)",
            description = "Dedicated INT4 Mandarin Chinese recognition pack.",
            languages = listOf(
                SupportedLanguage("zh", "zh-CN", "Chinese", "中文", "zh"),
            ),
            approxSizeBytes = 35L * 1024 * 1024,
            approxRamMb = 48,
        ),
        TinyAsrModelSpec(
            id = "ja",
            fileName = "ja.tzf.gz",
            displayName = "Japanese",
            description = "Dedicated INT4 Japanese recognition pack.",
            languages = listOf(
                SupportedLanguage("ja", "ja-JP", "Japanese", "日本語", "ja"),
            ),
            approxSizeBytes = 34L * 1024 * 1024,
            approxRamMb = 48,
        ),
        TinyAsrModelSpec(
            id = "ko",
            fileName = "ko.tzf.gz",
            displayName = "Korean",
            description = "Dedicated INT4 Korean recognition pack.",
            languages = listOf(
                SupportedLanguage("ko", "ko-KR", "Korean", "한국어", "ko"),
            ),
            approxSizeBytes = 33L * 1024 * 1024,
            approxRamMb = 46,
        ),
        TinyAsrModelSpec(
            id = "tinylid",
            fileName = "tinylid.bin.gz",
            displayName = "TinyLID (Language ID)",
            description = "4-bit Whisper-tiny encoder for automatic spoken language detection across 78 languages.",
            languages = emptyList(),
            approxSizeBytes = 4L * 1024 * 1024,
            approxRamMb = 12,
            category = ModelCategory.UTILITY,
        ),
        TinyAsrModelSpec(
            id = "tinypar",
            fileName = "tinypar.tpar.gz",
            displayName = "TinyPar (Paragraphing)",
            description = "Lightweight paragraph and line-break segmentation model for long transcripts.",
            languages = emptyList(),
            approxSizeBytes = 700L * 1024,
            approxRamMb = 4,
            category = ModelCategory.UTILITY,
        ),
        TinyAsrModelSpec(
            id = "silero-vad",
            fileName = "silero_vad.onnx.gz",
            displayName = "Silero VAD",
            description = "Voice Activity Detection model for pause and end-of-turn segmentation.",
            languages = emptyList(),
            approxSizeBytes = 2L * 1024 * 1024,
            approxRamMb = 8,
            category = ModelCategory.UTILITY,
            license = "MIT",
        ),
    )

    val supportedLanguages: List<SupportedLanguage> =
        models.filter { it.category == ModelCategory.ASR_PACK }
            .flatMap { it.languages }
            .distinctBy { it.code }
            .sortedBy { if (it.code == "en") "0" else it.name }

    fun findLanguage(code: String): SupportedLanguage =
        supportedLanguages.firstOrNull { it.code == code } ?: supportedLanguages.first()

    fun findPackForLanguage(code: String): TinyAsrModelSpec? {
        val lang = supportedLanguages.firstOrNull { it.code == code } ?: return null
        return models.firstOrNull { it.id == lang.recommendedPackId }
    }
}
