package com.example.ui

import com.example.audio.VoiceSampleQualityReport
import com.example.data.local.GeneratedSfxEntity
import com.example.data.remote.AiSfxSpacePreset
import com.example.data.remote.CloneLanguageOption
import com.example.data.remote.VoiceCloneSpacePreset
import java.io.File

enum class StudioSubTab(val label: String) {
    VOICE_CHANGER("Voice Changer"),
    VOICE_DESIGNER("Voice Designer"),
    SCRIBE_STT("Speech-to-Text"),
    AUTO_DUBBING("Auto Dubbing"),
    LONG_FORM("Long-Form"),
    LIVE_AGENT("AI Agent"),
    SFX_STUDIO("SFX Studio"),
    AUDIO_CLEANER("Audio Cleaner"),
    MUSIC_MIXER("Music Mixer"),
}

data class CloneTabUiState(
    val draftSampleFile: File? = null,
    val draftSampleName: String = "",
    val draftQualityReport: VoiceSampleQualityReport? = null,
    val isImportingSample: Boolean = false,
    val selectedSpacePreset: VoiceCloneSpacePreset = VoiceCloneSpacePreset.CHATTERBOX_MULTILINGUAL,
    val customSpaceUrl: String = "",
    val selectedLanguage: CloneLanguageOption = CloneLanguageOption.HINDI,
    val referenceTranscript: String = "",
    val targetText: String = "",
    val customVoiceName: String = "",
    val selectedSavedVoiceId: String? = null,
    val isCloning: Boolean = false,
    val cloneErrorMessage: String? = null,
    val latestClonedOutputFile: File? = null,
    val isSavingProfile: Boolean = false,
)

data class StudioAudioToolsUiState(
    val activeSubTab: StudioSubTab = StudioSubTab.VOICE_CHANGER,
    // AI SFX Generator
    val aiSfxPrompt: String = "",
    val aiSfxDurationSec: Float = 5f,
    val selectedAiSfxPreset: AiSfxSpacePreset = AiSfxSpacePreset.AUDIOLDM2,
    val customAiSfxSpaceUrl: String = "",
    val isGeneratingAiSfx: Boolean = false,
    val aiSfxError: String? = null,
    val latestSfxVariations: List<GeneratedSfxEntity> = emptyList(),
    // Zero-API Audio Cleaner
    val cleanerSourceLabel: String = "",
    val cleanerSourceFile: File? = null,
    val cleanerCleanedFile: File? = null,
    val cleanerDurationMs: Long = 0L,
    val cleanerNoiseReduction: Float = 0.65f,
    val cleanerBassDb: Float = 2.0f,
    val cleanerClarityDb: Float = 3.0f,
    val cleanerCompressor: Float = 0.55f,
    val isCleaningAudio: Boolean = false,
    val cleanerPlayingAfter: Boolean = true,
    // Auto-Ducking Background Music Mixer
    val mixerVoiceLabel: String = "",
    val mixerVoiceFile: File? = null,
    val mixerMusicLabel: String = "",
    val mixerMusicFile: File? = null,
    val mixerMusicVolume: Float = 0.38f,
    val mixerAutoDucking: Boolean = true,
    val mixerDuckDepth: Float = 0.72f,
    val isMixingAudio: Boolean = false,
    val mixerOutputFile: File? = null,
    val mixerOutputDurationMs: Long = 0L,
)
