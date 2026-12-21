package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.AppTab
import com.example.data.model.ScreenRoute
import com.example.ui.components.StudioBottomNavBar
import com.example.ui.screens.AiEngineScreen
import com.example.ui.screens.AudioExtractorScreen
import com.example.ui.screens.AutoTranslateScreen
import com.example.ui.screens.AutoVoiceScreen
import com.example.ui.screens.CaptionStudioScreen
import com.example.ui.screens.CoverScreen
import com.example.ui.screens.EditorScreen
import com.example.ui.screens.ExportRenderScreen
import com.example.ui.screens.ExportResultScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ImportScreen
import com.example.ui.screens.LongRecapScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.SplitVideoScreen
import com.example.ui.screens.SrtTranslatorScreen
import com.example.ui.screens.ToolsDirectoryScreen
import com.example.ui.screens.TranscriptScreen
import com.example.ui.screens.VoiceStudioScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioLime
import com.example.ui.theme.StudioSurfaceHigh
import com.example.viewmodel.StudioViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        setContent {
            MyApplicationTheme {
                MyaRecapApp()
            }
        }
    }
}

@Composable
fun MyaRecapApp(viewModel: StudioViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val aiSettings by viewModel.aiSettings.collectAsStateWithLifecycle()
    val savedProjects by viewModel.savedProjects.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(StudioBg)) {
        when (uiState.currentRoute) {
            ScreenRoute.MAIN -> {
                Scaffold(
                    containerColor = StudioBg,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    bottomBar = {
                        StudioBottomNavBar(
                            currentTab = uiState.currentTab,
                            onSelectTab = viewModel::selectTab
                        )
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(StudioBg)
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .padding(innerPadding)
                    ) {
                        when (uiState.currentTab) {
                            AppTab.HOME -> HomeScreen(
                                aiSettings = aiSettings,
                                onToolClick = viewModel::openTool,
                                onOpenAiEngine = { viewModel.selectTab(AppTab.AI_ENGINE) }
                            )

                            AppTab.PROJECTS -> ProjectsScreen(
                                projects = savedProjects,
                                onOpenProject = viewModel::reopenProject,
                                onDuplicateProject = viewModel::duplicateProject,
                                onDeleteProject = viewModel::deleteProject
                            )

                            AppTab.AI_ENGINE -> AiEngineScreen(
                                settings = aiSettings,
                                testStatus = uiState.aiTestStatus,
                                testIsError = uiState.aiTestIsError,
                                isTesting = uiState.isTestingAi,
                                freeServerResults = uiState.freeServerResults,
                                isTestingFreeServers = uiState.isTestingFreeServers,
                                ttsEngine = viewModel.ttsEngine,
                                onSaveSettings = viewModel::updateAiSettings,
                                onTestLocalServer = viewModel::testLocalAiServer,
                                onTestFreeServers = viewModel::testFreeServers
                            )

                            AppTab.TOOLS -> ToolsDirectoryScreen(
                                onToolClick = viewModel::openTool
                            )
                        }
                    }
                }
            }

            ScreenRoute.IMPORT -> ImportScreen(
                selectedTool = uiState.selectedTool,
                aiSettings = aiSettings,
                onToggleOneTapAuto = { enabled ->
                    viewModel.updateAiSettings(aiSettings.copy(oneTapAuto = enabled))
                },
                onToggleAutoVoice = { enabled ->
                    viewModel.updateAiSettings(aiSettings.copy(autoGenerateVoice = enabled))
                },
                onVideoSelected = viewModel::handleVideoPicked,
                onVideoLinkSubmitted = viewModel::startVideoLinkImport,
                onStartDemo = viewModel::startDemoSubtitleProject,
                onBack = viewModel::navigateBack
            )

            ScreenRoute.TRANSCRIPT -> TranscriptScreen(
                videoMeta = uiState.videoMeta,
                waveformPeaks = uiState.waveformPeaks,
                processing = uiState.processing,
                onContinueInBackground = { viewModel.selectTab(AppTab.PROJECTS) },
                onStop = viewModel::stopPipeline,
                onSkipToEditor = { viewModel.navigateTo(ScreenRoute.EDITOR) }
            )

            ScreenRoute.TRANSLATE -> AutoTranslateScreen(
                aiSettings = aiSettings,
                waveformPeaks = uiState.waveformPeaks,
                processing = uiState.processing,
                onRetryFreeCloud = viewModel::retryWithFreeCloud,
                onOpenAiEngine = { viewModel.selectTab(AppTab.AI_ENGINE) },
                onStop = {
                    viewModel.stopPipeline()
                    viewModel.navigateTo(ScreenRoute.EDITOR)
                }
            )

            ScreenRoute.VOICE_GEN -> AutoVoiceScreen(
                script = uiState.voiceScript,
                waveformPeaks = uiState.waveformPeaks,
                progress = uiState.voiceOverProgress,
                status = uiState.voiceOverStatus,
                savedPath = uiState.voiceOverSavedPath,
                isGenerating = uiState.isGeneratingVoiceOver,
                pitch = uiState.voicePitch,
                rate = uiState.voiceRate,
                ttsEngine = viewModel.ttsEngine,
                onScriptChange = viewModel::updateVoiceScript,
                onRegenerateVoice = { viewModel.startVoiceOverPipeline(autoOpenEditor = false) },
                onContinueToEditor = { viewModel.navigateTo(ScreenRoute.EDITOR) },
                onBack = { viewModel.navigateTo(ScreenRoute.EDITOR) }
            )

            ScreenRoute.EDITOR -> EditorScreen(
                projectTitle = uiState.projectTitle,
                videoMeta = uiState.videoMeta,
                segments = uiState.segments,
                blurBoxes = uiState.blurBoxes,
                activeBlurIndex = uiState.activeBlurIndex,
                visual = uiState.visual,
                activeEditorTab = uiState.activeEditorTab,
                onSelectEditorTab = viewModel::setEditorTab,
                onUpdateVisual = viewModel::updateVisual,
                onAddBlurBox = viewModel::addBlurBox,
                onRemoveBlurBox = viewModel::removeActiveBlurBox,
                onSelectBlurIndex = viewModel::selectBlurIndex,
                onUpdateActiveBlur = viewModel::updateActiveBlur,
                onUpdateSegmentText = viewModel::updateSegmentTranslation,
                onAddSegment = viewModel::addSubtitleSegment,
                onDeleteSegment = viewModel::deleteSubtitleSegment,
                onExportSrt = viewModel::exportCurrentSrt,
                onSendToVoiceStudio = viewModel::sendSubtitlesToVoiceStudio,
                voiceOverSavedPath = uiState.voiceOverSavedPath,
                onPreviewVoiceOver = {
                    val script = uiState.segments.joinToString("\n") { it.translatedText.ifBlank { it.sourceText } }
                        .ifBlank { uiState.voiceScript }
                    viewModel.ttsEngine.speak(script, uiState.voicePitch, uiState.voiceRate)
                },
                onRegenerateVoiceOver = { viewModel.startVoiceOverPipeline(autoOpenEditor = false) },
                onStartExport = viewModel::startExport,
                onBack = { viewModel.selectTab(AppTab.HOME) }
            )

            ScreenRoute.COVER -> CoverScreen(
                cover = uiState.cover,
                extractedFrames = uiState.extractedFrames,
                onUpdateCover = viewModel::updateCover,
                onSaveCoverPng = viewModel::saveCoverToGallery,
                onBack = viewModel::navigateBack
            )

            ScreenRoute.EXPORT_RENDER -> ExportRenderScreen(
                progress = uiState.exportProgress,
                statusMessage = uiState.exportStatusMessage,
                videoMeta = uiState.videoMeta,
                onBack = viewModel::navigateBack
            )

            ScreenRoute.EXPORT_RESULT -> {
                val result = uiState.exportResult
                if (result != null) {
                    ExportResultScreen(
                        result = result,
                        coverFrame = uiState.extractedFrames.getOrNull(uiState.cover.selectedFrameIndex)?.second,
                        onCopyCaption = { viewModel.showToast("Caption & hashtags copied!") },
                        onDoneHome = { viewModel.selectTab(AppTab.HOME) }
                    )
                } else {
                    LaunchedEffect(Unit) {
                        viewModel.selectTab(AppTab.HOME)
                    }
                }
            }

            ScreenRoute.VOICE_STUDIO -> VoiceStudioScreen(
                script = uiState.voiceScript,
                pitch = uiState.voicePitch,
                rate = uiState.voiceRate,
                style = uiState.voiceStyle,
                exportMessage = uiState.voiceExportMessage,
                ttsEngine = viewModel.ttsEngine,
                onScriptChange = viewModel::updateVoiceScript,
                onPitchChange = viewModel::updateVoicePitch,
                onRateChange = viewModel::updateVoiceRate,
                onStyleChange = viewModel::updateVoiceStyle,
                onExportWav = viewModel::exportVoiceWav,
                onBack = viewModel::navigateBack
            )

            ScreenRoute.SRT_TRANSLATOR -> SrtTranslatorScreen(
                segments = uiState.segments,
                aiSettings = aiSettings,
                onImportSrt = viewModel::importSrtUri,
                onTranslateAll = { viewModel.startTranslationPipeline() },
                onUpdateTranslation = viewModel::updateSegmentTranslation,
                onAddSegment = viewModel::addSubtitleSegment,
                onExportSrt = viewModel::exportCurrentSrt,
                onOpenEditor = { viewModel.navigateTo(ScreenRoute.EDITOR) },
                onBack = viewModel::navigateBack
            )

            ScreenRoute.LONG_RECAP -> LongRecapScreen(
                notes = uiState.recapNotes,
                tone = uiState.recapTone,
                minutes = uiState.recapMinutes,
                outputScript = uiState.recapOutput,
                loading = uiState.recapLoading,
                aiSettings = aiSettings,
                onNotesChange = viewModel::updateRecapNotes,
                onToneChange = viewModel::updateRecapTone,
                onMinutesChange = viewModel::updateRecapMinutes,
                onGenerate = viewModel::generateRecapScript,
                onSendToVoice = { text -> viewModel.sendRecapToVoiceStudio(text) },
                onBack = viewModel::navigateBack
            )

            ScreenRoute.SPLIT_VIDEO -> SplitVideoScreen(
                splitState = uiState.splitState,
                onSelectDuration = viewModel::updateSplitDuration,
                onPickVideoAndSplit = viewModel::runLosslessVideoSplit,
                onBack = viewModel::navigateBack
            )

            ScreenRoute.CAPTION_STUDIO -> CaptionStudioScreen(
                title = uiState.captionTitle,
                caption = uiState.generatedCaption,
                hashtags = uiState.generatedHashtags,
                loading = uiState.captionLoading,
                onTitleChange = viewModel::updateCaptionTitle,
                onGenerate = viewModel::generateCaptionForTool,
                onCopied = { viewModel.showToast("Caption & hashtags copied!") },
                onBack = viewModel::navigateBack
            )

            ScreenRoute.AUDIO_EXTRACTOR -> AudioExtractorScreen(
                status = uiState.audioExtractStatus,
                onPickVideo = viewModel::extractAudioFromVideo,
                onBack = viewModel::navigateBack
            )
        }

        // Single global bottom-anchored SnackbarHost (never overlaps the status bar!)
        val bottomExtra = if (uiState.currentRoute == ScreenRoute.MAIN) 82.dp else 18.dp
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 14.dp, end = 14.dp, bottom = bottomExtra)
        ) { data ->
            Surface(
                color = StudioSurfaceHigh,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, StudioLime.copy(alpha = 0.55f)),
                shadowElevation = 6.dp
            ) {
                Snackbar(
                    containerColor = StudioSurfaceHigh,
                    contentColor = StudioInk,
                    actionContentColor = StudioLime,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = data.visuals.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInk
                    )
                }
            }
        }
    }
}
