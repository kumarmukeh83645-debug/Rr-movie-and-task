package com.example.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.audio.DeviceTtsBackupPlayer
import com.example.audio.DeviceTtsState
import com.example.audio.PlayerState
import com.example.audio.StudioAudioProcessor
import com.example.audio.VoxAudioPlayer
import com.example.data.model.DialogueTurn
import com.example.data.model.EnhanceIntensity
import com.example.data.model.MasteringPreset
import com.example.data.model.ParsedScriptTag
import com.example.data.model.ScriptTagParser
import com.example.data.model.SpeechHistoryDoc
import com.example.data.model.TtsModels
import com.example.data.model.VoiceCatalog
import com.example.data.model.VoiceFilterChip
import com.example.data.model.VoiceGender
import com.example.data.model.VoiceProfile
import com.example.data.remote.AllGeminiKeysExhaustedException
import com.example.data.remote.QuotaDashboardSnapshot
import com.example.data.repository.CacheStats
import com.example.data.repository.VoxRepository
import com.example.studio.toVoiceProfile
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

private const val TAG = "VoxStudioVM"

enum class MainNavTab {
    VOICES,
    CLONE,
    VIDEO,
    STUDIO,
    SETTINGS,
}

enum class VoicesSubMode {
    SPEECH,
    DIALOGUE,
    HISTORY,
}

sealed interface SynthesisUiState {
    data object Idle : SynthesisUiState
    data object Loading : SynthesisUiState
    data class Success(val message: String) : SynthesisUiState
    data class Error(val message: String) : SynthesisUiState
}

sealed interface HistoryUiState {
    data object Loading : HistoryUiState
    data class Success(val items: List<SpeechHistoryDoc>) : HistoryUiState
    data class Error(val message: String) : HistoryUiState
}

data class StudioUiState(
    val activeTab: MainNavTab = MainNavTab.VOICES,
    val voicesSubMode: VoicesSubMode = VoicesSubMode.SPEECH,
    val selectedVoice: VoiceProfile = VoiceCatalog.defaultVoice,
    val speakerTwoVoice: VoiceProfile = VoiceCatalog.defaultSecondSpeaker,
    val selectedModel: String = TtsModels.FLASH_LITE,
    val scriptText: String = "",
    val customStyle: String = "",
    val speakingSpeed: Float = 1.0f,
    val masteringPreset: MasteringPreset = MasteringPreset.STUDIO_WARMTH,
    val bassGainDb: Float = MasteringPreset.STUDIO_WARMTH.bassGainDb,
    val clarityGainDb: Float = MasteringPreset.STUDIO_WARMTH.clarityGainDb,
    val normalizeVolume: Boolean = MasteringPreset.STUDIO_WARMTH.normalizeVolume,
    // Smart Enhance & Emotion/SFX Engine State
    val enhanceIntensity: EnhanceIntensity = EnhanceIntensity.BALANCED,
    val addSoundEffects: Boolean = false,
    val pureHaryanviTouch: Boolean = false,
    val isEnhancing: Boolean = false,
    val detectedMood: String? = null,
    val enhanceUndoStack: List<String> = emptyList(),
    val editingTag: ParsedScriptTag? = null,
    val quotaSaverMode: Boolean = true,
    // Dialogue turns
    val dialogueTurns: List<DialogueTurn> = listOf(
        DialogueTurn(id = "t1", speakerIndex = 1, text = ""),
        DialogueTurn(id = "t2", speakerIndex = 2, text = ""),
    ),
    val voicePickerTarget: Int? = null, // null = closed, 1 = primary/speaker1, 2 = speaker2
    val librarySearch: String = "",
    val libraryFilter: VoiceFilterChip = VoiceFilterChip.ALL,
    val libraryGenderFilter: VoiceGender? = null,
    val previewLoadingVoiceId: String? = null,
    val synthesisState: SynthesisUiState = SynthesisUiState.Idle,
    val cacheStats: CacheStats = CacheStats(0, 0L),
    val snackbarMessage: String? = null,
    val exportTargetFile: File? = null,
    val exportTargetName: String = "",
    // Voice Settings draft controls
    val draftVoice: VoiceProfile = VoiceCatalog.defaultVoice,
    val draftModel: String = TtsModels.FLASH_LITE,
    val draftSpeed: Float = 1.0f,
    val draftBassGainDb: Float = MasteringPreset.STUDIO_WARMTH.bassGainDb,
    val draftClarityGainDb: Float = MasteringPreset.STUDIO_WARMTH.clarityGainDb,
    val draftNormalizeVolume: Boolean = MasteringPreset.STUDIO_WARMTH.normalizeVolume,
    val settingsGenderFilter: VoiceGender? = null,
    val settingsLanguageFilter: String = "All",
    val isSavingSettings: Boolean = false,
    // Phase 3: Translate, Cooldown recovery, Video Captions, Live Agent Text, & Quota Monitor jump
    val isTranslating: Boolean = false,
    val translateTargetLanguage: String = "Hindi",
    val allKeysCooldownBanner: Boolean = false,
    val videoCaptionsText: String = "",
    val isTranscribingVideo: Boolean = false,
    val videoCaptionError: String? = null,
    val liveAgentPrompt: String = "",
    val liveAgentOutput: String = "",
    val liveAgentModelUsed: String? = null,
    val isGeneratingAgentText: Boolean = false,
    val settingsScrollRequestNonce: Int = 0,
)

class VoxStudioViewModel(
    private val repository: VoxRepository,
    appContext: Context,
    private val currentUserId: String,
    initialQuotaSaver: Boolean = true,
) : ViewModel() {

    private val audioPlayer = VoxAudioPlayer()
    val playerState: StateFlow<PlayerState> = audioPlayer.state

    private val deviceTtsBackupPlayer = DeviceTtsBackupPlayer(appContext)
    val deviceTtsState: StateFlow<DeviceTtsState> = deviceTtsBackupPlayer.state

    val quotaSnapshot: StateFlow<QuotaDashboardSnapshot> = repository.quotaSnapshotFlow

    private val _uiState = MutableStateFlow(
        StudioUiState(quotaSaverMode = initialQuotaSaver)
    )
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    val studioTools = CloneAndStudioController(
        repository = repository,
        scope = viewModelScope,
        currentUserId = currentUserId,
        audioPlayer = audioPlayer,
        showSnackbar = { msg -> _uiState.update { it.copy(snackbarMessage = msg) } },
        requestExport = { file, name -> requestDownloadFile(file, name) },
        jumpToStudioMixer = { _uiState.update { it.copy(activeTab = MainNavTab.STUDIO) } },
        onUseClonedVoiceInMainTts = { entity ->
            val profile = entity.toVoiceProfile()
            _uiState.update {
                it.copy(
                    selectedVoice = profile,
                    activeTab = MainNavTab.VOICES,
                    voicesSubMode = VoicesSubMode.SPEECH,
                    snackbarMessage = "Now using '${entity.name}' in Voices TTS",
                )
            }
        },
        onClonedVoiceRenamed = { id, newName ->
            _uiState.update { st ->
                st.copy(
                    selectedVoice = if (st.selectedVoice.id == id) st.selectedVoice.copy(nameEn = newName, nameHi = newName) else st.selectedVoice,
                    speakerTwoVoice = if (st.speakerTwoVoice.id == id) st.speakerTwoVoice.copy(nameEn = newName, nameHi = newName) else st.speakerTwoVoice,
                    draftVoice = if (st.draftVoice.id == id) st.draftVoice.copy(nameEn = newName, nameHi = newName) else st.draftVoice,
                )
            }
        },
        onClonedVoiceDeleted = { id ->
            _uiState.update { st ->
                st.copy(
                    selectedVoice = if (st.selectedVoice.id == id) VoiceCatalog.defaultVoice else st.selectedVoice,
                    speakerTwoVoice = if (st.speakerTwoVoice.id == id) VoiceCatalog.defaultSecondSpeaker else st.speakerTwoVoice,
                    draftVoice = if (st.draftVoice.id == id) VoiceCatalog.defaultVoice else st.draftVoice,
                )
            }
        },
    )

    val videoEditor = com.example.video.VideoEditorController(
        repository = repository,
        appContext = appContext.applicationContext,
        scope = viewModelScope,
        currentUserId = currentUserId,
        showSnackbar = { msg -> _uiState.update { it.copy(snackbarMessage = msg) } },
        sendTranscriptToVoices = { text ->
            _uiState.update {
                it.copy(
                    scriptText = text.take(6000),
                    activeTab = MainNavTab.VOICES,
                    voicesSubMode = VoicesSubMode.SPEECH,
                    snackbarMessage = "Captions loaded into Voices TTS",
                )
            }
        },
    )

    val proStudio = com.example.studio.ProStudioController(
        repository = repository,
        appContext = appContext.applicationContext,
        scope = viewModelScope,
        currentUserId = currentUserId,
        audioPlayer = audioPlayer,
        preferredModelProvider = { _uiState.value.selectedModel },
        showSnackbar = { msg -> _uiState.update { it.copy(snackbarMessage = msg) } },
        requestExport = { file, name -> requestDownloadFile(file, name) },
    )

    private var appliedCloudPrefsOnce = false

    val savedSampleIds: StateFlow<Set<String>> = combine(
        repository.observeSavedSamples(currentUserId)
            .map { docs -> docs.map { it.voiceId }.toSet() }
            .catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                Log.w(TAG, "Error observing cloud samples", fsErr ?: error)
                emit(emptySet())
            },
        repository.observeLocalSavedSampleIds(currentUserId)
            .catch { emit(emptySet()) },
    ) { cloudIds, localIds ->
        cloudIds + localIds
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = emptySet(),
    )

    val historyState: StateFlow<HistoryUiState> = repository.observeSpeechHistory(currentUserId)
        .map<List<SpeechHistoryDoc>, HistoryUiState> { HistoryUiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing speech history", rootError)
            emit(HistoryUiState.Error(rootError.message ?: "Failed to load history"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = HistoryUiState.Loading,
        )

    init {
        viewModelScope.launch {
            repository.ensureSampleCacheVersionUpToDate()
            refreshCacheStats()
        }
        observeUserVoicePreferences()
    }

    private fun observeUserVoicePreferences() {
        viewModelScope.launch {
            repository.observeVoicePreferences(currentUserId)
                .catch { error ->
                    val fsErr = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fsErr == null && error is CancellationException) throw error
                    Log.w(TAG, "Error observing preferences", fsErr ?: error)
                }
                .collect { prefs ->
                    if (prefs != null && !appliedCloudPrefsOnce) {
                        appliedCloudPrefsOnce = true
                        val voice = com.example.studio.resolveVoiceById(
                            id = prefs.voiceId,
                            designedVoices = proStudio.designedVoices.value,
                            clonedVoices = studioTools.clonedVoices.value,
                        )
                        val model = if (prefs.voiceModel == TtsModels.FLASH_HD) TtsModels.FLASH_HD else TtsModels.FLASH_LITE
                        val preset = MasteringPreset.fromNameOrDefault(prefs.masteringPreset)
                        val speed = prefs.speakingSpeed.toFloat().coerceIn(0.6f, 1.6f)
                        val bass = prefs.bassGainDb.toFloat().coerceIn(0f, 8f)
                        val clarity = prefs.clarityGainDb.toFloat().coerceIn(0f, 8f)
                        _uiState.update {
                            it.copy(
                                selectedVoice = voice,
                                selectedModel = model,
                                speakingSpeed = speed,
                                masteringPreset = preset,
                                bassGainDb = bass,
                                clarityGainDb = clarity,
                                normalizeVolume = prefs.normalizeVolume,
                                draftVoice = voice,
                                draftModel = model,
                                draftSpeed = speed,
                                draftBassGainDb = bass,
                                draftClarityGainDb = clarity,
                                draftNormalizeVolume = prefs.normalizeVolume,
                            )
                        }
                    }
                }
        }
    }

    fun syncQuotaSaverFromPrefs(enabled: Boolean) {
        _uiState.update { it.copy(quotaSaverMode = enabled) }
    }

    fun selectTab(tab: MainNavTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == MainNavTab.SETTINGS) {
            refreshCacheStats()
        }
    }

    fun openQuotaMonitorFromTopBar() {
        _uiState.update {
            it.copy(
                activeTab = MainNavTab.SETTINGS,
                settingsScrollRequestNonce = it.settingsScrollRequestNonce + 1,
            )
        }
        refreshCacheStats()
    }

    fun selectVoicesSubMode(mode: VoicesSubMode) {
        _uiState.update { it.copy(voicesSubMode = mode) }
    }

    fun openVoicePicker(targetSpeaker: Int) {
        _uiState.update { it.copy(voicePickerTarget = targetSpeaker) }
    }

    fun closeVoicePicker() {
        _uiState.update { it.copy(voicePickerTarget = null) }
    }

    fun updateLibrarySearch(query: String) {
        _uiState.update { it.copy(librarySearch = query) }
    }

    fun updateLibraryFilter(filter: VoiceFilterChip) {
        _uiState.update { it.copy(libraryFilter = filter) }
    }

    fun updateLibraryGenderFilter(gender: VoiceGender?) {
        _uiState.update { it.copy(libraryGenderFilter = gender) }
    }

    fun selectVoiceFromLibrary(voice: VoiceProfile) {
        _uiState.update { state ->
            when (state.voicePickerTarget) {
                2 -> state.copy(speakerTwoVoice = voice, voicePickerTarget = null)
                else -> state.copy(
                    selectedVoice = voice,
                    draftVoice = voice,
                    voicePickerTarget = null,
                )
            }
        }
    }

    fun updateScriptText(text: String) {
        _uiState.update {
            it.copy(
                scriptText = text,
                detectedMood = if (text.isBlank()) null else it.detectedMood,
            )
        }
    }

    fun insertVocalTag(tag: String) {
        _uiState.update { state ->
            val current = state.scriptText
            val spacer = if (current.isBlank() || current.endsWith(" ") || current.endsWith("\n")) "" else " "
            state.copy(
                scriptText = "$current$spacer$tag ",
                enhanceUndoStack = (state.enhanceUndoStack + current).takeLast(10),
            )
        }
    }

    // Smart Enhance Controls
    fun setEnhanceIntensity(intensity: EnhanceIntensity) {
        _uiState.update { it.copy(enhanceIntensity = intensity) }
    }

    fun setAddSoundEffects(enabled: Boolean) {
        _uiState.update { it.copy(addSoundEffects = enabled) }
    }

    fun setPureHaryanviTouch(enabled: Boolean) {
        _uiState.update { it.copy(pureHaryanviTouch = enabled) }
    }

    fun runSmartEnhance() {
        val state = _uiState.value
        if (state.isEnhancing || state.scriptText.isBlank()) return

        val snapshotBeforeEnhance = state.scriptText
        viewModelScope.launch {
            _uiState.update { it.copy(isEnhancing = true, synthesisState = SynthesisUiState.Idle) }
            val result = repository.enhanceScript(
                rawScript = snapshotBeforeEnhance,
                intensity = state.enhanceIntensity,
                addSoundEffects = state.addSoundEffects,
                selectedVoice = state.selectedVoice,
                pureHaryanviTouch = state.pureHaryanviTouch,
            )

            result.fold(
                onSuccess = { enhanceRes ->
                    _uiState.update { current ->
                        current.copy(
                            isEnhancing = false,
                            scriptText = enhanceRes.enhancedScript,
                            detectedMood = enhanceRes.detectedMood,
                            enhanceUndoStack = (current.enhanceUndoStack + snapshotBeforeEnhance).takeLast(10),
                            snackbarMessage = "Enhanced (${enhanceRes.detectedMood}) • ${enhanceRes.modelUsed}",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isEnhancing = false,
                            snackbarMessage = err.localizedMessage ?: "Smart Enhance failed.",
                        )
                    }
                },
            )
        }
    }

    fun undoEnhance() {
        _uiState.update { state ->
            val previous = state.enhanceUndoStack.lastOrNull() ?: return@update state
            state.copy(
                scriptText = previous,
                enhanceUndoStack = state.enhanceUndoStack.dropLast(1),
                detectedMood = if (ScriptTagParser.extractTags(previous).isEmpty()) null else state.detectedMood,
            )
        }
    }

    fun openTagEditor(tag: ParsedScriptTag) {
        _uiState.update { it.copy(editingTag = tag) }
    }

    fun dismissTagEditor() {
        _uiState.update { it.copy(editingTag = null) }
    }

    fun removeEditingTag() {
        _uiState.update { state ->
            val target = state.editingTag ?: return@update state
            val updated = ScriptTagParser.removeTagAt(state.scriptText, target.occurrenceIndex)
            state.copy(
                scriptText = updated,
                enhanceUndoStack = (state.enhanceUndoStack + state.scriptText).takeLast(10),
                editingTag = null,
            )
        }
    }

    fun replaceEditingTag(newCanonicalTag: String) {
        _uiState.update { state ->
            val target = state.editingTag ?: return@update state
            val updated = ScriptTagParser.replaceTagAt(state.scriptText, target.occurrenceIndex, newCanonicalTag)
            state.copy(
                scriptText = updated,
                enhanceUndoStack = (state.enhanceUndoStack + state.scriptText).takeLast(10),
                editingTag = null,
            )
        }
    }

    fun updateCustomStyle(style: String) {
        _uiState.update { it.copy(customStyle = style) }
    }

    fun updateSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.6f, 1.6f)
        _uiState.update { it.copy(speakingSpeed = clamped) }
        audioPlayer.setPlaybackSpeed(clamped)
    }

    fun selectMasteringPreset(preset: MasteringPreset) {
        _uiState.update {
            it.copy(
                masteringPreset = preset,
                bassGainDb = preset.bassGainDb,
                clarityGainDb = preset.clarityGainDb,
                normalizeVolume = preset.normalizeVolume,
            )
        }
    }

    fun selectModel(modelId: String) {
        _uiState.update { it.copy(selectedModel = modelId) }
        repository.syncActiveTtsModel(modelId)
    }

    fun setTranslateTargetLanguage(lang: String) {
        _uiState.update { it.copy(translateTargetLanguage = lang) }
    }

    fun translateCurrentScript() {
        val state = _uiState.value
        if (state.isTranslating || state.scriptText.isBlank()) return
        val snapshotBefore = state.scriptText
        viewModelScope.launch {
            _uiState.update { it.copy(isTranslating = true) }
            val result = repository.translateScript(
                script = snapshotBefore,
                targetLanguage = state.translateTargetLanguage,
            )
            result.fold(
                onSuccess = { res ->
                    _uiState.update { current ->
                        current.copy(
                            isTranslating = false,
                            scriptText = res.text,
                            enhanceUndoStack = (current.enhanceUndoStack + snapshotBefore).takeLast(10),
                            snackbarMessage = "Translated to ${state.translateTargetLanguage} • ${res.modelUsed}",
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTranslating = false,
                            snackbarMessage = err.localizedMessage ?: "Translation failed.",
                        )
                    }
                },
            )
        }
    }

    fun useFreeDeviceVoiceFallback(customScript: String? = null) {
        val state = _uiState.value
        val targetText = (customScript ?: state.scriptText).ifBlank { state.selectedVoice.sampleText }
        audioPlayer.stopAndClear()
        deviceTtsBackupPlayer.speak(
            rawText = targetText,
            voice = state.selectedVoice,
            speed = state.speakingSpeed,
        )
    }

    fun stopFreeDeviceVoice() {
        deviceTtsBackupPlayer.stop()
    }

    fun testApiKeySlot(slotId: String) {
        viewModelScope.launch {
            val res = repository.testApiKeySlot(slotId)
            res.fold(
                onSuccess = { msg ->
                    _uiState.update {
                        it.copy(
                            allKeysCooldownBanner = false,
                            snackbarMessage = msg,
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(snackbarMessage = err.localizedMessage ?: "Key test failed")
                    }
                },
            )
        }
    }

    fun setGroqRoutingEnabled(enabled: Boolean) {
        repository.setGroqRoutingEnabled(enabled)
    }

    fun transcribeVideoForCaptions(videoUri: Uri) {
        if (_uiState.value.isTranscribingVideo) return
        viewModelScope.launch {
            _uiState.update { it.copy(isTranscribingVideo = true, videoCaptionError = null) }
            val res = repository.transcribeVideoForCaptions(videoUri)
            res.fold(
                onSuccess = { transcript ->
                    _uiState.update {
                        it.copy(
                            isTranscribingVideo = false,
                            videoCaptionsText = transcript,
                            videoCaptionError = null,
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isTranscribingVideo = false,
                            videoCaptionError = err.localizedMessage ?: "Caption transcription failed.",
                        )
                    }
                },
            )
        }
    }

    fun sendVideoCaptionsToVoices() {
        val text = _uiState.value.videoCaptionsText.trim()
        if (text.isEmpty()) return
        _uiState.update {
            it.copy(
                scriptText = text.take(6000),
                activeTab = MainNavTab.VOICES,
                voicesSubMode = VoicesSubMode.SPEECH,
                snackbarMessage = "Captions loaded into Voices TTS",
            )
        }
    }

    fun updateLiveAgentPrompt(prompt: String) {
        _uiState.update { it.copy(liveAgentPrompt = prompt) }
    }

    fun generateLiveAgentScript() {
        val state = _uiState.value
        if (state.isGeneratingAgentText || state.liveAgentPrompt.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingAgentText = true) }
            val res = repository.generateLiveAgentText(
                userPrompt = state.liveAgentPrompt,
                preferredLanguage = state.selectedVoice.languageTag,
            )
            res.fold(
                onSuccess = { out ->
                    _uiState.update {
                        it.copy(
                            isGeneratingAgentText = false,
                            liveAgentOutput = out.text,
                            liveAgentModelUsed = out.modelUsed,
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isGeneratingAgentText = false,
                            snackbarMessage = err.localizedMessage ?: "Agent generation failed.",
                        )
                    }
                },
            )
        }
    }

    fun sendLiveAgentOutputToVoices() {
        val out = _uiState.value.liveAgentOutput.trim()
        if (out.isEmpty()) return
        _uiState.update {
            it.copy(
                scriptText = out.take(6000),
                activeTab = MainNavTab.VOICES,
                voicesSubMode = VoicesSubMode.SPEECH,
                snackbarMessage = "Agent script loaded into Voices TTS",
            )
        }
    }

    fun updateDialogueTurnText(turnId: String, text: String) {
        _uiState.update { state ->
            state.copy(
                dialogueTurns = state.dialogueTurns.map { turn ->
                    if (turn.id == turnId) turn.copy(text = text) else turn
                }
            )
        }
    }

    fun toggleDialogueTurnSpeaker(turnId: String) {
        _uiState.update { state ->
            state.copy(
                dialogueTurns = state.dialogueTurns.map { turn ->
                    if (turn.id == turnId) {
                        turn.copy(speakerIndex = if (turn.speakerIndex == 1) 2 else 1)
                    } else {
                        turn
                    }
                }
            )
        }
    }

    fun addDialogueTurn() {
        _uiState.update { state ->
            val nextSpeaker = if (state.dialogueTurns.lastOrNull()?.speakerIndex == 1) 2 else 1
            state.copy(
                dialogueTurns = state.dialogueTurns + DialogueTurn(
                    id = UUID.randomUUID().toString().take(8),
                    speakerIndex = nextSpeaker,
                    text = "",
                )
            )
        }
    }

    fun removeDialogueTurn(turnId: String) {
        _uiState.update { state ->
            if (state.dialogueTurns.size <= 1) state
            else state.copy(dialogueTurns = state.dialogueTurns.filterNot { it.id == turnId })
        }
    }

    /**
     * One-time record & permanent lock preview:
     * Never hits Gemini API again once saved locally or in Firestore.
     */
    fun previewVoice(voice: VoiceProfile, customSpeed: Float? = null) {
        val currentPlayer = audioPlayer.state.value
        val trackId = "sample_${voice.id}"
        if (currentPlayer.activeTrackId == trackId && currentPlayer.isPlaying) {
            audioPlayer.togglePlayPause()
            return
        }

        val state = _uiState.value
        if (state.previewLoadingVoiceId != null) return

        viewModelScope.launch {
            _uiState.update { it.copy(previewLoadingVoiceId = voice.id) }
            val result = repository.getOrRecordVoiceSample(
                sessionUid = currentUserId,
                voice = voice,
                bassGainDb = state.bassGainDb,
                clarityGainDb = state.clarityGainDb,
                normalizeVolume = state.normalizeVolume,
                preferredModel = state.selectedModel,
            )
            _uiState.update { it.copy(previewLoadingVoiceId = null) }

            result.fold(
                onSuccess = { sample ->
                    deviceTtsBackupPlayer.stop()
                    val badge = if (voice.id.startsWith("cv_")) "HF Voice Clone" else "Gemini Flash TTS"
                    audioPlayer.playFile(
                        trackId = trackId,
                        file = sample.file,
                        voiceName = voice.nameEn,
                        subtitle = if (sample.fromCache) "Saved Sample • 0 API" else "Recorded & Locked",
                        speed = customSpeed ?: state.speakingSpeed,
                        isSample = true,
                        engineBadge = badge,
                    )
                    refreshCacheStats()
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(snackbarMessage = error.localizedMessage ?: "Preview failed")
                    }
                },
            )
        }
    }

    fun generateSpeech() {
        val state = _uiState.value
        if (state.synthesisState is SynthesisUiState.Loading) return

        viewModelScope.launch {
            _uiState.update { it.copy(synthesisState = SynthesisUiState.Loading) }
            val result = repository.generateAndSaveSpeech(
                sessionUid = currentUserId,
                scriptText = state.scriptText,
                voice = state.selectedVoice,
                customStyle = state.customStyle,
                speed = state.speakingSpeed,
                preferredModel = state.selectedModel,
                quotaSaverSingleCall = state.quotaSaverMode,
                masteringPreset = state.masteringPreset,
                bassGainDb = state.bassGainDb,
                clarityGainDb = state.clarityGainDb,
                normalizeVolume = state.normalizeVolume,
            )

            result.fold(
                onSuccess = { output ->
                    val modeTag = if (state.quotaSaverMode) "Single-Call" else "Director"
                    _uiState.update {
                        it.copy(
                            synthesisState = SynthesisUiState.Success("Ready • ${output.modelUsed} ($modeTag)"),
                        )
                    }
                    deviceTtsBackupPlayer.stop()
                    val badge = if (state.selectedVoice.id.startsWith("cv_") || output.modelUsed.contains("HF Clone", ignoreCase = true)) {
                        "HF Voice Clone"
                    } else {
                        "Gemini Flash TTS"
                    }
                    audioPlayer.playFile(
                        trackId = output.historyId,
                        file = output.file,
                        voiceName = state.selectedVoice.nameEn,
                        subtitle = "${state.selectedVoice.languageTag} • ${state.masteringPreset.labelEn}",
                        speed = state.speakingSpeed,
                        isSample = false,
                        engineBadge = badge,
                    )
                    refreshCacheStats()
                },
                onFailure = { error ->
                    val exhausted = error is AllGeminiKeysExhaustedException ||
                        "cooldown" in error.message.orEmpty().lowercase() ||
                        "429" in error.message.orEmpty()
                    _uiState.update {
                        it.copy(
                            allKeysCooldownBanner = exhausted,
                            synthesisState = SynthesisUiState.Error(
                                error.localizedMessage ?: "Speech generation failed."
                            )
                        )
                    }
                },
            )
        }
    }

    fun generateDialogue() {
        val state = _uiState.value
        if (state.synthesisState is SynthesisUiState.Loading) return

        viewModelScope.launch {
            _uiState.update { it.copy(synthesisState = SynthesisUiState.Loading) }
            val result = repository.generateAndSaveDialogue(
                sessionUid = currentUserId,
                turns = state.dialogueTurns,
                speakerOne = state.selectedVoice,
                speakerTwo = state.speakerTwoVoice,
                customStyle = state.customStyle,
                speed = state.speakingSpeed,
                preferredModel = state.selectedModel,
                masteringPreset = state.masteringPreset,
                bassGainDb = state.bassGainDb,
                clarityGainDb = state.clarityGainDb,
                normalizeVolume = state.normalizeVolume,
            )

            result.fold(
                onSuccess = { output ->
                    _uiState.update {
                        it.copy(
                            allKeysCooldownBanner = false,
                            synthesisState = SynthesisUiState.Success("Dialogue ready • ${output.modelUsed}"),
                        )
                    }
                    deviceTtsBackupPlayer.stop()
                    audioPlayer.playFile(
                        trackId = output.historyId,
                        file = output.file,
                        voiceName = "${state.selectedVoice.nameEn} & ${state.speakerTwoVoice.nameEn}",
                        subtitle = "Dialogue • ${state.masteringPreset.labelEn}",
                        speed = state.speakingSpeed,
                        isSample = false,
                        engineBadge = "Gemini Flash TTS",
                    )
                    refreshCacheStats()
                },
                onFailure = { error ->
                    val exhausted = error is AllGeminiKeysExhaustedException ||
                        "cooldown" in error.message.orEmpty().lowercase() ||
                        "429" in error.message.orEmpty()
                    _uiState.update {
                        it.copy(
                            allKeysCooldownBanner = exhausted,
                            synthesisState = SynthesisUiState.Error(
                                error.localizedMessage ?: "Dialogue generation failed."
                            )
                        )
                    }
                },
            )
        }
    }

    fun playHistoryItem(item: SpeechHistoryDoc) {
        val current = audioPlayer.state.value
        if (current.activeTrackId == item.id) {
            audioPlayer.togglePlayPause()
            return
        }
        viewModelScope.launch {
            val file = repository.resolveLocalHistoryFile(currentUserId, item)
            if (file != null && file.exists()) {
                deviceTtsBackupPlayer.stop()
                val badge = if (item.voiceId.startsWith("cv_") || item.modelUsed.contains("HF Clone", ignoreCase = true)) {
                    "HF Voice Clone"
                } else {
                    "Gemini Flash TTS"
                }
                audioPlayer.playFile(
                    trackId = item.id,
                    file = file,
                    voiceName = item.voiceName,
                    subtitle = "${item.languageLabel} • ${MasteringPreset.fromNameOrDefault(item.masteringPreset).labelEn}",
                    speed = item.speed.toFloat().coerceIn(0.6f, 1.6f),
                    isSample = false,
                    engineBadge = badge,
                )
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = "Audio file is not cached locally on this device.")
                }
            }
        }
    }

    fun loadHistoryIntoEditor(item: SpeechHistoryDoc) {
        val primaryVoice = com.example.studio.resolveVoiceById(
            id = item.voiceId,
            designedVoices = proStudio.designedVoices.value,
            clonedVoices = studioTools.clonedVoices.value,
        )
        val secondVoice = item.speakerTwoId?.let {
            com.example.studio.resolveVoiceById(
                id = it,
                designedVoices = proStudio.designedVoices.value,
                clonedVoices = studioTools.clonedVoices.value,
            )
        }
        _uiState.update { state ->
            state.copy(
                activeTab = MainNavTab.VOICES,
                voicesSubMode = if (item.dialogueMode) VoicesSubMode.DIALOGUE else VoicesSubMode.SPEECH,
                selectedVoice = primaryVoice,
                speakerTwoVoice = secondVoice ?: state.speakerTwoVoice,
                scriptText = if (item.dialogueMode) state.scriptText else item.scriptText,
                customStyle = item.styleLabel,
                speakingSpeed = item.speed.toFloat().coerceIn(0.6f, 1.6f),
            )
        }
    }

    fun deleteHistoryItem(item: SpeechHistoryDoc) {
        viewModelScope.launch {
            if (audioPlayer.state.value.activeTrackId == item.id) {
                audioPlayer.stopAndClear()
            }
            val result = repository.deleteHistoryItem(currentUserId, item.id)
            result.onFailure { err ->
                _uiState.update { it.copy(snackbarMessage = err.localizedMessage ?: "Failed to delete") }
            }
            refreshCacheStats()
        }
    }

    // Mini Player Controls
    fun togglePlayPause() = audioPlayer.togglePlayPause()
    fun seekBackward10s() = audioPlayer.seekBy(-10_000L)
    fun seekForward10s() = audioPlayer.seekBy(10_000L)
    fun seekTo(positionMs: Long) = audioPlayer.seekTo(positionMs)

    fun requestDownloadCurrentTrack() {
        val player = audioPlayer.state.value
        val file = player.activeFile ?: return
        _uiState.update {
            it.copy(
                exportTargetFile = file,
                exportTargetName = player.activeVoiceName,
            )
        }
    }

    fun requestDownloadFile(file: File, displayName: String) {
        if (!file.exists()) {
            _uiState.update { it.copy(snackbarMessage = "Audio file is not available locally.") }
            return
        }
        _uiState.update {
            it.copy(
                exportTargetFile = file,
                exportTargetName = displayName,
            )
        }
    }

    fun requestDownloadHistoryItem(item: SpeechHistoryDoc) {
        viewModelScope.launch {
            val file = repository.resolveLocalHistoryFile(currentUserId, item)
            if (file != null && file.exists()) {
                _uiState.update {
                    it.copy(
                        exportTargetFile = file,
                        exportTargetName = item.voiceName,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(snackbarMessage = "Audio file not available locally.")
                }
            }
        }
    }

    fun dismissExportDialog() {
        _uiState.update { it.copy(exportTargetFile = null, exportTargetName = "") }
    }

    fun exportAudio(context: Context, exportAsM4a: Boolean, savedMessageBuilder: (String) -> String) {
        val file = _uiState.value.exportTargetFile ?: return
        val name = _uiState.value.exportTargetName
        dismissExportDialog()

        viewModelScope.launch {
            val res = StudioAudioProcessor.exportAudioToPublicMusic(
                context = context,
                sourceFile = file,
                displayName = name,
                exportAsM4a = exportAsM4a,
            )
            res.fold(
                onSuccess = { savedName ->
                    _uiState.update { it.copy(snackbarMessage = savedMessageBuilder(savedName)) }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(snackbarMessage = err.localizedMessage ?: "Export failed") }
                },
            )
        }
    }

    // Settings -> Voice Settings Actions
    fun updateDraftVoice(voice: VoiceProfile) {
        _uiState.update { it.copy(draftVoice = voice) }
    }

    fun updateDraftModel(model: String) {
        _uiState.update { it.copy(draftModel = model) }
    }

    fun updateDraftSpeed(speed: Float) {
        _uiState.update { it.copy(draftSpeed = speed.coerceIn(0.6f, 1.6f)) }
    }

    fun updateDraftBassGain(gainDb: Float) {
        _uiState.update { it.copy(draftBassGainDb = gainDb.coerceIn(0f, 8f)) }
    }

    fun updateDraftClarityGain(gainDb: Float) {
        _uiState.update { it.copy(draftClarityGainDb = gainDb.coerceIn(0f, 8f)) }
    }

    fun updateDraftNormalizeVolume(enabled: Boolean) {
        _uiState.update { it.copy(draftNormalizeVolume = enabled) }
    }

    fun updateSettingsGenderFilter(gender: VoiceGender?) {
        _uiState.update { it.copy(settingsGenderFilter = gender) }
    }

    fun updateSettingsLanguageFilter(lang: String) {
        _uiState.update { it.copy(settingsLanguageFilter = lang) }
    }

    fun testDraftVoice() {
        val state = _uiState.value
        previewVoice(state.draftVoice, customSpeed = state.draftSpeed)
    }

    fun applyDraftVoice(appliedMsg: String) {
        _uiState.update { state ->
            audioPlayer.setPlaybackSpeed(state.draftSpeed)
            repository.syncActiveTtsModel(state.draftModel)
            state.copy(
                selectedVoice = state.draftVoice,
                selectedModel = state.draftModel,
                speakingSpeed = state.draftSpeed,
                bassGainDb = state.draftBassGainDb,
                clarityGainDb = state.draftClarityGainDb,
                normalizeVolume = state.draftNormalizeVolume,
                snackbarMessage = appliedMsg,
            )
        }
    }

    fun saveDraftVoice(savedMsg: String) {
        val state = _uiState.value
        applyDraftVoice(savedMsg)
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingSettings = true) }
            val result = repository.saveVoicePreferences(
                sessionUid = currentUserId,
                voiceId = state.draftVoice.id,
                voiceModel = state.draftModel,
                speakingSpeed = state.draftSpeed,
                masteringPreset = state.masteringPreset,
                bassGainDb = state.draftBassGainDb,
                clarityGainDb = state.draftClarityGainDb,
                normalizeVolume = state.draftNormalizeVolume,
            )
            _uiState.update {
                it.copy(
                    isSavingSettings = false,
                    snackbarMessage = if (result.isSuccess) savedMsg else (result.exceptionOrNull()?.localizedMessage ?: "Failed to save"),
                )
            }
        }
    }

    fun resetVoiceSettings(resetMsg: String) {
        val defVoice = VoiceCatalog.defaultVoice
        val defPreset = MasteringPreset.STUDIO_WARMTH
        _uiState.update {
            it.copy(
                selectedVoice = defVoice,
                selectedModel = TtsModels.FLASH_LITE,
                speakingSpeed = 1.0f,
                masteringPreset = defPreset,
                bassGainDb = defPreset.bassGainDb,
                clarityGainDb = defPreset.clarityGainDb,
                normalizeVolume = defPreset.normalizeVolume,
                draftVoice = defVoice,
                draftModel = TtsModels.FLASH_LITE,
                draftSpeed = 1.0f,
                draftBassGainDb = defPreset.bassGainDb,
                draftClarityGainDb = defPreset.clarityGainDb,
                draftNormalizeVolume = defPreset.normalizeVolume,
                snackbarMessage = resetMsg,
            )
        }
        audioPlayer.setPlaybackSpeed(1.0f)
    }

    fun clearLocalCache(clearedMsg: String) {
        viewModelScope.launch {
            audioPlayer.stopAndClear()
            repository.clearLocalDiskCache(currentUserId)
            refreshCacheStats()
            _uiState.update { it.copy(snackbarMessage = clearedMsg) }
        }
    }

    fun refreshCacheStats() {
        viewModelScope.launch {
            val stats = repository.getCacheStats()
            _uiState.update { it.copy(cacheStats = stats) }
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun clearSynthesisState() {
        _uiState.update { it.copy(synthesisState = SynthesisUiState.Idle) }
    }

    override fun onCleared() {
        super.onCleared()
        proStudio.release()
        videoEditor.release()
        studioTools.release()
        audioPlayer.release()
        deviceTtsBackupPlayer.release()
    }
}
