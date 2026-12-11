package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class VoiceSampleDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val voiceId: String = "",
    val voiceName: String = "",
    val modelUsed: String = "",
    val sampleText: String = "",
    val mimeType: String = "audio/wav",
    val audioBase64: String = "",
    val durationMs: Long = 0L,
    val locked: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class SpeechHistoryDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val voiceId: String = "",
    val voiceName: String = "",
    val languageLabel: String = "",
    val styleLabel: String = "",
    val scriptText: String = "",
    val dialogueMode: Boolean = false,
    val speakerTwoId: String? = null,
    val speakerTwoName: String? = null,
    val modelUsed: String = "",
    val speed: Double = 1.0,
    val masteringPreset: String = "STUDIO_WARMTH",
    val durationMs: Long = 0L,
    val mimeType: String? = null,
    val audioBase64: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class VoicePreferencesDoc(
    @DocumentId val id: String = "",
    val userId: String = "",
    val voiceId: String = VoiceCatalog.defaultVoice.id,
    val voiceModel: String = TtsModels.FLASH_LITE,
    val speakingSpeed: Double = 1.0,
    val masteringPreset: String = MasteringPreset.STUDIO_WARMTH.name,
    val bassGainDb: Double = 3.5,
    val clarityGainDb: Double = 2.5,
    val normalizeVolume: Boolean = true,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

object TtsModels {
    const val FLASH_LITE = "gemini-3.8-flash-lite-tts"
    const val FLASH_HD = "gemini-3.8-flash-tts"

    fun displayName(modelId: String): String = when (modelId) {
        FLASH_LITE -> "Gemini 3.8 Flash-Lite TTS (High Quota)"
        FLASH_HD -> "Gemini 3.8 Flash TTS (Studio Dialect)"
        else -> modelId
    }
}

enum class MasteringPreset(
    val labelEn: String,
    val labelHi: String,
    val bassGainDb: Float,
    val clarityGainDb: Float,
    val normalizeVolume: Boolean,
) {
    STUDIO_WARMTH("Studio Warmth", "स्टूडियो वार्म्थ", 3.5f, 2.5f, true),
    DEEP_BASS("Deep Bass", "डीप बेस", 5.5f, 1.5f, true),
    CRISP_VOCAL("Crisp Vocal", "क्रिस्प वोकल", 1.5f, 4.5f, true),
    RAW("Natural Raw", "नैचुरल रॉ", 0f, 0f, false);

    companion object {
        fun fromNameOrDefault(raw: String?): MasteringPreset =
            entries.firstOrNull { it.name == raw } ?: STUDIO_WARMTH
    }
}

data class DialogueTurn(
    val id: String,
    val speakerIndex: Int, // 1 or 2
    val text: String,
)
