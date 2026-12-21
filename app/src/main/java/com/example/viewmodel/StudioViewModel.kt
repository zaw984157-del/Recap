package com.example.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.ai.AiRepository
import com.example.data.ai.AiResponse
import com.example.data.ai.FreeServerCheckResult
import com.example.data.ai.GeminiTranscriber
import com.example.data.ai.MyanmarOfflineGlossary
import com.example.data.ai.StudioAiRepository
import com.example.data.local.MyaRecapDatabase
import com.example.data.local.ProjectEntity
import com.example.data.local.ProjectRepository
import com.example.data.local.SettingsDataStore
import com.example.data.model.AiEngineMode
import com.example.data.model.AiSettings
import com.example.data.model.AppTab
import com.example.data.model.AspectRatioOption
import com.example.data.model.BlurBox
import com.example.data.model.CoverConfig
import com.example.data.model.CoverLayerTab
import com.example.data.model.EditorToolTab
import com.example.data.model.ExportResult
import com.example.data.model.ScreenRoute
import com.example.data.model.SubtitleSegment
import com.example.data.model.ToolType
import com.example.data.model.VideoMetadataInfo
import com.example.data.model.VisualSettings
import com.example.media.MediaEngine
import com.example.media.SrtUtils
import com.example.media.SubtitleOcrEngine
import com.example.media.TtsVoiceEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProcessingState(
    val percent: Int = 0,
    val stageLabel: String = "Prepare",
    val doneCount: Int = 0,
    val remainingCount: Int = 0,
    val elapsedSeconds: Int = 0,
    val isRunning: Boolean = false,
    val statusDetail: String = "Ready",
    val lastEngineLabel: String = "",
    val showFirebaseNotice: Boolean = false,
    val hasError: Boolean = false,
    val errorMessage: String? = null
)

data class SplitToolState(
    val segmentDurationSec: Int = 60,
    val isSplitting: Boolean = false,
    val progress: Float = 0f,
    val status: String = "Select a video to split losslessly on device",
    val savedClips: List<String> = emptyList()
)

data class StudioUiState(
    val currentTab: AppTab = AppTab.HOME,
    val routeStack: List<ScreenRoute> = listOf(ScreenRoute.MAIN),
    val selectedTool: ToolType = ToolType.SUBTITLES,
    val activeProjectId: Long = 0L,
    val projectTitle: String = "MyaRecap Drama #01",
    val videoMeta: VideoMetadataInfo = VideoMetadataInfo(),
    val waveformPeaks: List<Float> = List(42) { 0.35f },
    val extractedFrames: List<Pair<Long, Bitmap>> = emptyList(),
    val segments: List<SubtitleSegment> = emptyList(),
    val blurBoxes: List<BlurBox> = listOf(BlurBox(id = 1)),
    val activeBlurIndex: Int = 0,
    val visual: VisualSettings = VisualSettings(),
    val activeEditorTab: EditorToolTab = EditorToolTab.BLUR,
    val cover: CoverConfig = CoverConfig(),
    val processing: ProcessingState = ProcessingState(),
    val exportProgress: Int = 0,
    val exportStatusMessage: String = "Preparing MP4 export...",
    val exportResult: ExportResult? = null,
    val splitState: SplitToolState = SplitToolState(),
    val voiceScript: String = "အမှန်တရားကို ဒီလောက်ကြာအောင် ဖုံးကွယ်ထားခဲ့တာ မင်းတစ်ယောက်တည်းပဲ။ အခုချိန်မှာတော့ နောက်ပြန်ဆုတ်လို့ မရတော့ဘူး။",
    val voicePitch: Float = 1.0f,
    val voiceRate: Float = 1.0f,
    val voiceStyle: String = "Storyteller",
    val voiceExportMessage: String? = null,
    val voiceOverSavedPath: String? = null,
    val isGeneratingVoiceOver: Boolean = false,
    val voiceOverProgress: Int = 0,
    val voiceOverStatus: String = "Ready to generate Burmese voiceover",
    val recapNotes: String = "",
    val recapTone: String = "Dramatic Suspense",
    val recapMinutes: Int = 3,
    val recapOutput: String = "",
    val recapLoading: Boolean = false,
    val captionTitle: String = "",
    val generatedCaption: String = "",
    val generatedHashtags: String = "",
    val captionLoading: Boolean = false,
    val audioExtractStatus: String? = null,
    val aiTestStatus: String? = null,
    val aiTestIsError: Boolean = false,
    val isTestingAi: Boolean = false,
    val freeServerResults: List<FreeServerCheckResult> = emptyList(),
    val isTestingFreeServers: Boolean = false,
    val toastMessage: String? = null
) {
    val currentRoute: ScreenRoute get() = routeStack.lastOrNull() ?: ScreenRoute.MAIN
}

fun defaultSampleSegments(): List<SubtitleSegment> = listOf(
    SubtitleSegment(1, 0L, 4_200L, "你为什么在这里？", "မင်းဘာလို့ ဒီမှာရောက်နေတာလဲ"),
    SubtitleSegment(2, 4_300L, 8_600L, "这一切都是为了你。", "ဒါတွေအားလုံးက မင်းအတွက်ပါ"),
    SubtitleSegment(3, 8_800L, 13_400L, "你骗我这么久！", "မင်းငါ့ကို ဒီလောက်ကြာအောင် လိမ်ခဲ့တယ်"),
    SubtitleSegment(4, 13_600L, 18_000L, "我会保护你。", "မင်းကို ငါကာကွယ်ပေးမယ်"),
    SubtitleSegment(5, 18_200L, 23_500L, "我们走吧，别回头。", "သွားကြရအောင် နောက်ပြန်မကြည့်နဲ့")
)

class StudioViewModel(application: Application) : AndroidViewModel(application) {
    private val db = MyaRecapDatabase.getInstance(application)
    private val repository = ProjectRepository(db.projectDao())
    private val settingsStore = SettingsDataStore(application)
    private val aiRepository: AiRepository = StudioAiRepository()
    val ttsEngine = TtsVoiceEngine(application)

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val aiSettings: StateFlow<AiSettings> = settingsStore.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AiSettings()
    )

    val savedProjects: StateFlow<List<ProjectEntity>> = repository.allProjects.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private var pipelineJob: Job? = null
    private var exportJob: Job? = null

    init {
        viewModelScope.launch {
            seedInitialProjectIfEmpty()
            loadSampleFrames()
        }
    }

    private suspend fun seedInitialProjectIfEmpty() {
        // No demo/sample project is seeded: projects must come from the user's own videos.
    }

    private fun loadSampleFrames() {
        val ctx = getApplication<Application>()
        val f1 = BitmapFactory.decodeResource(ctx.resources, R.drawable.img_drama_sample_1)
        val f2 = BitmapFactory.decodeResource(ctx.resources, R.drawable.img_drama_sample_2)
        val list = listOfNotNull(
            f1?.let { 1_000L to it },
            f2?.let { 15_000L to it },
            f1?.let { 32_000L to it },
            f2?.let { 58_000L to it }
        )
        _uiState.update { it.copy(extractedFrames = list) }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(currentTab = tab, routeStack = listOf(ScreenRoute.MAIN)) }
    }

    fun openTool(tool: ToolType) {
        _uiState.update { it.copy(selectedTool = tool) }
        when (tool) {
            ToolType.SUBTITLES, ToolType.RECAP_2 -> navigateTo(ScreenRoute.IMPORT)
            ToolType.LONG_RECAP -> navigateTo(ScreenRoute.LONG_RECAP)
            ToolType.VOICE_STUDIO, ToolType.AUDIO_DUB -> navigateTo(ScreenRoute.VOICE_STUDIO)
            ToolType.SRT_TRANSLATOR -> navigateTo(ScreenRoute.SRT_TRANSLATOR)
            ToolType.SPLIT_VIDEO -> navigateTo(ScreenRoute.SPLIT_VIDEO)
            ToolType.CAPTION_HASHTAGS -> navigateTo(ScreenRoute.CAPTION_STUDIO)
            ToolType.COVER_STUDIO -> navigateTo(ScreenRoute.COVER)
            ToolType.AUDIO_EXTRACTOR -> navigateTo(ScreenRoute.AUDIO_EXTRACTOR)
        }
    }

    fun navigateTo(route: ScreenRoute) {
        _uiState.update { state ->
            if (state.routeStack.lastOrNull() == route) state
            else state.copy(routeStack = state.routeStack + route)
        }
    }

    fun navigateBack() {
        pipelineJob?.cancel()
        _uiState.update { state ->
            if (state.routeStack.size > 1) state.copy(routeStack = state.routeStack.dropLast(1))
            else state
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun showToast(msg: String) {
        _uiState.update { it.copy(toastMessage = msg) }
    }

    fun updateAiSettings(settings: AiSettings) {
        viewModelScope.launch {
            settingsStore.updateSettings(settings)
        }
    }

    fun testLocalAiServer() {
        val cfg = aiSettings.value
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingAi = true, aiTestIsError = false, aiTestStatus = "Testing connection...") }
            when (val res = aiRepository.testLocalServer(cfg.localServerUrl, cfg.localModelName)) {
                is AiResponse.Success -> _uiState.update {
                    it.copy(isTestingAi = false, aiTestIsError = false, aiTestStatus = res.data)
                }

                is AiResponse.Error -> _uiState.update {
                    it.copy(isTestingAi = false, aiTestIsError = true, aiTestStatus = res.message)
                }
            }
        }
    }

    fun testFreeServers() {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingFreeServers = true) }
            val results = aiRepository.testFreeServers()
            val okCount = results.count { it.ok }
            _uiState.update {
                it.copy(
                    isTestingFreeServers = false,
                    freeServerResults = results,
                    toastMessage = "$okCount/${results.size} free servers online!"
                )
            }
        }
    }

    fun retryWithFreeCloud() {
        viewModelScope.launch {
            val updated = aiSettings.value.copy(mode = AiEngineMode.FREE_CLOUD)
            settingsStore.updateSettings(updated)
            startTranslationPipeline(overrideMode = AiEngineMode.FREE_CLOUD)
        }
    }

    fun handleVideoPicked(uri: Uri, startAutoFlow: Boolean = false) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val meta = MediaEngine.extractVideoMetadata(ctx, uri)
            val peaks = MediaEngine.generateWaveformPeaks(ctx, uri, 44)
            val frames = MediaEngine.extractVideoFrames(ctx, uri, 6)
            _uiState.update { state ->
                state.copy(
                    activeProjectId = 0L,
                    projectTitle = meta.displayName.substringBeforeLast('.').ifBlank { "My Recap Video" },
                    videoMeta = meta,
                    waveformPeaks = peaks,
                    extractedFrames = if (frames.isNotEmpty()) frames else state.extractedFrames,
                    cover = state.cover.copy(
                        selectedFrameIndex = 0,
                        frameTimeMs = frames.firstOrNull()?.first ?: 0L,
                        aspectRatio = if (meta.height >= meta.width) AspectRatioOption.RATIO_9_16 else AspectRatioOption.RATIO_16_9
                    ),
                    visual = state.visual.copy(
                        aspectRatio = if (meta.height >= meta.width) AspectRatioOption.RATIO_9_16 else AspectRatioOption.RATIO_16_9
                    )
                )
            }
            if (startAutoFlow) {
                startTranscriptPipeline(autoContinueToTranslate = aiSettings.value.oneTapAuto)
            }
        }
    }

    fun startDemoSubtitleProject() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val peaks = MediaEngine.generateWaveformPeaks(ctx, null, 44)
            _uiState.update {
                it.copy(
                    activeProjectId = 0L,
                    projectTitle = "နန်းတွင်းလျှို့ဝှက်ချက် Ep.1",
                    videoMeta = VideoMetadataInfo(
                        displayName = "sample_drama_ep1.mp4",
                        uriString = null,
                        width = 720,
                        height = 1280,
                        durationMs = 109_000L,
                        fileSizeBytes = 48_900_000L,
                        isSampleDemo = true
                    ),
                    waveformPeaks = peaks,
                    segments = defaultSampleSegments()
                )
            }
            startTranscriptPipeline(autoContinueToTranslate = aiSettings.value.oneTapAuto)
        }
    }

    fun startVideoLinkImport(url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            showToast("တရားဝင် Video URL (http/https) ထည့်ပေးပါ။")
            return
        }
        _uiState.update {
            it.copy(
                projectTitle = "Linked Video Recap",
                videoMeta = VideoMetadataInfo(
                    displayName = url.substringAfterLast('/').ifBlank { "linked_video.mp4" },
                    uriString = url,
                    width = 720,
                    height = 1280,
                    durationMs = 90_000L,
                    fileSizeBytes = 0L,
                    isSampleDemo = false
                )
            )
        }
        startTranscriptPipeline(autoContinueToTranslate = aiSettings.value.oneTapAuto)
    }

    fun startTranscriptPipeline(autoContinueToTranslate: Boolean) {
        pipelineJob?.cancel()
        navigateTo(ScreenRoute.TRANSCRIPT)
        val ctx = getApplication<Application>()
        val meta = _uiState.value.videoMeta
        val realVideoUri = meta.uriString?.takeIf { it.startsWith("content://") }?.toUri()

        pipelineJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    processing = ProcessingState(
                        percent = 0,
                        stageLabel = if (realVideoUri != null) "Scanning real video subtitles..." else "Preparing demo transcript...",
                        isRunning = true,
                        statusDetail = if (realVideoUri != null) {
                            "Checking embedded track + offline ML Kit Chinese/English OCR"
                        } else {
                            "Loading sample drama subtitle cues"
                        }
                    )
                )
            }

            var sttError: String? = null
            var extractedSegments: List<SubtitleSegment> = if (realVideoUri != null) {
                SubtitleOcrEngine.extractSubtitles(
                    context = ctx,
                    videoUri = realVideoUri,
                    durationMs = meta.durationMs
                ) { pct, status ->
                    _uiState.update { st ->
                        st.copy(
                            processing = st.processing.copy(
                                percent = pct.coerceIn(0, 100),
                                elapsedSeconds = (pct / 6) + 1,
                                statusDetail = status
                            )
                        )
                    }
                }
            } else if (meta.isSampleDemo) {
                // Explicit demo project only: sample lines are labelled as demo in the UI.
                for (p in 10..100 step 15) {
                    delay(80)
                    _uiState.update { st ->
                        st.copy(
                            processing = st.processing.copy(
                                percent = p.coerceAtMost(100),
                                elapsedSeconds = (p / 25) + 1,
                                statusDetail = "Preparing demo drama lines..."
                            )
                        )
                    }
                }
                defaultSampleSegments()
            } else {
                // Linked/remote video: never substitute sample lines for a real video.
                sttError = "Link Video ကို တိုက်ရိုက်မဖတ်နိုင်သေးပါ။ Video ကို ဖုန်းထဲ Download လုပ်ပြီး ဖိုင်အနေနဲ့ ထည့်ပေးပါ။"
                emptyList()
            }

            // No burned/embedded subtitles found: transcribe the actual speech
            // with the user's free Gemini API key when one is saved.
            if (extractedSegments.isEmpty() && realVideoUri != null) {
                val geminiKey = aiSettings.value.geminiApiKey.trim()
                if (geminiKey.isNotEmpty()) {
                    _uiState.update { st ->
                        st.copy(
                            processing = st.processing.copy(
                                percent = 55,
                                isRunning = true,
                                statusDetail = "စာတန်းမတွေ့လို့ အသံကနေ စာသားပြောင်းနေသည် (Gemini)..."
                            )
                        )
                    }
                    val audioFile = MediaEngine.extractAudioToCacheFile(ctx, realVideoUri)
                    if (audioFile == null) {
                        sttError = "Video ထဲက အသံဖိုင် ထုတ်မရပါ။"
                    } else {
                        when (val res = GeminiTranscriber.transcribeAudioFile(audioFile, geminiKey)) {
                            is AiResponse.Success -> extractedSegments = res.data
                            is AiResponse.Error -> sttError = res.message
                        }
                        audioFile.delete()
                    }
                }
            }

            if (extractedSegments.isNotEmpty()) {
                _uiState.update { st ->
                    st.copy(
                        segments = extractedSegments,
                        processing = st.processing.copy(
                            percent = 100,
                            isRunning = false,
                            statusDetail = "Extracted ${extractedSegments.size} subtitle lines!"
                        )
                    )
                }
                if (autoContinueToTranslate) {
                    startTranslationPipeline()
                } else {
                    navigateTo(ScreenRoute.EDITOR)
                }
            } else {
                // Real video had no readable embedded/hardcoded text subtitles — be honest and let user import SRT or edit!
                _uiState.update { st ->
                    st.copy(
                        segments = emptyList(),
                        processing = st.processing.copy(
                            percent = 100,
                            isRunning = false,
                            hasError = true,
                            errorMessage = sttError,
                            statusDetail = sttError
                                ?: "ဒီဗီဒီယိုထဲမှာ စာတန်း (Subtitle) မတွေ့ပါ။ အသံကနေ စာသားပြောင်းရန် AI Engine မှာ Gemini API Key (အခမဲ့) ထည့်ပါ (သို့) SRT ဖိုင်ထည့်ပါ။"
                        ),
                        toastMessage = sttError
                            ?: "စာတန်းမတွေ့ပါ — AI Engine မှာ Gemini API Key ထည့်ပြီး အသံကနေ စာသားပြောင်းနိုင်ပါတယ်။"
                    )
                }
                delay(700)
                navigateTo(ScreenRoute.EDITOR)
            }
        }
    }

    fun startTranslationPipeline(overrideMode: AiEngineMode? = null) {
        if (_uiState.value.segments.isEmpty()) {
            showToast("ဘာသာပြန်ရန် စာတန်းမရှိသေးပါ။ Video ထည့်ပြီး စာတန်းထုတ်ပါ (သို့) SRT ဖိုင်ထည့်ပါ။")
            navigateTo(ScreenRoute.EDITOR)
            return
        }
        pipelineJob?.cancel()
        navigateTo(ScreenRoute.TRANSLATE)
        pipelineJob = viewModelScope.launch {
            val currentSegments = _uiState.value.segments
            val cfg = overrideMode?.let { aiSettings.value.copy(mode = it) } ?: aiSettings.value
            _uiState.update {
                it.copy(
                    processing = ProcessingState(
                        percent = 0,
                        stageLabel = "Prepare",
                        doneCount = 0,
                        remainingCount = currentSegments.size,
                        isRunning = true,
                        statusDetail = "Running via ${cfg.mode.label}",
                        hasError = false,
                        errorMessage = null
                    )
                )
            }
            val result = aiRepository.translateSegments(currentSegments, cfg) { done, total, stage ->
                val pct = if (total == 0) 100 else ((done * 100) / total).coerceIn(0, 100)
                _uiState.update { st ->
                    st.copy(
                        processing = st.processing.copy(
                            percent = pct,
                            stageLabel = stage,
                            doneCount = done,
                            remainingCount = (total - done).coerceAtLeast(0),
                            elapsedSeconds = st.processing.elapsedSeconds + 1
                        )
                    )
                }
            }
            when (result) {
                is AiResponse.Success -> {
                    _uiState.update { st ->
                        st.copy(
                            segments = result.data,
                            processing = st.processing.copy(
                                percent = 100,
                                isRunning = false,
                                lastEngineLabel = result.engineLabel,
                                showFirebaseNotice = result.isPlaceholderNotice,
                                hasError = false,
                                errorMessage = null
                            ),
                            toastMessage = result.engineLabel
                        )
                    }
                    persistCurrentProject("Translated")
                    delay(250)
                    if (cfg.autoGenerateVoice) {
                        startVoiceOverPipeline(autoOpenEditor = false)
                    } else {
                        navigateTo(ScreenRoute.EDITOR)
                    }
                }

                is AiResponse.Error -> {
                    _uiState.update { st ->
                        st.copy(
                            processing = st.processing.copy(
                                isRunning = false,
                                statusDetail = result.message,
                                hasError = true,
                                errorMessage = result.message
                            ),
                            toastMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun stopPipeline() {
        pipelineJob?.cancel()
        ttsEngine.stop()
        _uiState.update {
            it.copy(
                processing = it.processing.copy(isRunning = false, statusDetail = "Stopped by user"),
                isGeneratingVoiceOver = false
            )
        }
    }

    /**
     * Step 3 (Voice): Automatically merges the generated/translated Burmese script
     * and synthesizes REAL Burmese AI Voice MP3 (Edge Neural Nilar/Thiha -> Cloud Burmese MP3).
     */
    fun startVoiceOverPipeline(autoOpenEditor: Boolean = false) {
        pipelineJob?.cancel()
        val combinedScript = _uiState.value.segments
            .map { it.translatedText.ifBlank { it.sourceText }.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .ifBlank { _uiState.value.voiceScript }

        val activeVoice = ttsEngine.selectedVoice.value
        _uiState.update {
            it.copy(
                voiceScript = combinedScript,
                isGeneratingVoiceOver = true,
                voiceOverProgress = 12,
                voiceOverStatus = "Free Burmese AI Voice (${activeVoice.shortLabel}) ဖြင့် အသံထုတ်နေသည်..."
            )
        }
        navigateTo(ScreenRoute.VOICE_GEN)

        pipelineJob = viewModelScope.launch {
            delay(150)
            _uiState.update {
                it.copy(
                    voiceOverProgress = 38,
                    voiceOverStatus = "Synthesizing ${activeVoice.burmeseLabel} (phone voice pack မလိုပါ)..."
                )
            }
            val fileBase = "MyaRecap_VO_${System.currentTimeMillis() / 1000}"
            var finished = false
            var outPath: String? = null
            var usedEngine: String? = null
            ttsEngine.exportVoiceAudio(
                text = combinedScript,
                pitch = _uiState.value.voicePitch,
                rate = _uiState.value.voiceRate,
                fileBaseName = fileBase,
                voiceOption = activeVoice
            ) { saved, engineLabel ->
                outPath = saved
                usedEngine = engineLabel
                finished = true
            }

            // Wait smoothly up to ~35s for online Burmese AI MP3 synthesis
            var ticks = 0
            while (!finished && ticks < 175) {
                delay(200)
                ticks++
                val nextPct = (38 + (ticks / 3)).coerceAtMost(95)
                _uiState.update { it.copy(voiceOverProgress = nextPct) }
            }

            val finalMsg = if (outPath != null) {
                "မြန်မာ AI အသံဖိုင် သိမ်းဆည်းပြီးပါပြီ!\n$outPath (${usedEngine ?: "AI MP3"})"
            } else {
                "အသံဖိုင်ထုတ်မရသေးပါ — အင်တာနက် / VPN ဖွင့်ပြီး \"ပြန်ထုတ်မယ်\" သို့မဟုတ် \"နားဆင်မယ်\" ကို နှိပ်စမ်းပါ။"
            }

            _uiState.update {
                it.copy(
                    isGeneratingVoiceOver = false,
                    voiceOverProgress = 100,
                    voiceOverSavedPath = outPath,
                    voiceOverStatus = finalMsg,
                    voiceExportMessage = outPath?.let { p -> "Saved MP3: $p (${usedEngine ?: "AI"})" }
                        ?: "Internet / VPN စစ်ဆေးပြီး ပြန်ထုတ်ပေးပါ။"
                )
            }
            if (autoOpenEditor) {
                delay(350)
                navigateTo(ScreenRoute.EDITOR)
            }
        }
    }

    fun importSrtUri(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val raw = SrtUtils.readTextFromUri(ctx, uri)
            val parsed = SrtUtils.parseSrt(raw)
            if (parsed.isEmpty()) {
                showToast("SRT ဖိုင်အတွင်း အချိန်မှတ်စာတန်း ရှာမတွေ့ပါ။")
            } else {
                _uiState.update { it.copy(segments = parsed, toastMessage = "${parsed.size} subtitle lines imported!") }
            }
        }
    }

    fun updateSegmentTranslation(id: Int, newText: String) {
        _uiState.update { st ->
            st.copy(segments = st.segments.map { if (it.id == id) it.copy(translatedText = newText) else it })
        }
    }

    fun updateSegmentSource(id: Int, newText: String) {
        _uiState.update { st ->
            st.copy(segments = st.segments.map { if (it.id == id) it.copy(sourceText = newText) else it })
        }
    }

    fun addSubtitleSegment() {
        _uiState.update { st ->
            val lastEnd = st.segments.maxOfOrNull { it.endMs } ?: 0L
            val nextId = (st.segments.maxOfOrNull { it.id } ?: 0) + 1
            st.copy(
                segments = st.segments + SubtitleSegment(
                    id = nextId,
                    startMs = lastEnd + 200L,
                    endMs = lastEnd + 4200L,
                    sourceText = "New subtitle line",
                    translatedText = "စာတန်းအသစ် ရေးပါ"
                )
            )
        }
    }

    fun deleteSubtitleSegment(id: Int) {
        _uiState.update { st ->
            st.copy(segments = st.segments.filterNot { it.id == id })
        }
    }

    fun exportCurrentSrt() {
        val ctx = getApplication<Application>()
        val st = _uiState.value
        viewModelScope.launch {
            val content = SrtUtils.generateSrt(st.segments, useTranslated = true)
            val path = MediaEngine.exportSrtToDocuments(ctx, content, st.projectTitle.replace(" ", "_"))
            showToast(path?.let { "SRT saved to $it" } ?: "Could not save SRT file")
        }
    }

    // Editor Actions
    fun setEditorTab(tab: EditorToolTab) {
        if (tab == EditorToolTab.COVER) {
            navigateTo(ScreenRoute.COVER)
        } else {
            _uiState.update { it.copy(activeEditorTab = tab) }
        }
    }

    fun updateVisual(transform: (VisualSettings) -> VisualSettings) {
        _uiState.update { it.copy(visual = transform(it.visual)) }
    }

    fun addBlurBox() {
        _uiState.update { st ->
            val nextId = (st.blurBoxes.maxOfOrNull { it.id } ?: 0) + 1
            val offsetY = (0.72f - (st.blurBoxes.size * 0.12f)).coerceAtLeast(0.18f)
            val boxes = st.blurBoxes + BlurBox(id = nextId, yFraction = offsetY)
            st.copy(blurBoxes = boxes, activeBlurIndex = boxes.lastIndex)
        }
    }

    fun removeActiveBlurBox() {
        _uiState.update { st ->
            if (st.blurBoxes.size <= 1) st
            else {
                val updated = st.blurBoxes.filterIndexed { i, _ -> i != st.activeBlurIndex }
                st.copy(blurBoxes = updated, activeBlurIndex = st.activeBlurIndex.coerceAtMost(updated.lastIndex))
            }
        }
    }

    fun selectBlurIndex(idx: Int) {
        _uiState.update { it.copy(activeBlurIndex = idx.coerceIn(0, (it.blurBoxes.size - 1).coerceAtLeast(0))) }
    }

    fun updateActiveBlur(transform: (BlurBox) -> BlurBox) {
        _uiState.update { st ->
            val boxes = st.blurBoxes.mapIndexed { i, box ->
                if (i == st.activeBlurIndex) transform(box) else box
            }
            st.copy(blurBoxes = boxes)
        }
    }

    // Cover Actions
    fun updateCover(transform: (CoverConfig) -> CoverConfig) {
        _uiState.update { it.copy(cover = transform(it.cover)) }
    }

    fun saveCoverToGallery() {
        val ctx = getApplication<Application>()
        val st = _uiState.value
        viewModelScope.launch {
            val frame = st.extractedFrames.getOrNull(st.cover.selectedFrameIndex)?.second
            val bmp = MediaEngine.renderCoverBitmap(frame, st.cover)
            val name = "MyaRecap_Cover_${System.currentTimeMillis() / 1000}.png"
            val path = MediaEngine.exportCoverPng(ctx, bmp, name)
            showToast(path?.let { "Cover saved to $it" } ?: "Cover export failed")
        }
    }

    // Export Flow
    fun startExport() {
        exportJob?.cancel()
        navigateTo(ScreenRoute.EXPORT_RENDER)
        val ctx = getApplication<Application>()
        val st = _uiState.value
        val cfg = aiSettings.value

        exportJob = viewModelScope.launch {
            _uiState.update { it.copy(exportProgress = 10, exportStatusMessage = "Initializing media muxer...") }
            delay(200)
            val sourceUri = st.videoMeta.uriString?.takeIf { it.startsWith("content://") }?.toUri()
            val safeBase = "MyaRecap_${System.currentTimeMillis() / 1000}"

            val (savedVideoPath, savedSrtPath) = MediaEngine.exportVideoPackageToGallery(
                context = ctx,
                sourceUri = sourceUri,
                baseName = safeBase,
                segments = st.segments
            ) { pct, msg ->
                _uiState.update { it.copy(exportProgress = pct, exportStatusMessage = msg) }
            }

            // Export Cover PNG too
            val frame = st.extractedFrames.getOrNull(st.cover.selectedFrameIndex)?.second
            val coverBmp = MediaEngine.renderCoverBitmap(frame, st.cover)
            val coverPath = MediaEngine.exportCoverPng(ctx, coverBmp, "${safeBase}_cover.png")

            // Generate Caption & Hashtags via AiRepository
            val capRes = aiRepository.generateCaptionAndHashtags(
                st.projectTitle,
                st.segments.joinToString(" ") { it.translatedText },
                cfg
            )
            val (caption, tags, isSample) = when (capRes) {
                is AiResponse.Success -> Triple(capRes.data.first, capRes.data.second, capRes.isPlaceholderNotice)
                is AiResponse.Error -> {
                    val p = MyanmarOfflineGlossary.buildOfflineCaption(st.projectTitle)
                    Triple(p.first, p.second, true)
                }
            }

            val result = ExportResult(
                fileName = "${safeBase}.mp4",
                savedLocation = savedVideoPath ?: "Documents/MyaRecap (SRT + Cover saved)",
                resolution = "${st.videoMeta.width} × ${st.videoMeta.height}",
                durationLabel = SrtUtils.formatShortTime(st.videoMeta.durationMs),
                fileSizeLabel = MediaEngine.formatBytes(st.videoMeta.fileSizeBytes),
                caption = caption,
                hashtags = tags,
                srtSavedPath = savedSrtPath,
                coverSavedPath = coverPath,
                videoUriString = st.videoMeta.uriString,
                isNoticeSampleAi = isSample
            )
            _uiState.update {
                it.copy(
                    exportProgress = 100,
                    exportResult = result,
                    generatedCaption = caption,
                    generatedHashtags = tags
                )
            }
            persistCurrentProject("Exported")
            navigateTo(ScreenRoute.EXPORT_RESULT)
        }
    }

    // Voice Studio Actions
    fun updateVoiceScript(text: String) = _uiState.update { it.copy(voiceScript = text) }
    fun updateVoicePitch(p: Float) = _uiState.update { it.copy(voicePitch = p) }
    fun updateVoiceRate(r: Float) = _uiState.update { it.copy(voiceRate = r) }
    fun updateVoiceStyle(style: String) = _uiState.update {
        val (p, r) = when (style) {
            "Narrator" -> 0.95f to 0.95f
            "Energetic" -> 1.12f to 1.15f
            "Calm" -> 0.90f to 0.85f
            else -> 1.0f to 1.0f
        }
        it.copy(voiceStyle = style, voicePitch = p, voiceRate = r)
    }

    fun exportVoiceWav() {
        val st = _uiState.value
        val voice = ttsEngine.selectedVoice.value
        _uiState.update { it.copy(voiceExportMessage = "Generating Burmese AI MP3 (${voice.shortLabel})...") }
        ttsEngine.exportVoiceAudio(
            text = st.voiceScript,
            pitch = st.voicePitch,
            rate = st.voiceRate,
            fileBaseName = "MyaRecap_Voice_${System.currentTimeMillis() / 1000}",
            voiceOption = voice
        ) { savedPath, engineLabel ->
            if (savedPath != null) exportCurrentSrt()
            _uiState.update {
                it.copy(
                    voiceExportMessage = savedPath?.let { p -> "Saved MP3 + SRT subtitle: $p (${engineLabel ?: "AI"})" }
                        ?: "Internet / VPN ဖွင့်ပြီး ပြန်စမ်းပေးပါ။"
                )
            }
        }
    }

    /** Recap script -> Voice Studio + timed subtitle segments so SRT matches the voice. */
    fun sendRecapToVoiceStudio(text: String) {
        val lines = text.replace("\r\n", "\n")
            .split(Regex("(?<=[။\\n.!?])"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        var cursorMs = 0L
        val timed = lines.mapIndexed { i, line ->
            val durMs = (line.length * 85L).coerceIn(1400L, 9000L)
            val seg = SubtitleSegment(i + 1, cursorMs, cursorMs + durMs, line, line)
            cursorMs += durMs + 120L
            seg
        }
        _uiState.update { it.copy(voiceScript = text, segments = timed) }
        navigateTo(ScreenRoute.VOICE_STUDIO)
    }

    fun sendSubtitlesToVoiceStudio() {
        val merged = _uiState.value.segments.joinToString("\n") { it.translatedText.ifBlank { it.sourceText } }
        _uiState.update { it.copy(voiceScript = merged) }
        navigateTo(ScreenRoute.VOICE_STUDIO)
    }

    // Long Recap Actions
    fun updateRecapNotes(text: String) = _uiState.update { it.copy(recapNotes = text) }
    fun updateRecapTone(tone: String) = _uiState.update { it.copy(recapTone = tone) }
    fun updateRecapMinutes(min: Int) = _uiState.update { it.copy(recapMinutes = min) }

    fun generateRecapScript() {
        val st = _uiState.value
        val cfg = aiSettings.value
        val transcript = st.segments.joinToString("\n") { seg ->
            seg.translatedText.ifBlank { seg.sourceText }
        }.trim()
        val source = buildString {
            if (transcript.isNotBlank()) {
                appendLine("Video transcript:")
                appendLine(transcript)
            }
            if (st.recapNotes.isNotBlank()) {
                appendLine("Extra notes:")
                appendLine(st.recapNotes.trim())
            }
        }.trim()
        if (source.isBlank()) {
            showToast("အရင် Video ထည့်ပြီး စာတန်း/Transcript ထုတ်ပါ (သို့) ဇာတ်လမ်းမှတ်စု ရေးထည့်ပါ။")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(recapLoading = true) }
            when (val res = aiRepository.generateRecapScript(source, st.recapTone, st.recapMinutes, cfg)) {
                is AiResponse.Success -> _uiState.update {
                    it.copy(recapLoading = false, recapOutput = res.data, toastMessage = res.engineLabel)
                }

                is AiResponse.Error -> _uiState.update {
                    it.copy(recapLoading = false, toastMessage = res.message)
                }
            }
        }
    }

    // Caption & Hashtags Studio
    fun updateCaptionTitle(t: String) = _uiState.update { it.copy(captionTitle = t) }
    fun generateCaptionForTool() {
        val st = _uiState.value
        val cfg = aiSettings.value
        viewModelScope.launch {
            _uiState.update { it.copy(captionLoading = true) }
            when (val res = aiRepository.generateCaptionAndHashtags(st.captionTitle, st.recapOutput.ifBlank { st.voiceScript }, cfg)) {
                is AiResponse.Success -> _uiState.update {
                    it.copy(
                        captionLoading = false,
                        generatedCaption = res.data.first,
                        generatedHashtags = res.data.second,
                        toastMessage = res.engineLabel
                    )
                }

                is AiResponse.Error -> _uiState.update {
                    it.copy(captionLoading = false, toastMessage = res.message)
                }
            }
        }
    }

    // Split Video Tool (real MediaExtractor + MediaMuxer)
    fun updateSplitDuration(seconds: Int) {
        _uiState.update { it.copy(splitState = it.splitState.copy(segmentDurationSec = seconds)) }
    }

    fun runLosslessVideoSplit(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val meta = MediaEngine.extractVideoMetadata(ctx, uri)
            _uiState.update {
                it.copy(
                    videoMeta = meta,
                    splitState = it.splitState.copy(isSplitting = true, progress = 0f, savedClips = emptyList(), status = "Starting lossless split...")
                )
            }
            val clips = MediaEngine.splitVideoLossless(
                context = ctx,
                sourceUri = uri,
                segmentDurationSec = _uiState.value.splitState.segmentDurationSec,
                totalDurationMs = meta.durationMs
            ) { progress, label ->
                _uiState.update {
                    it.copy(splitState = it.splitState.copy(progress = progress, status = label))
                }
            }
            _uiState.update {
                it.copy(
                    splitState = it.splitState.copy(
                        isSplitting = false,
                        progress = 1f,
                        savedClips = clips,
                        status = if (clips.isNotEmpty()) "${clips.size} clips saved to Movies/MyaRecap!" else "Could not split video on this device."
                    )
                )
            }
        }
    }

    // Audio Extractor Tool (real MediaExtractor + MediaMuxer)
    fun extractAudioFromVideo(uri: Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val meta = MediaEngine.extractVideoMetadata(ctx, uri)
            _uiState.update { it.copy(videoMeta = meta, audioExtractStatus = "Extracting audio track...") }
            val out = MediaEngine.extractAudioTrackLossless(ctx, uri, meta.displayName)
            _uiState.update {
                it.copy(
                    audioExtractStatus = out?.let { name -> "Saved to Music/MyaRecap/$name" }
                        ?: "No compatible audio track found in video."
                )
            }
        }
    }

    // Room Project Actions
    fun persistCurrentProject(statusLabel: String = "Draft") {
        val st = _uiState.value
        viewModelScope.launch {
            val id = repository.saveProject(
                ProjectEntity(
                    id = st.activeProjectId,
                    title = st.projectTitle,
                    toolType = st.selectedTool.name,
                    videoUriString = st.videoMeta.uriString,
                    videoFileName = st.videoMeta.displayName,
                    durationMs = st.videoMeta.durationMs,
                    width = st.videoMeta.width,
                    height = st.videoMeta.height,
                    fileSizeBytes = st.videoMeta.fileSizeBytes,
                    segmentsJson = SrtUtils.toJson(st.segments),
                    caption = st.generatedCaption,
                    hashtags = st.generatedHashtags,
                    coverHeadline = st.cover.headline,
                    coverHighlight = st.cover.highlight,
                    status = statusLabel
                )
            )
            _uiState.update { it.copy(activeProjectId = id) }
        }
    }

    fun reopenProject(project: ProjectEntity) {
        val segments = SrtUtils.fromJson(project.segmentsJson)
        val tool = ToolType.entries.find { it.name == project.toolType } ?: ToolType.SUBTITLES
        _uiState.update {
            it.copy(
                activeProjectId = project.id,
                projectTitle = project.title,
                selectedTool = tool,
                videoMeta = VideoMetadataInfo(
                    displayName = project.videoFileName,
                    uriString = project.videoUriString,
                    width = project.width,
                    height = project.height,
                    durationMs = project.durationMs,
                    fileSizeBytes = project.fileSizeBytes,
                    isSampleDemo = project.videoUriString == null
                ),
                segments = segments,
                generatedCaption = project.caption,
                generatedHashtags = project.hashtags,
                cover = it.cover.copy(
                    headline = project.coverHeadline,
                    highlight = project.coverHighlight
                )
            )
        }
        navigateTo(ScreenRoute.EDITOR)
    }

    fun duplicateProject(project: ProjectEntity) {
        viewModelScope.launch {
            repository.duplicate(project)
            showToast("Project duplicated")
        }
    }

    fun deleteProject(project: ProjectEntity) {
        viewModelScope.launch {
            repository.delete(project.id)
            showToast("Project deleted")
        }
    }

    override fun onCleared() {
        super.onCleared()
        ttsEngine.release()
    }
}
