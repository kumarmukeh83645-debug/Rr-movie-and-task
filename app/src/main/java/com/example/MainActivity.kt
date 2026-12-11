package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.OndemandVideo
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.signOutUser
import com.example.core.configureAppCheck
import com.example.data.local.UiPreferencesStore
import com.example.data.repository.VoxRepository
import com.example.studio.StudioVoicePickerTarget
import com.example.studio.toVoiceProfile
import com.example.ui.HistoryUiState
import com.example.ui.MainNavTab
import com.example.ui.VoicesSubMode
import com.example.ui.VoxStudioViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.components.ExportFormatDialog
import com.example.ui.components.MiniPlayerBar
import com.example.ui.screens.CloneScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.screens.VideoEditorScreen
import com.example.ui.screens.VoiceLibrarySheet
import com.example.ui.screens.VoicesScreen
import com.example.ui.strings.AppLanguage
import com.example.ui.strings.UiStrings
import com.example.ui.strings.stringsFor
import com.example.ui.theme.VoxStudioTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        setContent {
            val context = LocalContext.current
            val prefsStore = remember { UiPreferencesStore(context.applicationContext) }
            val isDarkMode by prefsStore.darkModeFlow.collectAsStateWithLifecycle(initialValue = false)
            val uiLanguage by prefsStore.uiLanguageFlow.collectAsStateWithLifecycle(initialValue = AppLanguage.ENGLISH)
            val isDemoMode by prefsStore.demoModeFlow.collectAsStateWithLifecycle(initialValue = false)
            val quotaSaverMode by prefsStore.quotaSaverFlow.collectAsStateWithLifecycle(initialValue = true)
            val scope = rememberCoroutineScope()
            val strings = remember(uiLanguage) { stringsFor(uiLanguage) }

            VoxStudioTheme(darkTheme = isDarkMode) {
                VoxAppRoot(
                    strings = strings,
                    isDarkMode = isDarkMode,
                    uiLanguage = uiLanguage,
                    isDemoMode = isDemoMode,
                    quotaSaverMode = quotaSaverMode,
                    onSetDarkMode = { enabled ->
                        scope.launch { prefsStore.setDarkMode(enabled) }
                    },
                    onSetUiLanguage = { lang ->
                        scope.launch { prefsStore.setUiLanguage(lang) }
                    },
                    onSetDemoMode = { enabled ->
                        scope.launch { prefsStore.setDemoMode(enabled) }
                    },
                    onSetQuotaSaver = { enabled ->
                        scope.launch { prefsStore.setQuotaSaver(enabled) }
                    },
                )
            }
        }
    }
}

@Composable
private fun VoxAppRoot(
    strings: UiStrings,
    isDarkMode: Boolean,
    uiLanguage: AppLanguage,
    isDemoMode: Boolean,
    quotaSaverMode: Boolean,
    onSetDarkMode: (Boolean) -> Unit,
    onSetUiLanguage: (AppLanguage) -> Unit,
    onSetDemoMode: (Boolean) -> Unit,
    onSetQuotaSaver: (Boolean) -> Unit,
) {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null && !isDemoMode) {
        AuthScreen(
            strings = strings,
            isDarkMode = isDarkMode,
            uiLanguage = uiLanguage,
            onToggleTheme = { onSetDarkMode(!isDarkMode) },
            onToggleLanguage = {
                val next = if (uiLanguage == AppLanguage.ENGLISH) AppLanguage.HINDI else AppLanguage.ENGLISH
                onSetUiLanguage(next)
            },
            onAuthSuccess = {
                onSetDemoMode(false)
                currentUser = Firebase.auth.currentUser
            },
            onDemoLogin = { onSetDemoMode(true) },
        )
    } else {
        val activeUid = user?.uid ?: com.example.data.repository.DEMO_LOCAL_USER_ID
        val effectiveDemoMode = user == null && isDemoMode
        key(activeUid) {
            VoxStudioShell(
                currentUserId = activeUid,
                userEmail = user?.email,
                isDemoMode = effectiveDemoMode,
                quotaSaverMode = quotaSaverMode,
                strings = strings,
                isDarkMode = isDarkMode,
                uiLanguage = uiLanguage,
                onSetDarkMode = onSetDarkMode,
                onSetUiLanguage = onSetUiLanguage,
                onSetQuotaSaver = onSetQuotaSaver,
                onExitDemoMode = { onSetDemoMode(false) },
            )
        }
    }
}

@Composable
private fun VoxStudioShell(
    currentUserId: String,
    userEmail: String?,
    isDemoMode: Boolean,
    quotaSaverMode: Boolean,
    strings: UiStrings,
    isDarkMode: Boolean,
    uiLanguage: AppLanguage,
    onSetDarkMode: (Boolean) -> Unit,
    onSetUiLanguage: (AppLanguage) -> Unit,
    onSetQuotaSaver: (Boolean) -> Unit,
    onExitDemoMode: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    val viewModel: VoxStudioViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                VoxStudioViewModel(
                    repository = VoxRepository(app),
                    appContext = app,
                    currentUserId = currentUserId,
                    initialQuotaSaver = quotaSaverMode,
                )
            }
        },
    )

    LaunchedEffect(quotaSaverMode) {
        viewModel.syncQuotaSaverFromPrefs(quotaSaverMode)
    }

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val quotaSnapshot by viewModel.quotaSnapshot.collectAsStateWithLifecycle()
    val deviceTtsState by viewModel.deviceTtsState.collectAsStateWithLifecycle()
    val savedSampleIds by viewModel.savedSampleIds.collectAsStateWithLifecycle()
    val historyState by viewModel.historyState.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val cloneState by viewModel.studioTools.cloneState.collectAsStateWithLifecycle()
    val recordingState by viewModel.studioTools.liveRecordingState.collectAsStateWithLifecycle()
    val clonedVoices by viewModel.studioTools.clonedVoices.collectAsStateWithLifecycle()
    val studioToolsState by viewModel.studioTools.studioState.collectAsStateWithLifecycle()
    val generatedSfxHistory by viewModel.studioTools.generatedSfxHistory.collectAsStateWithLifecycle()
    val videoEditorState by viewModel.videoEditor.state.collectAsStateWithLifecycle()
    val proRecordingState by viewModel.proStudio.recordingState.collectAsStateWithLifecycle()
    val designedVoiceEntities by viewModel.proStudio.designedVoices.collectAsStateWithLifecycle()
    val designedVoiceProfiles = remember(designedVoiceEntities) { designedVoiceEntities.map { it.toVoiceProfile() } }
    val clonedVoiceProfiles = remember(clonedVoices) { clonedVoices.map { it.toVoiceProfile() } }
    val savedLongFormProjects by viewModel.proStudio.savedLongFormProjects.collectAsStateWithLifecycle()
    val voiceChangerState by viewModel.proStudio.voiceChangerState.collectAsStateWithLifecycle()
    val voiceDesignerState by viewModel.proStudio.voiceDesignerState.collectAsStateWithLifecycle()
    val scribeState by viewModel.proStudio.scribeState.collectAsStateWithLifecycle()
    val dubbingState by viewModel.proStudio.dubbingState.collectAsStateWithLifecycle()
    val longFormState by viewModel.proStudio.longFormState.collectAsStateWithLifecycle()
    val agentState by viewModel.proStudio.agentState.collectAsStateWithLifecycle()
    val studioVoicePickerTarget by viewModel.proStudio.studioVoicePickerTarget.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    // Back handling when on non-home tab or voice picker sheet is open
    BackHandler(enabled = studioVoicePickerTarget != null || uiState.voicePickerTarget != null || uiState.activeTab != MainNavTab.VOICES) {
        when {
            studioVoicePickerTarget != null -> viewModel.proStudio.closeStudioVoicePicker()
            uiState.voicePickerTarget != null -> viewModel.closeVoicePicker()
            uiState.activeTab != MainNavTab.VOICES -> viewModel.selectTab(MainNavTab.VOICES)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            StudioTopBar(
                title = strings.appTitle,
                quotaSnapshot = quotaSnapshot,
                isDarkMode = isDarkMode,
                uiLanguage = uiLanguage,
                onQuotaBadgeClick = viewModel::openQuotaMonitorFromTopBar,
                onToggleTheme = { onSetDarkMode(!isDarkMode) },
                onToggleLanguage = {
                    val next = if (uiLanguage == AppLanguage.ENGLISH) AppLanguage.HINDI else AppLanguage.ENGLISH
                    onSetUiLanguage(next)
                },
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                MiniPlayerBar(
                    playerState = playerState,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onRewind10s = viewModel::seekBackward10s,
                    onForward10s = viewModel::seekForward10s,
                    onDownloadClick = viewModel::requestDownloadCurrentTrack,
                    deviceTtsState = deviceTtsState,
                    onStopDeviceVoice = viewModel::stopFreeDeviceVoice,
                )
                StudioBottomNavBar(
                    activeTab = uiState.activeTab,
                    strings = strings,
                    onSelectTab = viewModel::selectTab,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (uiState.activeTab) {
                MainNavTab.VOICES -> {
                    VoicesScreen(
                        uiState = uiState,
                        quotaSnapshot = quotaSnapshot,
                        deviceTtsState = deviceTtsState,
                        historyState = historyState,
                        savedSampleIds = savedSampleIds,
                        playerState = playerState,
                        strings = strings,
                        uiLanguage = uiLanguage,
                        isDarkMode = isDarkMode,
                        onSelectSubMode = viewModel::selectVoicesSubMode,
                        onOpenVoicePicker = viewModel::openVoicePicker,
                        onPreviewVoice = { viewModel.previewVoice(it) },
                        onScriptChange = viewModel::updateScriptText,
                        onInsertTag = viewModel::insertVocalTag,
                        onSmartEnhance = viewModel::runSmartEnhance,
                        onUndoEnhance = viewModel::undoEnhance,
                        onSelectIntensity = viewModel::setEnhanceIntensity,
                        onToggleSoundEffects = viewModel::setAddSoundEffects,
                        onTogglePureHaryanviTouch = viewModel::setPureHaryanviTouch,
                        onSelectTranslateTarget = viewModel::setTranslateTargetLanguage,
                        onTranslateScript = viewModel::translateCurrentScript,
                        onUseFreeDeviceVoice = { viewModel.useFreeDeviceVoiceFallback() },
                        onStopFreeDeviceVoice = viewModel::stopFreeDeviceVoice,
                        onOpenTagEditor = viewModel::openTagEditor,
                        onDismissTagEditor = viewModel::dismissTagEditor,
                        onRemoveEditingTag = viewModel::removeEditingTag,
                        onSwapEditingTag = viewModel::replaceEditingTag,
                        onToggleQuotaSaver = { enabled ->
                            viewModel.syncQuotaSaverFromPrefs(enabled)
                            onSetQuotaSaver(enabled)
                        },
                        onCustomStyleChange = viewModel::updateCustomStyle,
                        onSpeedChange = viewModel::updateSpeed,
                        onSelectMastering = viewModel::selectMasteringPreset,
                        onSelectModel = viewModel::selectModel,
                        onGenerateSpeech = viewModel::generateSpeech,
                        onUpdateTurnText = viewModel::updateDialogueTurnText,
                        onToggleTurnSpeaker = viewModel::toggleDialogueTurnSpeaker,
                        onAddTurn = viewModel::addDialogueTurn,
                        onRemoveTurn = viewModel::removeDialogueTurn,
                        onGenerateDialogue = viewModel::generateDialogue,
                        onPlayHistoryItem = viewModel::playHistoryItem,
                        onLoadHistoryItem = viewModel::loadHistoryIntoEditor,
                        onDownloadHistoryItem = viewModel::requestDownloadHistoryItem,
                        onDeleteHistoryItem = viewModel::deleteHistoryItem,
                    )
                }

                MainNavTab.CLONE -> {
                    CloneScreen(
                        strings = strings,
                        cloneState = cloneState,
                        recordingState = recordingState,
                        clonedVoices = clonedVoices,
                        playerState = playerState,
                        hfConfigured = quotaSnapshot.hfSlot.isConfigured,
                        isDarkMode = isDarkMode,
                        onStartRecording = viewModel.studioTools::startMicRecording,
                        onStopRecording = viewModel.studioTools::stopMicRecording,
                        onImportAudioUri = viewModel.studioTools::importCloneSampleUri,
                        onTogglePlaySample = viewModel.studioTools::togglePlayCloneSample,
                        onSelectSpacePreset = viewModel.studioTools::selectCloneSpacePreset,
                        onCustomSpaceUrlChange = viewModel.studioTools::updateCustomCloneSpaceUrl,
                        onSelectLanguage = viewModel.studioTools::selectCloneLanguage,
                        onRefTranscriptChange = viewModel.studioTools::updateCloneReferenceTranscript,
                        onTargetTextChange = viewModel.studioTools::updateCloneTargetText,
                        onCustomVoiceNameChange = viewModel.studioTools::updateCustomVoiceName,
                        onSaveVoiceProfile = viewModel.studioTools::saveCurrentVoiceProfile,
                        onGenerateClonedSpeech = viewModel.studioTools::generateClonedSpeech,
                        onSelectSavedVoice = viewModel.studioTools::selectSavedClonedVoice,
                        onPlaySavedVoiceSample = viewModel.studioTools::playSavedClonedVoiceSample,
                        onUseSavedVoiceInMainTts = viewModel.studioTools::useSavedClonedVoiceInMainTts,
                        onRenameSavedVoice = viewModel.studioTools::renameSavedClonedVoice,
                        onPlayOutputFile = viewModel.studioTools::playClonedVoiceOutput,
                        onDownloadOutputFile = viewModel::requestDownloadFile,
                        onSendOutputToMixer = viewModel.studioTools::sendClonedAudioToMixer,
                        onDeleteSavedVoice = viewModel.studioTools::deleteSavedClonedVoice,
                    )
                }

                MainNavTab.VIDEO -> {
                    val histItems = (historyState as? HistoryUiState.Success)?.items.orEmpty()
                    VideoEditorScreen(
                        editorState = videoEditorState,
                        controller = viewModel.videoEditor,
                        historyItems = histItems,
                        clonedVoices = clonedVoices,
                        groqConfigured = quotaSnapshot.groqSlot.isConfigured,
                    )
                }

                MainNavTab.STUDIO -> {
                    val histItems = (historyState as? HistoryUiState.Success)?.items.orEmpty()
                    StudioScreen(
                        strings = strings,
                        studioState = studioToolsState,
                        proStudio = viewModel.proStudio,
                        proRecordingState = proRecordingState,
                        voiceChangerState = voiceChangerState,
                        voiceDesignerState = voiceDesignerState,
                        scribeState = scribeState,
                        dubbingState = dubbingState,
                        longFormState = longFormState,
                        agentState = agentState,
                        designedVoices = designedVoiceEntities,
                        savedLongFormProjects = savedLongFormProjects,
                        generatedSfxHistory = generatedSfxHistory,
                        historyItems = histItems,
                        clonedVoices = clonedVoices,
                        savedSamplesCount = savedSampleIds.size,
                        playerState = playerState,
                        hfConfigured = quotaSnapshot.hfSlot.isConfigured,
                        onSelectSubTab = viewModel.studioTools::selectStudioSubTab,
                        onAiSfxPromptChange = viewModel.studioTools::updateAiSfxPrompt,
                        onAiSfxDurationChange = viewModel.studioTools::updateAiSfxDuration,
                        onSelectAiSfxPreset = viewModel.studioTools::selectAiSfxPreset,
                        onCustomAiSfxSpaceUrlChange = viewModel.studioTools::updateCustomAiSfxSpaceUrl,
                        onGenerateAiSfxVariations = viewModel.studioTools::generateAiSfxVariations,
                        onPlayGeneratedSfx = viewModel.studioTools::playGeneratedSfx,
                        onDownloadFile = viewModel::requestDownloadFile,
                        onDeleteGeneratedSfx = viewModel.studioTools::deleteGeneratedSfx,
                        onPlayInstantSfx = viewModel.studioTools::playInstantStudioSfx,
                        onExportInstantSfx = viewModel.studioTools::exportInstantStudioSfx,
                        onImportCleanerUri = viewModel.studioTools::importCleanerAudioUri,
                        onSelectHistoryForCleaner = viewModel.studioTools::selectHistoryForCleaner,
                        onSelectClonedForCleaner = viewModel.studioTools::selectClonedVoiceForCleaner,
                        onUpdateCleanerNoiseReduction = { v -> viewModel.studioTools.updateCleanerSettings(noiseReduction = v) },
                        onUpdateCleanerBassDb = { v -> viewModel.studioTools.updateCleanerSettings(bassDb = v) },
                        onUpdateCleanerClarityDb = { v -> viewModel.studioTools.updateCleanerSettings(clarityDb = v) },
                        onUpdateCleanerCompressor = { v -> viewModel.studioTools.updateCleanerSettings(compressor = v) },
                        onRunCleaner = viewModel.studioTools::runAudioCleaner,
                        onPlayCleanerCompare = viewModel.studioTools::playCleanerCompare,
                        onSendCleanedToMixer = viewModel.studioTools::sendCleanedToMixer,
                        onImportMixerVoiceUri = viewModel.studioTools::importMixerVoiceUri,
                        onImportMixerMusicUri = viewModel.studioTools::importMixerMusicUri,
                        onSelectHistoryForMixerVoice = viewModel.studioTools::selectHistoryForMixerVoice,
                        onSelectClonedForMixerVoice = viewModel.studioTools::selectClonedForMixerVoice,
                        onUpdateMixerMusicVolume = { v -> viewModel.studioTools.updateMixerControls(musicVolume = v) },
                        onToggleMixerAutoDucking = { on -> viewModel.studioTools.updateMixerControls(autoDucking = on) },
                        onUpdateMixerDuckDepth = { v -> viewModel.studioTools.updateMixerControls(duckDepth = v) },
                        onRunMixer = viewModel.studioTools::runAutoDuckMix,
                        onPlayMixedOutput = { mixFile ->
                            viewModel.studioTools.playAudioFileGeneric(
                                trackId = "mix_${mixFile.name}",
                                file = mixFile,
                                title = "Mixed Track",
                                subtitle = if (studioToolsState.mixerAutoDucking) "Auto-Ducking Mix" else "Standard Mix",
                            )
                        },
                        onOpenDialogue = {
                            viewModel.selectTab(MainNavTab.VOICES)
                            viewModel.selectVoicesSubMode(VoicesSubMode.DIALOGUE)
                        },
                    )
                }

                MainNavTab.SETTINGS -> {
                    SettingsScreen(
                        uiState = uiState,
                        quotaSnapshot = quotaSnapshot,
                        deviceTtsState = deviceTtsState,
                        strings = strings,
                        uiLanguage = uiLanguage,
                        isDarkMode = isDarkMode,
                        isDemoMode = isDemoMode,
                        userEmail = userEmail,
                        onToggleTheme = onSetDarkMode,
                        onToggleLanguage = onSetUiLanguage,
                        onToggleQuotaSaver = { enabled ->
                            viewModel.syncQuotaSaverFromPrefs(enabled)
                            onSetQuotaSaver(enabled)
                        },
                        onTestKeySlot = viewModel::testApiKeySlot,
                        onToggleGroq = viewModel::setGroqRoutingEnabled,
                        onUseFreeDeviceVoice = { viewModel.useFreeDeviceVoiceFallback() },
                        onStopFreeDeviceVoice = viewModel::stopFreeDeviceVoice,
                        onDraftModelChange = viewModel::updateDraftModel,
                        onDraftGenderFilterChange = viewModel::updateSettingsGenderFilter,
                        onDraftLanguageFilterChange = viewModel::updateSettingsLanguageFilter,
                        onDraftVoiceChange = viewModel::updateDraftVoice,
                        onDraftSpeedChange = viewModel::updateDraftSpeed,
                        onDraftBassChange = viewModel::updateDraftBassGain,
                        onDraftClarityChange = viewModel::updateDraftClarityGain,
                        onDraftNormalizeChange = viewModel::updateDraftNormalizeVolume,
                        onTestVoice = viewModel::testDraftVoice,
                        onApplyVoice = { viewModel.applyDraftVoice(strings.voiceAppliedMsg) },
                        onSaveVoice = { viewModel.saveDraftVoice(strings.voiceSavedMsg) },
                        onResetVoice = { viewModel.resetVoiceSettings(strings.voiceResetMsg) },
                        onClearCache = { viewModel.clearLocalCache(strings.cacheClearedMsg) },
                        onSignOut = {
                            onExitDemoMode()
                            if (!isDemoMode) {
                                signOutUser(credentialManager, scope)
                            }
                        },
                    )
                }
            }
        }
    }

    val activeStudioPicker = studioVoicePickerTarget
    if (uiState.voicePickerTarget != null || activeStudioPicker != null) {
        val activeTargetId = when {
            activeStudioPicker != null -> when (activeStudioPicker) {
                StudioVoicePickerTarget.VoiceChangerTarget -> voiceChangerState.targetVoice.id
                StudioVoicePickerTarget.DubSpeakerOne -> dubbingState.speakerOneVoice.id
                StudioVoicePickerTarget.DubSpeakerTwo -> dubbingState.speakerTwoVoice.id
                is StudioVoicePickerTarget.LongFormBlock ->
                    longFormState.paragraphs.firstOrNull { it.id == activeStudioPicker.blockId }?.voiceId
                        ?: uiState.selectedVoice.id
                StudioVoicePickerTarget.LiveAgentVoice -> agentState.agentVoice.id
            }
            uiState.voicePickerTarget == 2 -> uiState.speakerTwoVoice.id
            else -> uiState.selectedVoice.id
        }
        VoiceLibrarySheet(
            strings = strings,
            uiLanguage = uiLanguage,
            isDarkMode = isDarkMode,
            selectedVoiceId = activeTargetId,
            searchQuery = uiState.librarySearch,
            selectedFilter = uiState.libraryFilter,
            selectedGender = uiState.libraryGenderFilter,
            savedSampleIds = savedSampleIds,
            previewLoadingVoiceId = uiState.previewLoadingVoiceId,
            playerState = playerState,
            designedVoices = designedVoiceProfiles,
            clonedVoices = clonedVoiceProfiles,
            onSearchChange = viewModel::updateLibrarySearch,
            onFilterChange = viewModel::updateLibraryFilter,
            onGenderChange = viewModel::updateLibraryGenderFilter,
            onPreviewVoice = { viewModel.previewVoice(it) },
            onSelectVoice = { chosen ->
                if (activeStudioPicker != null) {
                    viewModel.proStudio.onStudioVoiceSelected(chosen)
                } else {
                    viewModel.selectVoiceFromLibrary(chosen)
                }
            },
            onDismiss = {
                if (activeStudioPicker != null) {
                    viewModel.proStudio.closeStudioVoicePicker()
                } else {
                    viewModel.closeVoicePicker()
                }
            },
        )
    }

    if (uiState.exportTargetFile != null) {
        ExportFormatDialog(
            strings = strings,
            trackName = uiState.exportTargetName,
            onExportWav = {
                viewModel.exportAudio(
                    context = context,
                    exportAsM4a = false,
                    savedMessageBuilder = strings.savedToMusic,
                )
            },
            onExportM4a = {
                viewModel.exportAudio(
                    context = context,
                    exportAsM4a = true,
                    savedMessageBuilder = strings.savedToMusic,
                )
            },
            onDismiss = viewModel::dismissExportDialog,
        )
    }
}

@Composable
private fun StudioTopBar(
    title: String,
    quotaSnapshot: com.example.data.remote.QuotaDashboardSnapshot,
    isDarkMode: Boolean,
    uiLanguage: AppLanguage,
    onQuotaBadgeClick: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleLanguage: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val isCooldown = quotaSnapshot.allGeminiInCooldownOrExhausted
                    val badgeLabel = if (isCooldown && quotaSnapshot.shortestCooldownRemainingSec > 0) {
                        "CD ${quotaSnapshot.shortestCooldownRemainingSec}s"
                    } else {
                        "${quotaSnapshot.shortEnhanceEngineLabel} · ${quotaSnapshot.combinedRemainingPercent}%"
                    }
                    Surface(
                        onClick = onQuotaBadgeClick,
                        shape = RoundedCornerShape(8.dp),
                        color = if (isCooldown) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(
                            1.dp,
                            if (isCooldown) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline,
                        ),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("top_bar_quota_badge"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = badgeLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isCooldown) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onToggleLanguage,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("top_bar_language_toggle"),
                    ) {
                        Text(
                            text = if (uiLanguage == AppLanguage.ENGLISH) "EN" else "हिं",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }

                    IconButton(
                        onClick = onToggleTheme,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("top_bar_theme_toggle"),
                    ) {
                        Icon(
                            imageVector = if (isDarkMode) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                            contentDescription = "Toggle Light or Dark theme",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
        }
    }
}

@Composable
private fun StudioBottomNavBar(
    activeTab: MainNavTab,
    strings: UiStrings,
    onSelectTab: (MainNavTab) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.background,
                tonalElevation = 0.dp,
                windowInsets = WindowInsets.navigationBars,
            ) {
                val navItems = listOf(
                    Triple(MainNavTab.VOICES, strings.navVoices, Icons.Filled.GraphicEq to Icons.Outlined.GraphicEq),
                    Triple(MainNavTab.CLONE, strings.navClone, Icons.Filled.Mic to Icons.Outlined.MicNone),
                    Triple(MainNavTab.VIDEO, strings.navVideo, Icons.Filled.OndemandVideo to Icons.Outlined.OndemandVideo),
                    Triple(MainNavTab.STUDIO, strings.navStudio, Icons.Filled.AutoAwesomeMotion to Icons.Outlined.AutoAwesomeMotion),
                    Triple(MainNavTab.SETTINGS, strings.navSettings, Icons.Filled.Settings to Icons.Outlined.Settings),
                )
                navItems.forEach { (tab, label, icons) ->
                    val selected = activeTab == tab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { onSelectTab(tab) },
                        icon = {
                            Icon(
                                imageVector = if (selected) icons.first else icons.second,
                                contentDescription = label,
                            )
                        },
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.onBackground,
                            selectedTextColor = MaterialTheme.colorScheme.onBackground,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            indicatorColor = MaterialTheme.colorScheme.surfaceVariant,
                        ),
                        modifier = Modifier.testTag("bottom_nav_${tab.name.lowercase()}"),
                    )
                }
            }
        }
    }
}
