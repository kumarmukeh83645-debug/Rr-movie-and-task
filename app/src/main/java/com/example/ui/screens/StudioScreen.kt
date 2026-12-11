package com.example.ui.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SpatialAudioOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.LiveRecordingState
import com.example.audio.PlayerState
import com.example.data.local.ClonedVoiceEntity
import com.example.data.local.DesignedVoiceEntity
import com.example.data.local.GeneratedSfxEntity
import com.example.data.local.LongFormProjectEntity
import com.example.data.model.SfxType
import com.example.data.model.SpeechHistoryDoc
import com.example.data.remote.AiSfxSpacePreset
import com.example.studio.ConversationalAgentUiState
import com.example.studio.DubbingUiState
import com.example.studio.LongFormUiState
import com.example.studio.ProStudioController
import com.example.studio.ScribeUiState
import com.example.studio.StudioVoicePickerTarget
import com.example.studio.VoiceChangerUiState
import com.example.studio.VoiceDesignerUiState
import com.example.ui.StudioAudioToolsUiState
import com.example.ui.StudioSubTab
import com.example.ui.strings.UiStrings
import java.io.File
import kotlin.math.roundToInt

@Composable
fun StudioScreen(
    strings: UiStrings,
    studioState: StudioAudioToolsUiState,
    proStudio: ProStudioController,
    proRecordingState: LiveRecordingState,
    voiceChangerState: VoiceChangerUiState,
    voiceDesignerState: VoiceDesignerUiState,
    scribeState: ScribeUiState,
    dubbingState: DubbingUiState,
    longFormState: LongFormUiState,
    agentState: ConversationalAgentUiState,
    designedVoices: List<DesignedVoiceEntity>,
    savedLongFormProjects: List<LongFormProjectEntity>,
    generatedSfxHistory: List<GeneratedSfxEntity>,
    historyItems: List<SpeechHistoryDoc>,
    clonedVoices: List<ClonedVoiceEntity>,
    savedSamplesCount: Int,
    playerState: PlayerState,
    hfConfigured: Boolean,
    onSelectSubTab: (StudioSubTab) -> Unit,
    // AI SFX & Instant SFX
    onAiSfxPromptChange: (String) -> Unit,
    onAiSfxDurationChange: (Float) -> Unit,
    onSelectAiSfxPreset: (AiSfxSpacePreset) -> Unit,
    onCustomAiSfxSpaceUrlChange: (String) -> Unit,
    onGenerateAiSfxVariations: () -> Unit,
    onPlayGeneratedSfx: (GeneratedSfxEntity) -> Unit,
    onDownloadFile: (File, String) -> Unit,
    onDeleteGeneratedSfx: (GeneratedSfxEntity) -> Unit,
    onPlayInstantSfx: (SfxType) -> Unit,
    onExportInstantSfx: (SfxType) -> Unit,
    // Audio Cleaner
    onImportCleanerUri: (Uri) -> Unit,
    onSelectHistoryForCleaner: (SpeechHistoryDoc) -> Unit,
    onSelectClonedForCleaner: (ClonedVoiceEntity) -> Unit,
    onUpdateCleanerNoiseReduction: (Float) -> Unit,
    onUpdateCleanerBassDb: (Float) -> Unit,
    onUpdateCleanerClarityDb: (Float) -> Unit,
    onUpdateCleanerCompressor: (Float) -> Unit,
    onRunCleaner: () -> Unit,
    onPlayCleanerCompare: (Boolean) -> Unit,
    onSendCleanedToMixer: () -> Unit,
    // Music Mixer
    onImportMixerVoiceUri: (Uri) -> Unit,
    onImportMixerMusicUri: (Uri) -> Unit,
    onSelectHistoryForMixerVoice: (SpeechHistoryDoc) -> Unit,
    onSelectClonedForMixerVoice: (ClonedVoiceEntity) -> Unit,
    onUpdateMixerMusicVolume: (Float) -> Unit,
    onToggleMixerAutoDucking: (Boolean) -> Unit,
    onUpdateMixerDuckDepth: (Float) -> Unit,
    onRunMixer: () -> Unit,
    onPlayMixedOutput: (File) -> Unit,
    // Dialogue mode shortcut
    onOpenDialogue: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Sub-Tab Switcher
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StudioSubTab.entries.forEach { tab ->
                FilterChip(
                    selected = studioState.activeSubTab == tab,
                    onClick = { onSelectSubTab(tab) },
                    label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.testTag("studio_subtab_${tab.name.lowercase()}"),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (studioState.activeSubTab) {
                StudioSubTab.VOICE_CHANGER -> {
                    StudioVoiceChangerSection(
                        state = voiceChangerState,
                        recordingState = proRecordingState,
                        playerState = playerState,
                        onStartRecording = proStudio::startVoiceChangerRecording,
                        onStopRecording = proStudio::stopActiveRecording,
                        onImportAudioUri = proStudio::importVoiceChangerAudio,
                        onOpenTargetVoicePicker = { proStudio.openStudioVoicePicker(StudioVoicePickerTarget.VoiceChangerTarget) },
                        onConvertVoice = proStudio::convertVoiceSpeechToSpeech,
                        onPlayCompare = proStudio::playVoiceChangerCompare,
                        onDownloadConverted = proStudio::downloadVoiceChangerOutput,
                    )
                }

                StudioSubTab.VOICE_DESIGNER -> {
                    StudioVoiceDesignerSection(
                        state = voiceDesignerState,
                        savedDesignedVoices = designedVoices,
                        playerState = playerState,
                        onUpdateAge = proStudio::updateDesignerAge,
                        onUpdateGender = proStudio::updateDesignerGender,
                        onUpdateAccent = proStudio::updateDesignerAccent,
                        onUpdateStyle = proStudio::updateDesignerStyle,
                        onUpdatePrompt = proStudio::updateDesignerPrompt,
                        onGenerateSamples = proStudio::generateVoiceDesignerSamples,
                        onSelectCandidate = proStudio::selectDesignerCandidate,
                        onPlayCandidate = proStudio::playDesignerCandidate,
                        onUpdateSaveName = proStudio::updateDesignerSaveName,
                        onSaveSelected = proStudio::saveSelectedDesignedVoice,
                        onPlaySavedDesignedVoice = proStudio::playSavedDesignedVoice,
                        onDeleteDesignedVoice = proStudio::deleteDesignedVoice,
                    )
                }

                StudioSubTab.SCRIBE_STT -> {
                    StudioScribeSection(
                        state = scribeState,
                        onSelectLanguage = proStudio::setScribeLanguage,
                        onTranscribeUri = proStudio::transcribeForScribe,
                        onCopyTranscript = proStudio::copyScribeTranscript,
                        onDownloadTxt = proStudio::downloadScribeAsTxt,
                        onDownloadSrt = proStudio::downloadScribeAsSrt,
                    )
                }

                StudioSubTab.AUTO_DUBBING -> {
                    StudioAutoDubbingSection(
                        state = dubbingState,
                        onLoadMedia = proStudio::loadMediaForDubbing,
                        onSelectSourceLanguage = proStudio::setDubSourceLanguage,
                        onSelectTargetLanguage = proStudio::setDubTargetLanguage,
                        onExtractAndTranslate = proStudio::extractAndTranslateDubSegments,
                        onUpdateSegmentTranslation = proStudio::updateDubSegmentText,
                        onOpenSpeakerOnePicker = { proStudio.openStudioVoicePicker(StudioVoicePickerTarget.DubSpeakerOne) },
                        onOpenSpeakerTwoPicker = { proStudio.openStudioVoicePicker(StudioVoicePickerTarget.DubSpeakerTwo) },
                        onGenerateDub = proStudio::synthesizeDubTrack,
                        onUpdateOriginalVolume = proStudio::setDubOriginalVolume,
                        onTogglePreviewPlaying = proStudio::setDubPreviewPlaying,
                        onDownloadDubAudio = proStudio::downloadDubbedAudioOnly,
                        onExportDubVideo = proStudio::exportDubbedMp4Video,
                    )
                }

                StudioSubTab.LONG_FORM -> {
                    StudioLongFormSection(
                        state = longFormState,
                        savedProjects = savedLongFormProjects,
                        playerState = playerState,
                        onTitleChange = proStudio::updateLongFormTitle,
                        onRawScriptChange = proStudio::updateLongFormRawScript,
                        onSplitScript = proStudio::splitLongFormScript,
                        onNewProject = proStudio::createNewLongFormProject,
                        onUpdateBlockText = proStudio::updateLongFormBlockText,
                        onOpenBlockVoicePicker = { blockId ->
                            proStudio.openStudioVoicePicker(StudioVoicePickerTarget.LongFormBlock(blockId))
                        },
                        onUpdateBlockEmotion = proStudio::updateLongFormBlockEmotion,
                        onUpdateBlockPause = proStudio::updateLongFormBlockPause,
                        onGenerateBlock = proStudio::generateSingleLongFormBlock,
                        onPlayExistingBlock = proStudio::playLongFormBlockFile,
                        onDeleteBlock = proStudio::deleteLongFormBlock,
                        onAddBlock = proStudio::addEmptyLongFormBlock,
                        onMergeAndDownload = proStudio::mergeAndDownloadLongFormProject,
                        onLoadProject = proStudio::loadSavedLongFormProject,
                        onDeleteProject = proStudio::deleteSavedLongFormProject,
                    )
                }

                StudioSubTab.LIVE_AGENT -> {
                    StudioConversationalAgentSection(
                        state = agentState,
                        recordingState = proRecordingState,
                        playerState = playerState,
                        savedSamplesCount = savedSamplesCount,
                        historyCount = historyItems.size,
                        onSelectRole = proStudio::selectAgentRole,
                        onCustomRolePromptChange = proStudio::updateAgentCustomRolePrompt,
                        onOpenAgentVoicePicker = { proStudio.openStudioVoicePicker(StudioVoicePickerTarget.LiveAgentVoice) },
                        onStartVoiceCapture = proStudio::startAgentVoiceCapture,
                        onStopVoiceCapture = proStudio::stopActiveRecording,
                        onTypedInputChange = proStudio::updateAgentTypedInput,
                        onSendTypedMessage = proStudio::sendAgentTypedMessage,
                        onPlayAgentReply = proStudio::playAgentHistoryReply,
                        onClearCall = proStudio::clearAgentConversation,
                        onOpenDialogue = onOpenDialogue,
                    )
                }

                StudioSubTab.SFX_STUDIO -> {
                    SfxStudioSection(
                        strings = strings,
                        studioState = studioState,
                        generatedSfxHistory = generatedSfxHistory,
                        playerState = playerState,
                        hfConfigured = hfConfigured,
                        onAiSfxPromptChange = onAiSfxPromptChange,
                        onAiSfxDurationChange = onAiSfxDurationChange,
                        onSelectAiSfxPreset = onSelectAiSfxPreset,
                        onCustomAiSfxSpaceUrlChange = onCustomAiSfxSpaceUrlChange,
                        onGenerateAiSfxVariations = onGenerateAiSfxVariations,
                        onPlayGeneratedSfx = onPlayGeneratedSfx,
                        onDownloadFile = onDownloadFile,
                        onDeleteGeneratedSfx = onDeleteGeneratedSfx,
                        onPlayInstantSfx = onPlayInstantSfx,
                        onExportInstantSfx = onExportInstantSfx,
                    )
                }

                StudioSubTab.AUDIO_CLEANER -> {
                    StudioAudioCleanerSection(
                        strings = strings,
                        studioState = studioState,
                        historyItems = historyItems,
                        clonedVoices = clonedVoices,
                        playerState = playerState,
                        onImportCleanerUri = onImportCleanerUri,
                        onSelectHistoryForCleaner = onSelectHistoryForCleaner,
                        onSelectClonedForCleaner = onSelectClonedForCleaner,
                        onUpdateNoiseReduction = onUpdateCleanerNoiseReduction,
                        onUpdateBassDb = onUpdateCleanerBassDb,
                        onUpdateClarityDb = onUpdateCleanerClarityDb,
                        onUpdateCompressor = onUpdateCleanerCompressor,
                        onRunCleaner = onRunCleaner,
                        onPlayCompare = onPlayCleanerCompare,
                        onDownloadFile = onDownloadFile,
                        onSendCleanedToMixer = onSendCleanedToMixer,
                    )
                }

                StudioSubTab.MUSIC_MIXER -> {
                    StudioMusicMixerSection(
                        strings = strings,
                        studioState = studioState,
                        historyItems = historyItems,
                        clonedVoices = clonedVoices,
                        playerState = playerState,
                        onImportVoiceUri = onImportMixerVoiceUri,
                        onImportMusicUri = onImportMixerMusicUri,
                        onSelectHistoryVoice = onSelectHistoryForMixerVoice,
                        onSelectClonedVoice = onSelectClonedForMixerVoice,
                        onUpdateMusicVolume = onUpdateMixerMusicVolume,
                        onToggleAutoDucking = onToggleMixerAutoDucking,
                        onUpdateDuckDepth = onUpdateMixerDuckDepth,
                        onRunMix = onRunMixer,
                        onPlayMixedOutput = onPlayMixedOutput,
                        onDownloadFile = onDownloadFile,
                    )
                }
            }
        }
    }
}

@Composable
private fun SfxStudioSection(
    strings: UiStrings,
    studioState: StudioAudioToolsUiState,
    generatedSfxHistory: List<GeneratedSfxEntity>,
    playerState: PlayerState,
    hfConfigured: Boolean,
    onAiSfxPromptChange: (String) -> Unit,
    onAiSfxDurationChange: (Float) -> Unit,
    onSelectAiSfxPreset: (AiSfxSpacePreset) -> Unit,
    onCustomAiSfxSpaceUrlChange: (String) -> Unit,
    onGenerateAiSfxVariations: () -> Unit,
    onPlayGeneratedSfx: (GeneratedSfxEntity) -> Unit,
    onDownloadFile: (File, String) -> Unit,
    onDeleteGeneratedSfx: (GeneratedSfxEntity) -> Unit,
    onPlayInstantSfx: (SfxType) -> Unit,
    onExportInstantSfx: (SfxType) -> Unit,
) {
    // 1. AI Sound Effects Generator (Hugging Face Gradio Space -> 2 Variations)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.SpatialAudioOff, contentDescription = null, modifier = Modifier.size(22.dp))
                Text(strings.aiSfxTitle, style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = strings.aiSfxSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (hfConfigured) {
                        "HF_TOKEN Connected • Text-to-Audio Space Ready"
                    } else {
                        "HF_TOKEN Not Set • Add HF_TOKEN in AI Studio Secrets for AI Sound Effects."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AiSfxSpacePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = studioState.selectedAiSfxPreset == preset,
                        onClick = { onSelectAiSfxPreset(preset) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("sfx_preset_${preset.id}"),
                    )
                }
            }

            if (studioState.selectedAiSfxPreset == AiSfxSpacePreset.CUSTOM) {
                OutlinedTextField(
                    value = studioState.customAiSfxSpaceUrl,
                    onValueChange = onCustomAiSfxSpaceUrlChange,
                    label = { Text("Custom SFX Space URL") },
                    placeholder = { Text(strings.customSpaceUrlHint) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedTextField(
                value = studioState.aiSfxPrompt,
                onValueChange = { if (it.length <= 400) onAiSfxPromptChange(it) },
                label = { Text("Sound Effect Description") },
                placeholder = { Text(strings.aiSfxPromptHint) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_sfx_prompt_input"),
            )

            Column {
                Text(
                    text = "${strings.aiSfxDurationLabel}: ${studioState.aiSfxDurationSec.roundToInt()}s",
                    style = MaterialTheme.typography.labelMedium,
                )
                Slider(
                    value = studioState.aiSfxDurationSec,
                    onValueChange = onAiSfxDurationChange,
                    valueRange = 2f..10f,
                    steps = 7,
                )
            }

            Button(
                onClick = onGenerateAiSfxVariations,
                enabled = studioState.aiSfxPrompt.isNotBlank() && !studioState.isGeneratingAiSfx,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("ai_sfx_generate_button"),
            ) {
                if (studioState.isGeneratingAiSfx) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.generatingSfxVariations, style = MaterialTheme.typography.labelLarge)
                } else {
                    Text(strings.generateSfxVariations, style = MaterialTheme.typography.labelLarge)
                }
            }

            if (!studioState.aiSfxError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = studioState.aiSfxError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            if (generatedSfxHistory.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Text(
                    text = "Generated & Cached AI Sound Effects (${generatedSfxHistory.size})",
                    style = MaterialTheme.typography.titleSmall,
                )
                generatedSfxHistory.take(10).forEach { sfx ->
                    val file = File(sfx.localFilePath)
                    val isPlaying = playerState.activeTrackId == "ai_sfx_${sfx.id}" && playerState.isPlaying
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            IconButton(
                                onClick = { onPlayGeneratedSfx(sfx) },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                    contentDescription = "Play AI SFX",
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${sfx.prompt} (Var #${sfx.variationIndex})",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${sfx.spaceLabel} • ${sfx.durationSec.roundToInt()}s • Seed ${sfx.seed}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onDownloadFile(file, "AI_SFX_v${sfx.variationIndex}") },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = "Download AI SFX")
                            }
                            IconButton(
                                onClick = { onDeleteGeneratedSfx(sfx) },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete AI SFX",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 2. Instant Studio Sound Tools (Zero-API local synthesizer)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.GraphicEq, contentDescription = null, modifier = Modifier.size(22.dp))
                Text(strings.instantStudioSfxTitle, style = MaterialTheme.typography.titleMedium)
            }
            Text(
                text = strings.instantStudioSfxSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SfxType.entries.forEach { sfxType ->
                val isPlaying = playerState.activeTrackId == "instant_sfx_${sfxType.key}" && playerState.isPlaying
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = sfxType.displayName,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = if (sfxType.isNaturalEngine) "Natural Acoustic Engine • 0 API" else "Studio Reel SFX • 0 API",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { onPlayInstantSfx(sfxType) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .height(36.dp)
                                    .testTag("instant_sfx_play_${sfxType.key}"),
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (isPlaying) "Pause" else "Play", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = { onExportInstantSfx(sfxType) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .height(36.dp)
                                    .testTag("instant_sfx_download_${sfxType.key}"),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}


