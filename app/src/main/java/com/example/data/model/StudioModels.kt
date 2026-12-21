package com.example.data.model

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.PastelAqua
import com.example.ui.theme.PastelBlush
import com.example.ui.theme.PastelButter
import com.example.ui.theme.PastelCoral
import com.example.ui.theme.PastelLavender
import com.example.ui.theme.PastelLime
import com.example.ui.theme.PastelMint
import com.example.ui.theme.PastelPeach
import com.example.ui.theme.PastelPeriwinkle
import com.example.ui.theme.PastelSeafoam
import com.squareup.moshi.JsonClass

enum class AppTab(val label: String) {
    HOME("Home"),
    PROJECTS("Projects"),
    AI_ENGINE("AI Engine"),
    TOOLS("Tools")
}

enum class ToolType(
    val title: String,
    val burmeseSubtitle: String,
    val englishHint: String,
    val cardColor: Color,
    val routeId: String
) {
    LONG_RECAP(
        title = "Long Recap",
        burmeseSubtitle = "ဗီဒီယိုအရှည် recap လုပ်ရန်",
        englishHint = "Auto recap script",
        cardColor = PastelPeach,
        routeId = "long_recap"
    ),
    SUBTITLES(
        title = "Subtitles",
        burmeseSubtitle = "မြန်မာစာတန်း အလိုအလျောက်ထိုးရန်",
        englishHint = "Smart captions",
        cardColor = PastelMint,
        routeId = "subtitles"
    ),
    VOICE_STUDIO(
        title = "Voice Studio",
        burmeseSubtitle = "စာသားကို အသံပြောင်းရန်",
        englishHint = "Text to speech",
        cardColor = PastelLavender,
        routeId = "voice_studio"
    ),
    AUDIO_DUB(
        title = "Audio Dub",
        burmeseSubtitle = "အသံသွင်း / AI ဇာတ်ကြောင်းပြော",
        englishHint = "Voice narration",
        cardColor = PastelLime,
        routeId = "audio_dub"
    ),
    SRT_TRANSLATOR(
        title = "SRT File Translator",
        burmeseSubtitle = "SRT ဖိုင်ကို မြန်မာလိုဘာသာပြန်ရန်",
        englishHint = "Translate SRT to Burmese",
        cardColor = PastelCoral,
        routeId = "srt_translator"
    ),
    RECAP_2(
        title = "Recap 2.0",
        burmeseSubtitle = "တည်းဖြတ်ပြီး recap ကို မြန်မာမှုပြုရန်",
        englishHint = "Localize an edited recap",
        cardColor = PastelButter,
        routeId = "recap_2"
    ),
    SPLIT_VIDEO(
        title = "Split Video",
        burmeseSubtitle = "ဗီဒီယိုအရှည်ကို အပိုင်းခွဲရန်",
        englishHint = "Lossless MP4 clip splitter",
        cardColor = PastelSeafoam,
        routeId = "split_video"
    ),
    CAPTION_HASHTAGS(
        title = "Caption & Tags",
        burmeseSubtitle = "TikTok / Reels caption & hashtag",
        englishHint = "Post copy generator",
        cardColor = PastelPeriwinkle,
        routeId = "caption_hashtags"
    ),
    COVER_STUDIO(
        title = "Cover Studio",
        burmeseSubtitle = "Thumbnail နှင့် ခေါင်းစဉ်ဖန်တီးရန်",
        englishHint = "Recap thumbnail maker",
        cardColor = PastelBlush,
        routeId = "cover_studio"
    ),
    AUDIO_EXTRACTOR(
        title = "Audio Extractor",
        burmeseSubtitle = "ဗီဒီယိုထဲမှ အသံသီးသန့်ထုတ်ရန်",
        englishHint = "Lossless audio export",
        cardColor = PastelAqua,
        routeId = "audio_extractor"
    )
}

enum class ScreenRoute {
    MAIN,
    IMPORT,
    TRANSCRIPT,
    TRANSLATE,
    VOICE_GEN,
    EDITOR,
    COVER,
    EXPORT_RENDER,
    EXPORT_RESULT,
    VOICE_STUDIO,
    SRT_TRANSLATOR,
    LONG_RECAP,
    SPLIT_VIDEO,
    CAPTION_STUDIO,
    AUDIO_EXTRACTOR
}

enum class AiEngineMode(val label: String, val badge: String) {
    FREE_CLOUD("Free Cloud Servers", "FREE · Live"),
    LOCAL_GLOSSARY("Offline Glossary", "100% Local"),
    LOCAL_LAN_LLM("Local AI Server", "Ollama / LAN"),
    SAMPLE_PREVIEW("Sample AI Preview", "Template")
}

@JsonClass(generateAdapter = true)
data class SubtitleSegment(
    val id: Int,
    val startMs: Long,
    val endMs: Long,
    val sourceText: String,
    val translatedText: String
)

@JsonClass(generateAdapter = true)
data class BlurBox(
    val id: Int,
    val xFraction: Float = 0.06f,
    val yFraction: Float = 0.74f,
    val widthFraction: Float = 0.88f,
    val heightFraction: Float = 0.16f,
    val strength: Float = 0.85f,
    val opacity: Float = 0.90f,
    val cornerRadius: Float = 0.35f,
    val feather: Float = 0.25f
)

enum class VisualFilter(val label: String) {
    ORIGINAL("Original"),
    CINEMA("Cinema"),
    VINTAGE("Vintage"),
    WARM("Warm")
}

enum class AspectRatioOption(val label: String, val ratio: Float) {
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_9_16("9:16", 9f / 16f),
    RATIO_3_4("3:4", 3f / 4f),
    RATIO_1_1("1:1", 1f)
}

enum class EditorToolTab(val label: String) {
    BLUR("Blur"),
    TEXT("Text"),
    BRAND("Brand"),
    VISUAL("Visual"),
    COVER("Cover"),
    AUDIO("Audio"),
    SPEED("Speed"),
    EFFECTS("Effects"),
    CANVAS("Canvas"),
    TEMPLATES("Templates")
}

enum class CoverLayerTab(val label: String) {
    HEADLINE("Headline"),
    HIGHLIGHT("Highlight"),
    FOOTER("Footer"),
    PHOTO("Photo")
}

data class CoverConfig(
    val headline: String = "လူတိုင်းမသိသေးတဲ့ ဇာတ်လမ်းလျှို့ဝှက်ချက်",
    val highlight: String = "လက်စားချေမယ့် ညမှာ ပြန်လည်ဆုံတွေ့ရသောအခါ",
    val footer: String = "MyaRecap Studio · FREE",
    val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_9_16,
    val durationSec: Float = 1.0f,
    val selectedFrameIndex: Int = 0,
    val frameTimeMs: Long = 0L,
    val activeLayer: CoverLayerTab = CoverLayerTab.PHOTO,
    val useAccentBorder: Boolean = true
)

data class VisualSettings(
    val filter: VisualFilter = VisualFilter.ORIGINAL,
    val flipHorizontal: Boolean = false,
    val zoom: Float = 1.0f,
    val saturation: Float = 1.0f,
    val exposure: Float = 0.0f,
    val contrast: Float = 1.0f,
    val warmth: Float = 0.0f,
    val noiseGrain: Float = 0.0f,
    val speed: Float = 1.0f,
    val subtitleFontSizeSp: Float = 16f,
    val subtitleBgOpacity: Float = 0.72f,
    val subtitleYOffsetFraction: Float = 0.80f,
    val watermarkText: String = "@MyaRecap",
    val showWatermark: Boolean = false,
    val customOverlayText: String = "",
    val muteOriginalAudio: Boolean = false,
    val enableBurmeseVoiceOver: Boolean = true,
    val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_9_16,
    val selectedTemplate: String = "Recap Gold"
)

data class VideoMetadataInfo(
    val displayName: String = "sample_drama.mp4",
    val uriString: String? = null,
    val width: Int = 720,
    val height: Int = 1280,
    val durationMs: Long = 109_000L,
    val fileSizeBytes: Long = 48_900_000L,
    val mimeType: String = "video/mp4",
    val bitrateBps: Int = 3_600_000,
    val isSampleDemo: Boolean = false
)

data class AiSettings(
    val mode: AiEngineMode = AiEngineMode.FREE_CLOUD,
    val localServerUrl: String = "http://192.168.1.10:11434/v1",
    val localModelName: String = "qwen2.5:7b",
    val oneTapAuto: Boolean = true,
    val autoGenerateVoice: Boolean = true,
    val defaultWatermark: String = "@MyaRecap",
    val defaultAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_9_16,
    val geminiApiKey: String = ""
)

data class ExportResult(
    val fileName: String,
    val savedLocation: String,
    val resolution: String,
    val durationLabel: String,
    val fileSizeLabel: String,
    val caption: String,
    val hashtags: String,
    val srtSavedPath: String? = null,
    val coverSavedPath: String? = null,
    val videoUriString: String? = null,
    val isNoticeSampleAi: Boolean = false
)
