package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "saved_voice_samples")
data class SavedSampleEntity(
    @PrimaryKey val voiceId: String,
    val userId: String,
    val voiceName: String,
    val modelUsed: String,
    val sampleText: String,
    val localFilePath: String,
    val mimeType: String,
    val durationMs: Long,
    val locked: Boolean,
    val createdAtMs: Long,
)

@Entity(tableName = "speech_history")
data class SpeechHistoryEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val voiceId: String,
    val voiceName: String,
    val languageLabel: String,
    val styleLabel: String,
    val scriptText: String,
    val dialogueMode: Boolean,
    val speakerTwoId: String?,
    val speakerTwoName: String?,
    val modelUsed: String,
    val speed: Double,
    val masteringPreset: String,
    val localFilePath: String,
    val durationMs: Long,
    val createdAtMs: Long,
)

@Entity(tableName = "cloned_voices")
data class ClonedVoiceEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val spacePresetId: String,
    val customSpaceUrl: String,
    val languageCode: String,
    val sampleFilePath: String,
    val sampleDurationSec: Float,
    val sampleRmsDb: Float,
    val sampleQualityStatus: String,
    val lastOutputFilePath: String?,
    val lastSynthesizedText: String,
    val createdAtMs: Long,
)

@Entity(tableName = "generated_sfx")
data class GeneratedSfxEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val prompt: String,
    val durationSec: Float,
    val spaceLabel: String,
    val variationIndex: Int,
    val seed: Int,
    val localFilePath: String,
    val createdAtMs: Long,
)

@Entity(tableName = "designed_voices")
data class DesignedVoiceEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val name: String,
    val ageGroup: String,
    val genderLabel: String,
    val accentTag: String,
    val styleTag: String,
    val promptDescription: String,
    val prebuiltVoiceName: String,
    val languageCode: String?,
    val styleInstruction: String,
    val sampleText: String,
    val bassGainDb: Float,
    val clarityGainDb: Float,
    val sampleWavPath: String,
    val createdAtMs: Long,
)

@Entity(tableName = "long_form_projects")
data class LongFormProjectEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val title: String,
    val rawScript: String,
    val paragraphsJson: String,
    val mergedAudioPath: String?,
    val mergedDurationMs: Long,
    val updatedAtMs: Long,
)
