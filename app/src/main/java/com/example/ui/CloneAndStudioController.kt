package com.example.ui

import android.net.Uri
import com.example.audio.LiveRecordingState
import com.example.audio.LiveVoiceRecorder
import com.example.audio.StudioAudioProcessor
import com.example.audio.VoxAudioPlayer
import com.example.data.local.ClonedVoiceEntity
import com.example.data.local.GeneratedSfxEntity
import com.example.data.model.SfxType
import com.example.data.model.SpeechHistoryDoc
import com.example.data.remote.AiSfxSpacePreset
import com.example.data.remote.CloneLanguageOption
import com.example.data.remote.VoiceCloneSpacePreset
import com.example.data.repository.VoxRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

class CloneAndStudioController(
    private val repository: VoxRepository,
    private val scope: CoroutineScope,
    private val currentUserId: String,
    private val audioPlayer: VoxAudioPlayer,
    private val showSnackbar: (String) -> Unit,
    private val requestExport: (File, String) -> Unit,
    private val jumpToStudioMixer: () -> Unit,
    private val onUseClonedVoiceInMainTts: (ClonedVoiceEntity) -> Unit = {},
    private val onClonedVoiceRenamed: (String, String) -> Unit = { _, _ -> },
    private val onClonedVoiceDeleted: (String) -> Unit = {},
) {
    private val liveRecorder = LiveVoiceRecorder()
    val liveRecordingState: StateFlow<LiveRecordingState> = liveRecorder.state

    private val _cloneState = MutableStateFlow(CloneTabUiState())
    val cloneState: StateFlow<CloneTabUiState> = _cloneState.asStateFlow()

    private val _studioState = MutableStateFlow(StudioAudioToolsUiState())
    val studioState: StateFlow<StudioAudioToolsUiState> = _studioState.asStateFlow()

    val clonedVoices: StateFlow<List<ClonedVoiceEntity>> =
        repository.observeClonedVoices(currentUserId)
            .catch { emit(emptyList()) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val generatedSfxHistory: StateFlow<List<GeneratedSfxEntity>> =
        repository.observeGeneratedSfx(currentUserId)
            .catch { emit(emptyList()) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5000L), emptyList())

    // ==================== CLONE TAB ACTIONS ====================

    fun startMicRecording() {
        if (liveRecordingState.value.isRecording) return
        audioPlayer.stopAndClear()
        val destFile = repository.createDraftRecordingFile()
        liveRecorder.startRecording(destFile) { result ->
            result.fold(
                onSuccess = { wavFile ->
                    scope.launch {
                        val report = repository.analyzeWavFile(wavFile)
                        _cloneState.update {
                            it.copy(
                                draftSampleFile = wavFile,
                                draftSampleName = "Mic Recording (${String.format(java.util.Locale.US, "%.1fs", report.durationSec)})",
                                draftQualityReport = report,
                                selectedSavedVoiceId = null,
                                cloneErrorMessage = null,
                            )
                        }
                    }
                },
                onFailure = { err ->
                    _cloneState.update {
                        it.copy(cloneErrorMessage = err.localizedMessage ?: "Microphone recording failed.")
                    }
                },
            )
        }
    }

    fun stopMicRecording() {
        liveRecorder.stopRecording()
    }

    fun importCloneSampleUri(uri: Uri) {
        if (_cloneState.value.isImportingSample) return
        scope.launch {
            _cloneState.update { it.copy(isImportingSample = true, cloneErrorMessage = null) }
            val res = repository.importAudioUriAsNormalizedWav(uri, "clone_upload")
            res.fold(
                onSuccess = { (wavFile, report) ->
                    _cloneState.update {
                        it.copy(
                            isImportingSample = false,
                            draftSampleFile = wavFile,
                            draftSampleName = "Uploaded Sample (${String.format(java.util.Locale.US, "%.1fs", report.durationSec)})",
                            draftQualityReport = report,
                            selectedSavedVoiceId = null,
                        )
                    }
                },
                onFailure = { err ->
                    _cloneState.update {
                        it.copy(
                            isImportingSample = false,
                            cloneErrorMessage = err.localizedMessage ?: "Could not decode selected audio file.",
                        )
                    }
                },
            )
        }
    }

    fun togglePlayCloneSample() {
        val file = _cloneState.value.draftSampleFile ?: return
        if (!file.exists()) return
        val trackId = "clone_sample_preview_${file.name}"
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = file,
                voiceName = _cloneState.value.draftSampleName.ifBlank { "Voice Sample" },
                subtitle = "Reference Sample Preview",
                speed = 1.0f,
                isSample = true,
                engineBadge = "HF Voice Clone",
            )
        }
    }

    fun selectCloneSpacePreset(preset: VoiceCloneSpacePreset) {
        _cloneState.update { it.copy(selectedSpacePreset = preset, cloneErrorMessage = null) }
    }

    fun updateCustomCloneSpaceUrl(url: String) {
        _cloneState.update { it.copy(customSpaceUrl = url, cloneErrorMessage = null) }
    }

    fun selectCloneLanguage(lang: CloneLanguageOption) {
        _cloneState.update { it.copy(selectedLanguage = lang) }
    }

    fun updateCloneReferenceTranscript(text: String) {
        _cloneState.update { it.copy(referenceTranscript = text) }
    }

    fun updateCloneTargetText(text: String) {
        _cloneState.update { it.copy(targetText = text) }
    }

    fun updateCustomVoiceName(name: String) {
        _cloneState.update { it.copy(customVoiceName = name) }
    }

    fun selectSavedClonedVoice(voice: ClonedVoiceEntity) {
        val sampleFile = File(voice.sampleFilePath)
        val preset = VoiceCloneSpacePreset.entries.firstOrNull { it.id == voice.spacePresetId }
            ?: VoiceCloneSpacePreset.CHATTERBOX_MULTILINGUAL
        val lang = CloneLanguageOption.entries.firstOrNull { it.code == voice.languageCode }
            ?: CloneLanguageOption.HINDI
        val latestOut = voice.lastOutputFilePath?.let { File(it) }?.takeIf { it.exists() }

        scope.launch {
            val report = if (sampleFile.exists()) repository.analyzeWavFile(sampleFile) else null
            _cloneState.update {
                it.copy(
                    selectedSavedVoiceId = voice.id,
                    customVoiceName = voice.name,
                    selectedSpacePreset = preset,
                    customSpaceUrl = voice.customSpaceUrl,
                    selectedLanguage = lang,
                    draftSampleFile = sampleFile.takeIf { f -> f.exists() },
                    draftSampleName = "${voice.name} (Saved Sample)",
                    draftQualityReport = report,
                    targetText = it.targetText.ifBlank { voice.lastSynthesizedText },
                    latestClonedOutputFile = latestOut ?: it.latestClonedOutputFile,
                    cloneErrorMessage = null,
                )
            }
            showSnackbar("Loaded saved voice: ${voice.name}")
        }
    }

    fun saveCurrentVoiceProfile() {
        val st = _cloneState.value
        val sampleFile = st.draftSampleFile
        if (sampleFile == null || !sampleFile.exists() || sampleFile.length() <= 44L) {
            showSnackbar("Record or upload a voice sample first.")
            return
        }
        val name = st.customVoiceName.trim().ifBlank {
            "My Real Voice ${clonedVoices.value.size + 1}"
        }
        if (st.isSavingProfile) return

        scope.launch {
            _cloneState.update { it.copy(isSavingProfile = true) }
            val report = st.draftQualityReport ?: repository.analyzeWavFile(sampleFile)
            val res = repository.saveClonedVoiceProfile(
                sessionUid = currentUserId,
                name = name,
                spacePresetId = st.selectedSpacePreset.id,
                customSpaceUrl = st.customSpaceUrl,
                languageCode = st.selectedLanguage.code,
                sampleWavFile = sampleFile,
                qualityReport = report,
                lastOutputFile = st.latestClonedOutputFile,
                lastText = st.targetText,
            )
            res.fold(
                onSuccess = { saved ->
                    val permFile = File(saved.sampleFilePath)
                    _cloneState.update {
                        it.copy(
                            isSavingProfile = false,
                            selectedSavedVoiceId = saved.id,
                            customVoiceName = saved.name,
                            draftSampleFile = permFile.takeIf { f -> f.exists() } ?: sampleFile,
                            draftSampleName = "${saved.name} (Saved Permanently)",
                            draftQualityReport = report,
                        )
                    }
                    showSnackbar("Saved '${saved.name}' permanently to Voice Library")
                },
                onFailure = { err ->
                    _cloneState.update { it.copy(isSavingProfile = false) }
                    showSnackbar(err.localizedMessage ?: "Failed to save voice profile.")
                },
            )
        }
    }

    fun generateClonedSpeech() {
        val st = _cloneState.value
        if (st.isCloning) return
        val sampleFile = st.draftSampleFile
        if (sampleFile == null || !sampleFile.exists()) {
            _cloneState.update { it.copy(cloneErrorMessage = "Record or upload a 6–30s voice sample first.") }
            return
        }
        val targetText = st.targetText.trim()
        if (targetText.isEmpty()) {
            _cloneState.update { it.copy(cloneErrorMessage = "Enter text for your cloned voice to speak.") }
            return
        }
        val spaceUrlOrSlug = if (st.selectedSpacePreset == VoiceCloneSpacePreset.CUSTOM) {
            st.customSpaceUrl.trim()
        } else {
            st.selectedSpacePreset.defaultUrl
        }
        if (spaceUrlOrSlug.isBlank()) {
            _cloneState.update { it.copy(cloneErrorMessage = "Enter a valid Hugging Face Space URL or owner/space slug.") }
            return
        }

        scope.launch {
            _cloneState.update { it.copy(isCloning = true, cloneErrorMessage = null) }
            val res = repository.synthesizeClonedSpeech(
                sessionUid = currentUserId,
                spaceUrlOrSlug = spaceUrlOrSlug,
                referenceWavFile = sampleFile,
                targetText = targetText,
                language = st.selectedLanguage,
                referenceTranscript = st.referenceTranscript,
                savedVoiceId = st.selectedSavedVoiceId,
            )
            res.fold(
                onSuccess = { outFile ->
                    _cloneState.update {
                        it.copy(
                            isCloning = false,
                            latestClonedOutputFile = outFile,
                            cloneErrorMessage = null,
                        )
                    }
                    val displayName = st.customVoiceName.trim().ifBlank { "Cloned Voice" }
                    audioPlayer.playFile(
                        trackId = "cloned_${outFile.name}",
                        file = outFile,
                        voiceName = displayName,
                        subtitle = "${st.selectedSpacePreset.label} • ${st.selectedLanguage.label}",
                        speed = 1.0f,
                        isSample = false,
                        engineBadge = "HF Voice Clone",
                    )
                    showSnackbar("Cloned voice audio ready")
                },
                onFailure = { err ->
                    _cloneState.update {
                        it.copy(
                            isCloning = false,
                            cloneErrorMessage = err.localizedMessage ?: "Voice cloning Space request failed.",
                        )
                    }
                },
            )
        }
    }

    fun playClonedVoiceOutput(file: File, title: String) {
        if (!file.exists()) {
            showSnackbar("Audio file missing.")
            return
        }
        val trackId = "cloned_${file.name}"
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = file,
                voiceName = title,
                subtitle = "Cloned Voice Output",
                speed = 1.0f,
                isSample = false,
                engineBadge = "HF Voice Clone",
            )
        }
    }

    fun playSavedClonedVoiceSample(voice: ClonedVoiceEntity) {
        val sampleFile = File(voice.sampleFilePath)
        if (!sampleFile.exists() || sampleFile.length() <= 44L) {
            showSnackbar("Saved voice sample file is missing.")
            return
        }
        val trackId = "cloned_sample_${voice.id}"
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = sampleFile,
                voiceName = voice.name,
                subtitle = "My Cloned Voice Sample (0 API)",
                speed = 1.0f,
                isSample = true,
                engineBadge = "HF Voice Clone",
            )
        }
    }

    fun useSavedClonedVoiceInMainTts(voice: ClonedVoiceEntity) {
        val sampleFile = File(voice.sampleFilePath)
        if (!sampleFile.exists() || sampleFile.length() <= 44L) {
            showSnackbar("Saved voice sample file is missing.")
            return
        }
        onUseClonedVoiceInMainTts(voice)
    }

    fun renameSavedClonedVoice(voice: ClonedVoiceEntity, newName: String) {
        val clean = newName.trim().take(60)
        if (clean.isEmpty()) {
            showSnackbar("Enter a valid voice name.")
            return
        }
        scope.launch {
            val res = repository.renameClonedVoice(voice.id, clean)
            res.fold(
                onSuccess = { savedName ->
                    if (_cloneState.value.selectedSavedVoiceId == voice.id) {
                        _cloneState.update {
                            it.copy(
                                customVoiceName = savedName,
                                draftSampleName = "$savedName (Saved Permanently)",
                            )
                        }
                    }
                    onClonedVoiceRenamed(voice.id, savedName)
                    showSnackbar("Renamed voice to '$savedName'")
                },
                onFailure = { err ->
                    showSnackbar(err.localizedMessage ?: "Failed to rename voice.")
                },
            )
        }
    }

    fun deleteSavedClonedVoice(voice: ClonedVoiceEntity) {
        scope.launch {
            repository.deleteClonedVoice(currentUserId, voice.id)
            if (_cloneState.value.selectedSavedVoiceId == voice.id) {
                _cloneState.update { it.copy(selectedSavedVoiceId = null) }
            }
            onClonedVoiceDeleted(voice.id)
            showSnackbar("Deleted '${voice.name}'")
        }
    }

    fun sendClonedAudioToMixer(file: File, label: String) {
        if (!file.exists()) return
        _studioState.update {
            it.copy(
                activeSubTab = StudioSubTab.MUSIC_MIXER,
                mixerVoiceFile = file,
                mixerVoiceLabel = label,
            )
        }
        jumpToStudioMixer()
        showSnackbar("Loaded '$label' into Music Mixer")
    }

    // ==================== STUDIO TAB: AI SFX & INSTANT SFX ====================

    fun selectStudioSubTab(tab: StudioSubTab) {
        _studioState.update { it.copy(activeSubTab = tab) }
    }

    fun updateAiSfxPrompt(prompt: String) {
        _studioState.update { it.copy(aiSfxPrompt = prompt) }
    }

    fun updateAiSfxDuration(seconds: Float) {
        _studioState.update { it.copy(aiSfxDurationSec = seconds.coerceIn(2f, 10f)) }
    }

    fun selectAiSfxPreset(preset: AiSfxSpacePreset) {
        _studioState.update { it.copy(selectedAiSfxPreset = preset, aiSfxError = null) }
    }

    fun updateCustomAiSfxSpaceUrl(url: String) {
        _studioState.update { it.copy(customAiSfxSpaceUrl = url, aiSfxError = null) }
    }

    fun generateAiSfxVariations() {
        val st = _studioState.value
        if (st.isGeneratingAiSfx) return
        val prompt = st.aiSfxPrompt.trim()
        if (prompt.isEmpty()) {
            _studioState.update { it.copy(aiSfxError = "Enter a sound effect description first.") }
            return
        }
        val urlOrSlug = if (st.selectedAiSfxPreset == AiSfxSpacePreset.CUSTOM) {
            st.customAiSfxSpaceUrl.trim()
        } else {
            st.selectedAiSfxPreset.defaultUrl
        }
        if (urlOrSlug.isBlank()) {
            _studioState.update { it.copy(aiSfxError = "Enter a valid Hugging Face Text-to-Audio Space URL.") }
            return
        }

        scope.launch {
            _studioState.update { it.copy(isGeneratingAiSfx = true, aiSfxError = null) }
            val res = repository.generateAiSfxVariations(
                sessionUid = currentUserId,
                spaceUrlOrSlug = urlOrSlug,
                spaceLabel = st.selectedAiSfxPreset.label,
                prompt = prompt,
                durationSec = st.aiSfxDurationSec,
            )
            res.fold(
                onSuccess = { list ->
                    _studioState.update {
                        it.copy(
                            isGeneratingAiSfx = false,
                            latestSfxVariations = list,
                            aiSfxError = null,
                        )
                    }
                    list.firstOrNull()?.let { first ->
                        playAudioFileGeneric(
                            trackId = "ai_sfx_${first.id}",
                            file = File(first.localFilePath),
                            title = "${first.prompt.take(36)} (Var #${first.variationIndex})",
                            subtitle = "${first.spaceLabel} • Seed ${first.seed}",
                        )
                    }
                },
                onFailure = { err ->
                    _studioState.update {
                        it.copy(
                            isGeneratingAiSfx = false,
                            aiSfxError = err.localizedMessage ?: "AI Sound Effects Space request failed.",
                        )
                    }
                },
            )
        }
    }

    fun playGeneratedSfx(item: GeneratedSfxEntity) {
        playAudioFileGeneric(
            trackId = "ai_sfx_${item.id}",
            file = File(item.localFilePath),
            title = "${item.prompt.take(36)} (Var #${item.variationIndex})",
            subtitle = "${item.spaceLabel} • ${item.durationSec.toInt()}s • Seed ${item.seed}",
        )
    }

    fun deleteGeneratedSfx(item: GeneratedSfxEntity) {
        scope.launch {
            repository.deleteGeneratedSfx(currentUserId, item.id)
        }
    }

    fun playInstantStudioSfx(type: SfxType) {
        scope.launch {
            val file = repository.getInstantStudioSfxFile(type)
            playAudioFileGeneric(
                trackId = "instant_sfx_${type.key}",
                file = file,
                title = "Studio SFX: ${type.displayName}",
                subtitle = "Zero-API Synthesized WAV",
            )
        }
    }

    fun exportInstantStudioSfx(type: SfxType) {
        scope.launch {
            val file = repository.getInstantStudioSfxFile(type)
            requestExport(file, "SFX_${type.displayName}")
        }
    }

    // ==================== STUDIO TAB: AUDIO CLEANER (0 API) ====================

    fun importCleanerAudioUri(uri: Uri) {
        scope.launch {
            val res = repository.importAudioUriAsNormalizedWav(uri, "cleaner_src")
            res.fold(
                onSuccess = { (file, report) ->
                    _studioState.update {
                        it.copy(
                            cleanerSourceFile = file,
                            cleanerSourceLabel = "Uploaded Audio (${String.format(java.util.Locale.US, "%.1fs", report.durationSec)})",
                            cleanerCleanedFile = null,
                        )
                    }
                },
                onFailure = { err ->
                    showSnackbar(err.localizedMessage ?: "Unable to decode selected audio.")
                },
            )
        }
    }

    fun selectHistoryForCleaner(item: SpeechHistoryDoc) {
        scope.launch {
            val file = repository.resolveLocalHistoryFile(currentUserId, item)
            if (file != null && file.exists()) {
                _studioState.update {
                    it.copy(
                        cleanerSourceFile = file,
                        cleanerSourceLabel = "History: ${item.voiceName}",
                        cleanerCleanedFile = null,
                    )
                }
            } else {
                showSnackbar("Audio file not cached locally.")
            }
        }
    }

    fun selectClonedVoiceForCleaner(voice: ClonedVoiceEntity) {
        val outFile = voice.lastOutputFilePath?.let { File(it) }?.takeIf { it.exists() }
        val target = outFile ?: File(voice.sampleFilePath).takeIf { it.exists() }
        if (target == null) {
            showSnackbar("No audio file found for ${voice.name}.")
            return
        }
        _studioState.update {
            it.copy(
                cleanerSourceFile = target,
                cleanerSourceLabel = "Cloned: ${voice.name}",
                cleanerCleanedFile = null,
            )
        }
    }

    fun updateCleanerSettings(
        noiseReduction: Float? = null,
        bassDb: Float? = null,
        clarityDb: Float? = null,
        compressor: Float? = null,
    ) {
        _studioState.update {
            it.copy(
                cleanerNoiseReduction = noiseReduction?.coerceIn(0f, 1f) ?: it.cleanerNoiseReduction,
                cleanerBassDb = bassDb?.coerceIn(0f, 8f) ?: it.cleanerBassDb,
                cleanerClarityDb = clarityDb?.coerceIn(0f, 8f) ?: it.cleanerClarityDb,
                cleanerCompressor = compressor?.coerceIn(0f, 1f) ?: it.cleanerCompressor,
            )
        }
    }

    fun runAudioCleaner() {
        val st = _studioState.value
        val src = st.cleanerSourceFile
        if (src == null || !src.exists()) {
            showSnackbar("Pick a source track (History, Cloned Voice, or Upload WAV/MP3) first.")
            return
        }
        if (st.isCleaningAudio) return

        scope.launch {
            _studioState.update { it.copy(isCleaningAudio = true) }
            val res = repository.cleanVoiceAudioFile(
                sourceFile = src,
                noiseReduction = st.cleanerNoiseReduction,
                bassGainDb = st.cleanerBassDb,
                clarityGainDb = st.cleanerClarityDb,
                compressorStrength = st.cleanerCompressor,
            )
            res.fold(
                onSuccess = { (cleanedFile, durMs) ->
                    _studioState.update {
                        it.copy(
                            isCleaningAudio = false,
                            cleanerCleanedFile = cleanedFile,
                            cleanerDurationMs = durMs,
                            cleanerPlayingAfter = true,
                        )
                    }
                    playCleanerCompare(playCleaned = true)
                    showSnackbar("Audio cleaned & leveled (0 API)")
                },
                onFailure = { err ->
                    _studioState.update { it.copy(isCleaningAudio = false) }
                    showSnackbar(err.localizedMessage ?: "Audio cleaning failed.")
                },
            )
        }
    }

    fun playCleanerCompare(playCleaned: Boolean) {
        val st = _studioState.value
        val target = if (playCleaned) st.cleanerCleanedFile else st.cleanerSourceFile
        if (target == null || !target.exists()) return
        _studioState.update { it.copy(cleanerPlayingAfter = playCleaned) }
        val tag = if (playCleaned) "After (Cleaned)" else "Before (Original)"
        playAudioFileGeneric(
            trackId = "cleaner_${if (playCleaned) "after" else "before"}_${target.name}",
            file = target,
            title = st.cleanerSourceLabel.ifBlank { "Studio Audio" },
            subtitle = tag,
        )
    }

    fun sendCleanedToMixer() {
        val st = _studioState.value
        val file = st.cleanerCleanedFile ?: return
        _studioState.update {
            it.copy(
                activeSubTab = StudioSubTab.MUSIC_MIXER,
                mixerVoiceFile = file,
                mixerVoiceLabel = "${st.cleanerSourceLabel.ifBlank { "Voice" }} (Cleaned)",
                mixerOutputFile = null,
            )
        }
        showSnackbar("Cleaned voice loaded into Music Mixer")
    }

    // ==================== STUDIO TAB: AUTO-DUCKING MUSIC MIXER ====================

    fun importMixerVoiceUri(uri: Uri) {
        scope.launch {
            repository.importAudioUriAsNormalizedWav(uri, "mix_voice").fold(
                onSuccess = { (file, report) ->
                    _studioState.update {
                        it.copy(
                            mixerVoiceFile = file,
                            mixerVoiceLabel = "Uploaded Voice (${String.format(java.util.Locale.US, "%.1fs", report.durationSec)})",
                            mixerOutputFile = null,
                        )
                    }
                },
                onFailure = { showSnackbar(it.localizedMessage ?: "Failed to decode voice track.") },
            )
        }
    }

    fun importMixerMusicUri(uri: Uri) {
        scope.launch {
            repository.importAudioUriAsNormalizedWav(uri, "mix_music").fold(
                onSuccess = { (file, report) ->
                    _studioState.update {
                        it.copy(
                            mixerMusicFile = file,
                            mixerMusicLabel = "Background Music (${String.format(java.util.Locale.US, "%.1fs", report.durationSec)})",
                            mixerOutputFile = null,
                        )
                    }
                },
                onFailure = { showSnackbar(it.localizedMessage ?: "Failed to decode music track.") },
            )
        }
    }

    fun selectHistoryForMixerVoice(item: SpeechHistoryDoc) {
        scope.launch {
            val file = repository.resolveLocalHistoryFile(currentUserId, item)
            if (file != null && file.exists()) {
                _studioState.update {
                    it.copy(
                        mixerVoiceFile = file,
                        mixerVoiceLabel = "History: ${item.voiceName}",
                        mixerOutputFile = null,
                    )
                }
            } else {
                showSnackbar("Audio file not cached locally.")
            }
        }
    }

    fun selectClonedForMixerVoice(voice: ClonedVoiceEntity) {
        val outFile = voice.lastOutputFilePath?.let { File(it) }?.takeIf { it.exists() }
        val target = outFile ?: File(voice.sampleFilePath).takeIf { it.exists() } ?: return
        _studioState.update {
            it.copy(
                mixerVoiceFile = target,
                mixerVoiceLabel = "Cloned: ${voice.name}",
                mixerOutputFile = null,
            )
        }
    }

    fun updateMixerControls(
        musicVolume: Float? = null,
        autoDucking: Boolean? = null,
        duckDepth: Float? = null,
    ) {
        _studioState.update {
            it.copy(
                mixerMusicVolume = musicVolume?.coerceIn(0f, 1f) ?: it.mixerMusicVolume,
                mixerAutoDucking = autoDucking ?: it.mixerAutoDucking,
                mixerDuckDepth = duckDepth?.coerceIn(0.15f, 0.90f) ?: it.mixerDuckDepth,
            )
        }
    }

    fun runAutoDuckMix() {
        val st = _studioState.value
        val vFile = st.mixerVoiceFile
        val mFile = st.mixerMusicFile
        if (vFile == null || !vFile.exists()) {
            showSnackbar("Select or upload a voice track first.")
            return
        }
        if (mFile == null || !mFile.exists()) {
            showSnackbar("Upload a background music track (WAV/MP3) first.")
            return
        }
        if (st.isMixingAudio) return

        scope.launch {
            _studioState.update { it.copy(isMixingAudio = true) }
            val res = repository.mixVoiceWithMusicFiles(
                voiceFile = vFile,
                musicFile = mFile,
                musicVolume = st.mixerMusicVolume,
                autoDuckingEnabled = st.mixerAutoDucking,
                duckDepth = st.mixerDuckDepth,
            )
            res.fold(
                onSuccess = { (mixFile, durMs) ->
                    _studioState.update {
                        it.copy(
                            isMixingAudio = false,
                            mixerOutputFile = mixFile,
                            mixerOutputDurationMs = durMs,
                        )
                    }
                    playAudioFileGeneric(
                        trackId = "mix_${mixFile.name}",
                        file = mixFile,
                        title = "Mixed Track (${st.mixerVoiceLabel.take(24)})",
                        subtitle = if (st.mixerAutoDucking) "Auto-Ducking Mix • 0 API" else "Standard Mix • 0 API",
                    )
                    showSnackbar("Voice + Music mixed successfully")
                },
                onFailure = { err ->
                    _studioState.update { it.copy(isMixingAudio = false) }
                    showSnackbar(err.localizedMessage ?: "Audio mixing failed.")
                },
            )
        }
    }

    fun playAudioFileGeneric(
        trackId: String,
        file: File,
        title: String,
        subtitle: String,
    ) {
        if (!file.exists()) {
            showSnackbar("Audio file missing.")
            return
        }
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = file,
                voiceName = title,
                subtitle = subtitle,
                speed = 1.0f,
                isSample = false,
                engineBadge = "Studio Audio",
            )
        }
    }

    fun release() {
        liveRecorder.release()
    }
}
