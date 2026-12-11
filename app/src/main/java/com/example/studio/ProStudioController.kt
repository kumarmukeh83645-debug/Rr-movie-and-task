package com.example.studio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.audio.LiveRecordingState
import com.example.audio.LiveVoiceRecorder
import com.example.audio.StudioAudioProcessor
import com.example.audio.VoxAudioPlayer
import com.example.data.local.DesignedVoiceEntity
import com.example.data.local.LongFormProjectEntity
import com.example.data.model.TtsModels
import com.example.data.model.VoiceCatalog
import com.example.data.model.VoiceProfile
import com.example.data.repository.VoxRepository
import com.example.video.AudioMixConfig
import com.example.video.ColorAdjustmentParams
import com.example.video.VideoAspectRatio
import com.example.video.VideoAudioMixer
import com.example.video.VideoExporter
import com.example.video.VideoTimelineState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

sealed interface StudioVoicePickerTarget {
    data object VoiceChangerTarget : StudioVoicePickerTarget
    data object DubSpeakerOne : StudioVoicePickerTarget
    data object DubSpeakerTwo : StudioVoicePickerTarget
    data class LongFormBlock(val blockId: String) : StudioVoicePickerTarget
    data object LiveAgentVoice : StudioVoicePickerTarget
}

class ProStudioController(
    private val repository: VoxRepository,
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val currentUserId: String,
    private val audioPlayer: VoxAudioPlayer,
    private val preferredModelProvider: () -> String,
    private val showSnackbar: (String) -> Unit,
    private val requestExport: (File, String) -> Unit,
) {
    private val recorder = LiveVoiceRecorder()
    val recordingState: StateFlow<LiveRecordingState> = recorder.state

    private var activeRecorderTarget: String? = null // "vc" or "agent"
    private var dubExportJob: Job? = null

    val designedVoices: StateFlow<List<DesignedVoiceEntity>> =
        repository.observeDesignedVoices(currentUserId)
            .catch { emit(emptyList()) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val savedLongFormProjects: StateFlow<List<LongFormProjectEntity>> =
        repository.observeLongFormProjects(currentUserId)
            .catch { emit(emptyList()) }
            .stateIn(scope, SharingStarted.WhileSubscribed(5000L), emptyList())

    private val _voiceChangerState = MutableStateFlow(VoiceChangerUiState())
    val voiceChangerState: StateFlow<VoiceChangerUiState> = _voiceChangerState.asStateFlow()

    private val _voiceDesignerState = MutableStateFlow(VoiceDesignerUiState())
    val voiceDesignerState: StateFlow<VoiceDesignerUiState> = _voiceDesignerState.asStateFlow()

    private val _scribeState = MutableStateFlow(ScribeUiState())
    val scribeState: StateFlow<ScribeUiState> = _scribeState.asStateFlow()

    private val _dubbingState = MutableStateFlow(DubbingUiState())
    val dubbingState: StateFlow<DubbingUiState> = _dubbingState.asStateFlow()

    private val _longFormState = MutableStateFlow(LongFormUiState())
    val longFormState: StateFlow<LongFormUiState> = _longFormState.asStateFlow()

    private val _agentState = MutableStateFlow(ConversationalAgentUiState())
    val agentState: StateFlow<ConversationalAgentUiState> = _agentState.asStateFlow()

    private val _studioVoicePickerTarget = MutableStateFlow<StudioVoicePickerTarget?>(null)
    val studioVoicePickerTarget: StateFlow<StudioVoicePickerTarget?> = _studioVoicePickerTarget.asStateFlow()

    init {
        recorder.state
            .onEach { rec ->
                if (activeRecorderTarget == "agent" && rec.isRecording) {
                    val level = rec.waveformBars.lastOrNull() ?: 0.12f
                    _agentState.update { it.copy(orbPhase = AgentOrbPhase.LISTENING, micLevel = level) }
                }
            }
            .launchIn(scope)

        audioPlayer.state
            .onEach { ps ->
                val isAgentAudio = ps.activeTrackId?.startsWith("agent_reply_") == true
                _agentState.update { cur ->
                    when {
                        cur.isProcessingTurn -> cur
                        recorder.state.value.isRecording && activeRecorderTarget == "agent" -> cur
                        isAgentAudio && ps.isPlaying -> cur.copy(orbPhase = AgentOrbPhase.SPEAKING)
                        cur.orbPhase == AgentOrbPhase.SPEAKING && (!isAgentAudio || !ps.isPlaying) ->
                            cur.copy(orbPhase = AgentOrbPhase.IDLE)
                        else -> cur
                    }
                }
            }
            .launchIn(scope)
    }

    // ==================== IN-STUDIO VOICE PICKER ROUTING ====================

    fun openStudioVoicePicker(target: StudioVoicePickerTarget) {
        _studioVoicePickerTarget.value = target
    }

    fun closeStudioVoicePicker() {
        _studioVoicePickerTarget.value = null
    }

    fun onStudioVoiceSelected(voice: VoiceProfile) {
        when (val target = _studioVoicePickerTarget.value) {
            StudioVoicePickerTarget.VoiceChangerTarget ->
                _voiceChangerState.update { it.copy(targetVoice = voice) }
            StudioVoicePickerTarget.DubSpeakerOne ->
                _dubbingState.update { it.copy(speakerOneVoice = voice) }
            StudioVoicePickerTarget.DubSpeakerTwo ->
                _dubbingState.update { it.copy(speakerTwoVoice = voice) }
            is StudioVoicePickerTarget.LongFormBlock -> {
                _longFormState.update { cur ->
                    val updated = cur.paragraphs.map { b ->
                        if (b.id == target.blockId) {
                            b.copy(voiceId = voice.id, voiceName = voice.nameEn, renderedWavPath = null, durationMs = 0L)
                        } else b
                    }
                    cur.copy(paragraphs = updated, mergedAudioFile = null)
                }
                autoSaveLongFormProject()
            }
            StudioVoicePickerTarget.LiveAgentVoice ->
                _agentState.update { it.copy(agentVoice = voice) }
            null -> {}
        }
        _studioVoicePickerTarget.value = null
    }

    // ==================== 1. VOICE CHANGER ====================

    fun startVoiceChangerRecording() {
        if (recorder.state.value.isRecording) return
        audioPlayer.stopAndClear()
        activeRecorderTarget = "vc"
        val dest = repository.createDraftRecordingFile()
        recorder.startRecording(dest) { res ->
            activeRecorderTarget = null
            res.fold(
                onSuccess = { wav ->
                    val durMs = StudioAudioProcessor.computeDurationMs(wav)
                    _voiceChangerState.update {
                        it.copy(
                            sourceFile = wav,
                            sourceName = "Mic Recording (${String.format(Locale.US, "%.1fs", durMs / 1000f)})",
                            sourceDurationMs = durMs,
                            errorMessage = null,
                        )
                    }
                },
                onFailure = { err ->
                    _voiceChangerState.update { it.copy(errorMessage = err.localizedMessage ?: "Mic recording failed.") }
                },
            )
        }
    }

    fun stopActiveRecording() {
        recorder.stopRecording()
    }

    fun importVoiceChangerAudio(uri: Uri) {
        scope.launch {
            _voiceChangerState.update { it.copy(isImporting = true, errorMessage = null) }
            val res = repository.importAudioUriAsNormalizedWav(uri, "vc_src")
            res.fold(
                onSuccess = { (wavFile, report) ->
                    val name = resolveUriDisplayName(uri) ?: "Uploaded Audio"
                    _voiceChangerState.update {
                        it.copy(
                            isImporting = false,
                            sourceFile = wavFile,
                            sourceName = "$name (${String.format(Locale.US, "%.1fs", report.durationSec)})",
                            sourceDurationMs = (report.durationSec * 1000f).toLong(),
                        )
                    }
                },
                onFailure = { err ->
                    _voiceChangerState.update {
                        it.copy(isImporting = false, errorMessage = err.localizedMessage ?: "Could not decode audio file.")
                    }
                },
            )
        }
    }

    fun convertVoiceSpeechToSpeech() {
        val st = _voiceChangerState.value
        val src = st.sourceFile
        if (st.isConverting) return
        if (src == null || !src.exists()) {
            _voiceChangerState.update { it.copy(errorMessage = "Record or upload an audio file first.") }
            return
        }
        scope.launch {
            _voiceChangerState.update { it.copy(isConverting = true, errorMessage = null) }
            val res = repository.proStudio.convertVoiceSpeechToSpeech(
                sourceAudioFile = src,
                targetVoice = st.targetVoice,
                preferredModel = preferredModelProvider(),
            )
            res.fold(
                onSuccess = { out ->
                    _voiceChangerState.update {
                        it.copy(
                            isConverting = false,
                            detectedTranscriptWithTags = out.transcriptWithTags,
                            detectedMoodLabel = out.moodSummary,
                            convertedFile = out.convertedWavFile,
                            convertedDurationMs = out.durationMs,
                            modelUsed = out.modelUsed,
                            playingOriginal = false,
                        )
                    }
                    audioPlayer.playFile(
                        trackId = "vc_converted_${out.convertedWavFile.name}",
                        file = out.convertedWavFile,
                        voiceName = st.targetVoice.nameEn,
                        subtitle = "Voice Changer (${out.moodSummary})",
                        speed = 1.0f,
                    )
                    showSnackbar("Converted to ${st.targetVoice.nameEn}")
                },
                onFailure = { err ->
                    _voiceChangerState.update {
                        it.copy(isConverting = false, errorMessage = err.localizedMessage ?: "Voice conversion failed.")
                    }
                },
            )
        }
    }

    fun playVoiceChangerCompare(playOriginal: Boolean) {
        val st = _voiceChangerState.value
        val file = if (playOriginal) st.sourceFile else st.convertedFile
        if (file == null || !file.exists()) return
        _voiceChangerState.update { it.copy(playingOriginal = playOriginal) }
        val trackId = if (playOriginal) "vc_orig_${file.name}" else "vc_converted_${file.name}"
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = file,
                voiceName = if (playOriginal) "Original Recording" else st.targetVoice.nameEn,
                subtitle = if (playOriginal) st.sourceName else "Converted Voice",
                speed = 1.0f,
            )
        }
    }

    fun downloadVoiceChangerOutput() {
        val st = _voiceChangerState.value
        val file = st.convertedFile ?: return
        requestExport(file, "VoiceChanger_${st.targetVoice.nameEn}")
    }

    // ==================== 2. VOICE DESIGNER ====================

    fun updateDesignerAge(age: DesignerAgeGroup) = _voiceDesignerState.update { it.copy(age = age) }
    fun updateDesignerGender(gender: DesignerGenderOption) = _voiceDesignerState.update { it.copy(gender = gender) }
    fun updateDesignerAccent(accent: DesignerAccentOption) = _voiceDesignerState.update { it.copy(accent = accent) }
    fun updateDesignerStyle(style: DesignerStyleOption) = _voiceDesignerState.update { it.copy(style = style) }
    fun updateDesignerPrompt(prompt: String) = _voiceDesignerState.update { it.copy(promptText = prompt) }
    fun selectDesignerCandidate(index: Int) = _voiceDesignerState.update { it.copy(selectedCandidateIndex = index) }
    fun updateDesignerSaveName(name: String) = _voiceDesignerState.update { it.copy(customSaveName = name) }

    fun generateVoiceDesignerSamples() {
        val st = _voiceDesignerState.value
        if (st.isGenerating) return
        scope.launch {
            _voiceDesignerState.update { it.copy(isGenerating = true, errorMessage = null) }
            val res = repository.proStudio.generateVoiceDesignerSamples(
                age = st.age,
                gender = st.gender,
                accent = st.accent,
                style = st.style,
                promptText = st.promptText,
                preferredModel = preferredModelProvider(),
            )
            res.fold(
                onSuccess = { list ->
                    _voiceDesignerState.update {
                        it.copy(
                            isGenerating = false,
                            candidates = list,
                            selectedCandidateIndex = 0,
                            customSaveName = it.customSaveName.ifBlank { "${st.accent.label.split(" ").first()} ${st.style.label.split(" ").first()}" },
                        )
                    }
                    showSnackbar("Generated 3 custom voice samples")
                },
                onFailure = { err ->
                    _voiceDesignerState.update {
                        it.copy(isGenerating = false, errorMessage = err.localizedMessage ?: "Voice Designer failed.")
                    }
                },
            )
        }
    }

    fun playDesignerCandidate(candidate: VoiceDesignerCandidate) {
        val file = candidate.previewWavFile ?: return
        if (!file.exists()) return
        val trackId = "vd_cand_${candidate.id}"
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = file,
                voiceName = candidate.title,
                subtitle = "Designed Voice (${candidate.prebuiltVoiceName})",
                speed = 1.0f,
                isSample = true,
            )
        }
    }

    fun saveSelectedDesignedVoice() {
        val st = _voiceDesignerState.value
        val candidate = st.candidates.getOrNull(st.selectedCandidateIndex) ?: return
        if (st.isSaving) return
        val saveName = st.customSaveName.trim().ifBlank { candidate.title }

        scope.launch {
            _voiceDesignerState.update { it.copy(isSaving = true, errorMessage = null) }
            val res = repository.saveDesignedVoice(
                sessionUid = currentUserId,
                candidate = candidate,
                customName = saveName,
                age = st.age,
                gender = st.gender,
                accent = st.accent,
                style = st.style,
                promptText = st.promptText,
            )
            res.fold(
                onSuccess = { saved ->
                    _voiceDesignerState.update { it.copy(isSaving = false, customSaveName = "") }
                    showSnackbar("Saved '${saved.name}' to Voice Library!")
                },
                onFailure = { err ->
                    _voiceDesignerState.update {
                        it.copy(isSaving = false, errorMessage = err.localizedMessage ?: "Failed to save designed voice.")
                    }
                },
            )
        }
    }

    fun playSavedDesignedVoice(entity: DesignedVoiceEntity) {
        val file = File(entity.sampleWavPath)
        if (!file.exists()) {
            showSnackbar("Saved preview file not found; generate again to preview.")
            return
        }
        val trackId = "dv_saved_${entity.id}"
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = file,
                voiceName = entity.name,
                subtitle = "${entity.accentTag} • ${entity.styleTag}",
                speed = 1.0f,
                isSample = true,
            )
        }
    }

    fun deleteDesignedVoice(entity: DesignedVoiceEntity) {
        scope.launch {
            repository.deleteDesignedVoice(currentUserId, entity.id)
            showSnackbar("Deleted '${entity.name}'")
        }
    }

    // ==================== 3. SPEECH-TO-TEXT (SCRIBE) ====================

    fun setScribeLanguage(lang: ScribeLanguageOption) = _scribeState.update { it.copy(language = lang) }

    fun transcribeForScribe(uri: Uri, isVideo: Boolean) {
        val st = _scribeState.value
        if (st.isTranscribing) return
        val name = resolveUriDisplayName(uri) ?: if (isVideo) "Video File" else "Audio File"
        scope.launch {
            _scribeState.update {
                it.copy(
                    sourceName = name,
                    isVideoSource = isVideo,
                    isTranscribing = true,
                    errorMessage = null,
                    savedFileNotice = null,
                )
            }
            val res = repository.proStudio.transcribeUriWithDiarization(
                sourceUri = uri,
                isVideo = isVideo,
                language = st.language,
            )
            res.fold(
                onSuccess = { out ->
                    _scribeState.update {
                        it.copy(
                            isTranscribing = false,
                            segments = out.segments,
                            fullText = out.fullText,
                            modelUsed = out.modelUsed,
                        )
                    }
                },
                onFailure = { err ->
                    _scribeState.update {
                        it.copy(
                            isTranscribing = false,
                            errorMessage = err.localizedMessage ?: "Transcription failed.",
                        )
                    }
                },
            )
        }
    }

    fun copyScribeTranscript() {
        val txt = _scribeState.value.fullText
        if (txt.isBlank()) return
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("VoxStudio Transcript", txt))
        showSnackbar("Transcript copied to clipboard")
    }

    fun downloadScribeAsTxt() {
        val st = _scribeState.value
        if (st.segments.isEmpty()) return
        val content = ScribeFormatter.toPlainText(st.segments)
        val fileName = "VoxStudio_Transcript_${System.currentTimeMillis() / 1000}.txt"
        scope.launch {
            repository.proStudio.saveTextToPublicDownloads(appContext, fileName, content, "text/plain").fold(
                onSuccess = { name ->
                    _scribeState.update { it.copy(savedFileNotice = "Saved to Downloads/VoxStudio/$name") }
                    showSnackbar("Saved $name to Downloads/VoxStudio")
                },
                onFailure = { err -> showSnackbar(err.localizedMessage ?: "Failed to save .txt") },
            )
        }
    }

    fun downloadScribeAsSrt() {
        val st = _scribeState.value
        if (st.segments.isEmpty()) return
        val content = ScribeFormatter.toSrtText(st.segments)
        val fileName = "VoxStudio_Subtitles_${System.currentTimeMillis() / 1000}.srt"
        scope.launch {
            repository.proStudio.saveTextToPublicDownloads(appContext, fileName, content, "application/x-subrip").fold(
                onSuccess = { name ->
                    _scribeState.update { it.copy(savedFileNotice = "Saved to Downloads/VoxStudio/$name") }
                    showSnackbar("Saved $name to Downloads/VoxStudio")
                },
                onFailure = { err -> showSnackbar(err.localizedMessage ?: "Failed to save .srt") },
            )
        }
    }

    // ==================== 4. AUTO DUBBING STUDIO ====================

    fun setDubSourceLanguage(lang: DubLanguageOption) = _dubbingState.update { it.copy(sourceLanguage = lang) }
    fun setDubTargetLanguage(lang: DubLanguageOption) = _dubbingState.update { it.copy(targetLanguage = lang) }
    fun setDubOriginalVolume(vol: Float) = _dubbingState.update { it.copy(originalVideoVolume = vol.coerceIn(0f, 1f)) }
    fun setDubPreviewPlaying(playing: Boolean) = _dubbingState.update { it.copy(isPreviewPlaying = playing) }
    fun updateDubPreviewPosition(ms: Long) = _dubbingState.update { it.copy(previewPositionMs = ms) }

    fun loadMediaForDubbing(uri: Uri, isVideo: Boolean) {
        val name = resolveUriDisplayName(uri) ?: if (isVideo) "Video Clip" else "Audio Clip"
        scope.launch {
            val meta = if (isVideo) VideoAudioMixer.inspectVideo(appContext, uri).getOrNull() else null
            _dubbingState.update {
                it.copy(
                    sourceUri = uri,
                    sourceName = name,
                    isVideoSource = isVideo,
                    videoMeta = meta,
                    segments = emptyList(),
                    dubbedAudioFile = null,
                    dubbedAudioDurationMs = 0L,
                    isPreviewPlaying = false,
                    previewPositionMs = 0L,
                    errorMessage = null,
                )
            }
        }
    }

    fun extractAndTranslateDubSegments() {
        val st = _dubbingState.value
        val uri = st.sourceUri ?: return
        if (st.isPreparingTranscript) return
        scope.launch {
            _dubbingState.update { it.copy(isPreparingTranscript = true, errorMessage = null) }
            val res = repository.proStudio.extractAndTranslateForDubbing(
                sourceUri = uri,
                isVideo = st.isVideoSource,
                sourceLanguage = st.sourceLanguage,
                targetLanguage = st.targetLanguage,
            )
            res.fold(
                onSuccess = { (segs, model) ->
                    _dubbingState.update {
                        it.copy(
                            isPreparingTranscript = false,
                            segments = segs,
                            modelUsed = model,
                            dubbedAudioFile = null,
                        )
                    }
                    showSnackbar("Extracted & translated ${segs.size} dialogue lines")
                },
                onFailure = { err ->
                    _dubbingState.update {
                        it.copy(
                            isPreparingTranscript = false,
                            errorMessage = err.localizedMessage ?: "Failed to extract & translate dialogue.",
                        )
                    }
                },
            )
        }
    }

    fun updateDubSegmentText(segmentId: String, newTranslation: String) {
        _dubbingState.update { cur ->
            cur.copy(
                segments = cur.segments.map { seg ->
                    if (seg.id == segmentId) seg.copy(translatedText = newTranslation) else seg
                }
            )
        }
    }

    fun synthesizeDubTrack() {
        val st = _dubbingState.value
        if (st.isSynthesizingDub || st.segments.isEmpty()) return
        scope.launch {
            _dubbingState.update { it.copy(isSynthesizingDub = true, errorMessage = null) }
            val minDur = st.videoMeta?.durationMs ?: 0L
            val res = repository.proStudio.synthesizeDubbedAudioTrack(
                segments = st.segments,
                speakerOneVoice = st.speakerOneVoice,
                speakerTwoVoice = st.speakerTwoVoice,
                targetLanguage = st.targetLanguage,
                minTotalDurationMs = minDur,
                preferredModel = preferredModelProvider(),
            )
            res.fold(
                onSuccess = { (updatedSegs, dubFile, durMs) ->
                    _dubbingState.update {
                        it.copy(
                            isSynthesizingDub = false,
                            segments = updatedSegs,
                            dubbedAudioFile = dubFile,
                            dubbedAudioDurationMs = durMs,
                        )
                    }
                    if (!st.isVideoSource) {
                        audioPlayer.playFile(
                            trackId = "dub_audio_${dubFile.name}",
                            file = dubFile,
                            voiceName = "${st.targetLanguage.label} Dub",
                            subtitle = st.speakerOneVoice.nameEn,
                            speed = 1.0f,
                        )
                    }
                    showSnackbar("Dubbed track ready (${String.format(Locale.US, "%.1fs", durMs / 1000f)})")
                },
                onFailure = { err ->
                    _dubbingState.update {
                        it.copy(isSynthesizingDub = false, errorMessage = err.localizedMessage ?: "Dubbing synthesis failed.")
                    }
                },
            )
        }
    }

    fun downloadDubbedAudioOnly() {
        val st = _dubbingState.value
        val file = st.dubbedAudioFile ?: return
        requestExport(file, "Dubbed_${st.targetLanguage.label}")
    }

    fun exportDubbedMp4Video() {
        val st = _dubbingState.value
        val uri = st.sourceUri ?: return
        val meta = st.videoMeta ?: return
        val dubFile = st.dubbedAudioFile ?: return
        if (!st.isVideoSource || st.isExportingVideo) return

        dubExportJob?.cancel()
        dubExportJob = scope.launch {
            _dubbingState.update {
                it.copy(
                    isExportingVideo = true,
                    exportProgress = 0.02f,
                    exportStatusText = "Preparing dubbed MP4 export...",
                    errorMessage = null,
                )
            }
            val timeline = VideoTimelineState.initial(meta.durationMs)
            val aspect = when {
                meta.width > meta.height && meta.rotationDegrees % 180 == 0 -> VideoAspectRatio.YOUTUBE_16_9
                meta.width == meta.height -> VideoAspectRatio.SQUARE_1_1
                else -> VideoAspectRatio.REELS_9_16
            }
            val mixCfg = AudioMixConfig(
                originalVolume = st.originalVideoVolume,
                voiceVolume = 1.0f,
                originalMuted = st.originalVideoVolume <= 0.02f,
                voiceMuted = false,
            )
            val res = VideoExporter.exportEditedVideo(
                context = appContext,
                sourceVideoUri = uri,
                sourceMeta = meta,
                timeline = timeline,
                aspectRatio = aspect,
                colorAdjustment = ColorAdjustmentParams(),
                captions = emptyList(),
                captionStyle = com.example.video.CaptionStyleConfig(),
                audioMix = mixCfg,
                attachedVoiceFile = dubFile,
                onProgress = { prog, msg ->
                    _dubbingState.update { it.copy(exportProgress = prog, exportStatusText = msg) }
                },
            )
            res.fold(
                onSuccess = { (displayName, _) ->
                    _dubbingState.update {
                        it.copy(isExportingVideo = false, exportProgress = 1f, exportStatusText = "Saved Movies/VoxStudio/$displayName")
                    }
                    showSnackbar("Saved dubbed video to Movies/VoxStudio/$displayName")
                },
                onFailure = { err ->
                    _dubbingState.update {
                        it.copy(
                            isExportingVideo = false,
                            errorMessage = err.localizedMessage ?: "Dubbed video export failed.",
                        )
                    }
                },
            )
        }
    }

    // ==================== 5. LONG-FORM PROJECTS ====================

    fun updateLongFormTitle(title: String) = _longFormState.update { it.copy(projectTitle = title) }
    fun updateLongFormRawScript(script: String) = _longFormState.update { it.copy(rawScriptInput = script) }

    fun splitLongFormScript() {
        val st = _longFormState.value
        val blocks = LongFormParagraphSplitter.splitScriptIntoBlocks(
            rawScript = st.rawScriptInput,
            defaultVoice = VoiceCatalog.defaultVoice,
        )
        if (blocks.isEmpty()) {
            _longFormState.update { it.copy(errorMessage = "Paste a script with at least one paragraph.") }
            return
        }
        _longFormState.update {
            it.copy(
                paragraphs = blocks,
                mergedAudioFile = null,
                mergedDurationMs = 0L,
                errorMessage = null,
            )
        }
        autoSaveLongFormProject()
        showSnackbar("Split into ${blocks.size} paragraph blocks")
    }

    fun updateLongFormBlockText(blockId: String, newText: String) {
        _longFormState.update { cur ->
            cur.copy(
                paragraphs = cur.paragraphs.map { b ->
                    if (b.id == blockId) b.copy(text = newText, renderedWavPath = null, durationMs = 0L) else b
                },
                mergedAudioFile = null,
            )
        }
        autoSaveLongFormProject()
    }

    fun updateLongFormBlockEmotion(blockId: String, emotion: LongFormEmotionStyle) {
        _longFormState.update { cur ->
            cur.copy(
                paragraphs = cur.paragraphs.map { b ->
                    if (b.id == blockId) b.copy(emotionStyle = emotion, renderedWavPath = null, durationMs = 0L) else b
                },
                mergedAudioFile = null,
            )
        }
        autoSaveLongFormProject()
    }

    fun updateLongFormBlockPause(blockId: String, pauseSec: Float) {
        _longFormState.update { cur ->
            cur.copy(
                paragraphs = cur.paragraphs.map { b ->
                    if (b.id == blockId) b.copy(pauseAfterSec = pauseSec.coerceIn(0f, 3.5f)) else b
                },
                mergedAudioFile = null,
            )
        }
        autoSaveLongFormProject()
    }

    fun addEmptyLongFormBlock() {
        _longFormState.update { cur ->
            val v = VoiceCatalog.defaultVoice
            cur.copy(
                paragraphs = cur.paragraphs + LongFormParagraphBlock(
                    text = "",
                    voiceId = v.id,
                    voiceName = v.nameEn,
                ),
                mergedAudioFile = null,
            )
        }
        autoSaveLongFormProject()
    }

    fun deleteLongFormBlock(blockId: String) {
        _longFormState.update { cur ->
            cur.copy(
                paragraphs = cur.paragraphs.filterNot { it.id == blockId },
                mergedAudioFile = null,
            )
        }
        autoSaveLongFormProject()
    }

    fun generateSingleLongFormBlock(blockId: String) {
        val st = _longFormState.value
        val target = st.paragraphs.firstOrNull { it.id == blockId } ?: return
        if (target.isGenerating || target.text.isBlank()) return

        scope.launch {
            _longFormState.update { cur ->
                cur.copy(
                    paragraphs = cur.paragraphs.map { if (it.id == blockId) it.copy(isGenerating = true) else it },
                    errorMessage = null,
                )
            }
            val voice = resolveVoiceById(target.voiceId, designedVoices.value)
            val res = repository.proStudio.synthesizeParagraphBlock(target, voice, preferredModelProvider())
            res.fold(
                onSuccess = { (wavFile, durMs) ->
                    _longFormState.update { cur ->
                        cur.copy(
                            paragraphs = cur.paragraphs.map { b ->
                                if (b.id == blockId) {
                                    b.copy(isGenerating = false, renderedWavPath = wavFile.absolutePath, durationMs = durMs)
                                } else b
                            },
                            mergedAudioFile = null,
                        )
                    }
                    autoSaveLongFormProject()
                    audioPlayer.playFile(
                        trackId = "lf_block_$blockId",
                        file = wavFile,
                        voiceName = target.voiceName,
                        subtitle = target.emotionStyle.label,
                        speed = 1.0f,
                    )
                },
                onFailure = { err ->
                    _longFormState.update { cur ->
                        cur.copy(
                            paragraphs = cur.paragraphs.map { if (it.id == blockId) it.copy(isGenerating = false) else it },
                            errorMessage = err.localizedMessage ?: "Failed to generate paragraph audio.",
                        )
                    }
                },
            )
        }
    }

    fun playLongFormBlockFile(blockId: String, file: File, voiceName: String) {
        if (!file.exists()) {
            showSnackbar("Paragraph audio not found; generate this block first.")
            return
        }
        val trackId = "lf_block_$blockId"
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = file,
                voiceName = voiceName,
                subtitle = "Long-Form Block",
                speed = 1.0f,
            )
        }
    }

    fun mergeAndDownloadLongFormProject() {
        val st = _longFormState.value
        if (st.isRenderingAll || st.paragraphs.isEmpty()) return
        scope.launch {
            _longFormState.update {
                it.copy(isRenderingAll = true, renderProgressText = "Preparing missing paragraphs...", errorMessage = null)
            }
            val currentBlocks = st.paragraphs.toMutableList()
            for (i in currentBlocks.indices) {
                val b = currentBlocks[i]
                val existingFile = b.renderedWavPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 44L }
                if (existingFile == null && b.text.isNotBlank()) {
                    _longFormState.update {
                        it.copy(renderProgressText = "Generating block ${i + 1} of ${currentBlocks.size}...")
                    }
                    val voice = resolveVoiceById(b.voiceId, designedVoices.value)
                    val res = repository.proStudio.synthesizeParagraphBlock(b, voice, preferredModelProvider())
                    if (res.isFailure) {
                        val err = res.exceptionOrNull()
                        _longFormState.update {
                            it.copy(
                                isRenderingAll = false,
                                renderProgressText = "",
                                errorMessage = err?.localizedMessage ?: "Failed on block ${i + 1}.",
                            )
                        }
                        return@launch
                    }
                    val (wav, dur) = res.getOrThrow()
                    currentBlocks[i] = b.copy(renderedWavPath = wav.absolutePath, durationMs = dur)
                    _longFormState.update { it.copy(paragraphs = currentBlocks.toList()) }
                }
            }

            _longFormState.update { it.copy(renderProgressText = "Merging blocks & pauses...") }
            val mergeRes = repository.proStudio.mergeLongFormParagraphWavs(currentBlocks)
            mergeRes.fold(
                onSuccess = { (mergedFile, totalDurMs) ->
                    _longFormState.update {
                        it.copy(
                            isRenderingAll = false,
                            renderProgressText = "",
                            paragraphs = currentBlocks,
                            mergedAudioFile = mergedFile,
                            mergedDurationMs = totalDurMs,
                        )
                    }
                    autoSaveLongFormProject()
                    requestExport(mergedFile, st.projectTitle.ifBlank { "LongForm_Project" })
                },
                onFailure = { err ->
                    _longFormState.update {
                        it.copy(
                            isRenderingAll = false,
                            renderProgressText = "",
                            errorMessage = err.localizedMessage ?: "Merge failed.",
                        )
                    }
                },
            )
        }
    }

    fun loadSavedLongFormProject(entity: LongFormProjectEntity) {
        val blocks = runCatching { LongFormParagraphSplitter.fromJson(entity.paragraphsJson) }.getOrDefault(emptyList())
        val merged = entity.mergedAudioPath?.let { File(it) }?.takeIf { it.exists() }
        _longFormState.update {
            it.copy(
                activeProjectId = entity.id,
                projectTitle = entity.title,
                rawScriptInput = entity.rawScript,
                paragraphs = blocks,
                mergedAudioFile = merged,
                mergedDurationMs = entity.mergedDurationMs,
                errorMessage = null,
            )
        }
        showSnackbar("Loaded '${entity.title}'")
    }

    fun createNewLongFormProject() {
        _longFormState.value = LongFormUiState()
    }

    fun deleteSavedLongFormProject(entity: LongFormProjectEntity) {
        scope.launch {
            repository.deleteLongFormProject(currentUserId, entity.id)
            if (_longFormState.value.activeProjectId == entity.id) {
                _longFormState.value = LongFormUiState()
            }
            showSnackbar("Deleted project '${entity.title}'")
        }
    }

    private fun autoSaveLongFormProject() {
        val st = _longFormState.value
        scope.launch {
            repository.upsertLongFormProject(
                sessionUid = currentUserId,
                projectId = st.activeProjectId,
                title = st.projectTitle,
                rawScript = st.rawScriptInput,
                paragraphs = st.paragraphs,
                mergedFile = st.mergedAudioFile,
                mergedDurationMs = st.mergedDurationMs,
            ).onSuccess { saved ->
                _longFormState.update { cur ->
                    if (cur.activeProjectId == null) cur.copy(activeProjectId = saved.id) else cur
                }
            }
        }
    }

    // ==================== 6. LIVE AI VOICE AGENT ====================

    fun selectAgentRole(role: AgentRolePreset) {
        val recommendedVoice = VoiceCatalog.findById(role.defaultVoiceId) ?: _agentState.value.agentVoice
        _agentState.update {
            it.copy(
                selectedRole = role,
                agentVoice = recommendedVoice,
                errorMessage = null,
            )
        }
    }

    fun updateAgentCustomRolePrompt(prompt: String) {
        _agentState.update { it.copy(customRolePrompt = prompt) }
    }

    fun updateAgentTypedInput(text: String) {
        _agentState.update { it.copy(typedInput = text) }
    }

    fun startAgentVoiceCapture() {
        if (recorder.state.value.isRecording || _agentState.value.isProcessingTurn) return
        audioPlayer.stopAndClear()
        activeRecorderTarget = "agent"
        val dest = repository.createDraftRecordingFile()
        recorder.startRecording(dest) { res ->
            activeRecorderTarget = null
            res.fold(
                onSuccess = { wav ->
                    sendAgentTurn(userAudioFile = wav, typedText = null)
                },
                onFailure = { err ->
                    _agentState.update {
                        it.copy(
                            orbPhase = AgentOrbPhase.IDLE,
                            errorMessage = err.localizedMessage ?: "Voice capture failed.",
                        )
                    }
                },
            )
        }
    }

    fun sendAgentTypedMessage() {
        val txt = _agentState.value.typedInput.trim()
        if (txt.isEmpty() || _agentState.value.isProcessingTurn) return
        _agentState.update { it.copy(typedInput = "") }
        sendAgentTurn(userAudioFile = null, typedText = txt)
    }

    fun playAgentHistoryReply(message: AgentChatMessage) {
        val path = message.audioFilePath ?: return
        val file = File(path)
        if (!file.exists()) return
        val trackId = "agent_reply_${message.id}"
        if (audioPlayer.state.value.activeTrackId == trackId) {
            audioPlayer.togglePlayPause()
        } else {
            audioPlayer.playFile(
                trackId = trackId,
                file = file,
                voiceName = _agentState.value.agentVoice.nameEn,
                subtitle = _agentState.value.selectedRole.label,
                speed = 1.0f,
            )
        }
    }

    fun clearAgentConversation() {
        audioPlayer.stopAndClear()
        _agentState.update { it.copy(messages = emptyList(), orbPhase = AgentOrbPhase.IDLE, errorMessage = null) }
    }

    private fun sendAgentTurn(userAudioFile: File?, typedText: String?) {
        val st = _agentState.value
        scope.launch {
            _agentState.update {
                it.copy(
                    isProcessingTurn = true,
                    orbPhase = AgentOrbPhase.THINKING,
                    errorMessage = null,
                )
            }
            val res = repository.proStudio.processAgentTurn(
                userAudioFile = userAudioFile,
                typedText = typedText,
                role = st.selectedRole,
                customPersonaPrompt = st.customRolePrompt,
                agentVoice = st.agentVoice,
                history = st.messages,
                preferredModel = preferredModelProvider(),
            )
            res.fold(
                onSuccess = { turn ->
                    val userMsg = AgentChatMessage(isUser = true, text = turn.userTranscript)
                    val aiMsg = AgentChatMessage(
                        isUser = false,
                        text = turn.replyText,
                        audioFilePath = turn.replyAudioFile.absolutePath,
                        modelUsed = turn.modelUsed,
                    )
                    _agentState.update { cur ->
                        cur.copy(
                            isProcessingTurn = false,
                            orbPhase = AgentOrbPhase.SPEAKING,
                            messages = cur.messages + userMsg + aiMsg,
                        )
                    }
                    audioPlayer.playFile(
                        trackId = "agent_reply_${aiMsg.id}",
                        file = turn.replyAudioFile,
                        voiceName = st.agentVoice.nameEn,
                        subtitle = st.selectedRole.label,
                        speed = 1.0f,
                    )
                },
                onFailure = { err ->
                    _agentState.update {
                        it.copy(
                            isProcessingTurn = false,
                            orbPhase = AgentOrbPhase.IDLE,
                            errorMessage = err.localizedMessage ?: "Agent could not reply right now.",
                        )
                    }
                },
            )
        }
    }

    // ==================== CLEANUP & HELPERS ====================

    private fun resolveUriDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    fun release() {
        dubExportJob?.cancel()
        recorder.release()
    }
}
