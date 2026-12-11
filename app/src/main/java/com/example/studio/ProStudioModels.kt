package com.example.studio

import com.example.audio.StudioAudioProcessor
import com.example.data.local.ClonedVoiceEntity
import com.example.data.local.DesignedVoiceEntity
import com.example.data.model.VoiceCatalog
import com.example.data.model.VoiceCategory
import com.example.data.model.VoiceGender
import com.example.data.model.VoiceProfile
import com.example.video.VideoSourceMetadata
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.tanh

// ==================== SHARED DESIGNED VOICE MAPPER ====================

fun DesignedVoiceEntity.toVoiceProfile(): VoiceProfile {
    val mappedGender = if (genderLabel.equals("Female", ignoreCase = true)) {
        VoiceGender.FEMALE
    } else {
        VoiceGender.MALE
    }
    val mappedCategory = when {
        accentTag.contains("Haryanvi", ignoreCase = true) -> VoiceCategory.HARYANVI
        accentTag.contains("Hindi", ignoreCase = true) -> VoiceCategory.HINDI
        accentTag.contains("Punjabi", ignoreCase = true) -> VoiceCategory.PUNJABI_HINGLISH
        accentTag.contains("English", ignoreCase = true) -> VoiceCategory.ENGLISH
        else -> VoiceCategory.GLOBAL
    }
    return VoiceProfile(
        id = id,
        nameEn = name,
        nameHi = name,
        category = mappedCategory,
        languageTag = accentTag,
        styleTagEn = "$ageGroup • $styleTag",
        styleTagHi = "$ageGroup • $styleTag",
        gender = mappedGender,
        prebuiltVoiceName = prebuiltVoiceName,
        languageCode = languageCode,
        styleInstruction = styleInstruction,
        sampleText = sampleText,
        isPunjabiSubgroup = accentTag.contains("Punjabi", ignoreCase = true),
    )
}

fun ClonedVoiceEntity.toVoiceProfile(): VoiceProfile {
    val langOption = com.example.data.remote.CloneLanguageOption.entries
        .firstOrNull { it.code.equals(languageCode, ignoreCase = true) }
    val mappedCategory = when (languageCode.lowercase(Locale.US)) {
        "hi" -> VoiceCategory.HINDI
        "en" -> VoiceCategory.ENGLISH
        else -> VoiceCategory.GLOBAL
    }
    val durText = String.format(Locale.US, "%.1fs sample", sampleDurationSec)
    return VoiceProfile(
        id = id,
        nameEn = name,
        nameHi = name,
        category = mappedCategory,
        languageTag = langOption?.label ?: languageCode.uppercase(Locale.US),
        styleTagEn = "My Cloned Voice • $durText",
        styleTagHi = "My Cloned Voice • $durText",
        gender = VoiceGender.MALE,
        prebuiltVoiceName = "HF Voice Clone",
        languageCode = languageCode,
        styleInstruction = "Cloned personal voice using permanent saved sample.",
        sampleText = lastSynthesizedText.ifBlank { "Saved personal voice sample ($durText)" },
    )
}

fun resolveVoiceById(
    id: String,
    designedVoices: List<DesignedVoiceEntity>,
    clonedVoices: List<ClonedVoiceEntity> = emptyList(),
): VoiceProfile {
    VoiceCatalog.findById(id)?.let { return it }
    clonedVoices.firstOrNull { it.id == id }?.let { return it.toVoiceProfile() }
    designedVoices.firstOrNull { it.id == id }?.let { return it.toVoiceProfile() }
    return VoiceCatalog.defaultVoice
}

// ==================== 1. VOICE CHANGER (SPEECH-TO-SPEECH) ====================

data class VoiceChangerUiState(
    val sourceFile: File? = null,
    val sourceName: String = "",
    val sourceDurationMs: Long = 0L,
    val targetVoice: VoiceProfile = VoiceCatalog.defaultVoice,
    val detectedTranscriptWithTags: String = "",
    val detectedMoodLabel: String = "",
    val convertedFile: File? = null,
    val convertedDurationMs: Long = 0L,
    val modelUsed: String? = null,
    val isImporting: Boolean = false,
    val isConverting: Boolean = false,
    val playingOriginal: Boolean = false,
    val errorMessage: String? = null,
)

// ==================== 2. VOICE DESIGNER (PROMPT-TO-VOICE) ====================

enum class DesignerAgeGroup(val label: String) {
    YOUNG("Young (18–25)"),
    ADULT("Adult (26–40)"),
    MATURE("Mature (41–55)"),
    SENIOR("Senior (55+)"),
}

enum class DesignerGenderOption(val label: String) {
    MALE("Male"),
    FEMALE("Female"),
}

enum class DesignerAccentOption(
    val label: String,
    val languageCode: String?,
    val defaultSample: String,
) {
    HINDI(
        "Indian Hindi",
        "hi-IN",
        "नमस्ते दोस्तों, आज हम एक बिल्कुल नई कहानी की शुरुआत कर रहे हैं—दिल से सुनिए और साथ बने रहिए।",
    ),
    HARYANVI(
        "Haryanvi",
        null,
        "राम-राम भाई! के हाल-चाल सै? आज कुछ बढ़िया अर असली काम करके दिखावांगे।",
    ),
    PUNJABI(
        "Punjabi",
        "pa-IN",
        "सत श्री अकाल दोस्तो! की हाल-चाल ने? आज पूरे जोश नाल कमाल कर देवांगे।",
    ),
    INDIAN_ENGLISH(
        "Indian English",
        "en-IN",
        "Hey everyone, welcome back! Let's break down this idea clearly and make today super productive.",
    ),
    AMERICAN_ENGLISH(
        "American",
        "en-US",
        "Welcome back to the studio. Take a deep breath and listen closely to how natural this voice feels.",
    ),
    BRITISH_ENGLISH(
        "British",
        "en-GB",
        "Good evening and welcome. Today we are exploring a calm, refined narration style built for clarity.",
    ),
}

enum class DesignerStyleOption(val label: String) {
    WARM("Warm & Friendly"),
    ENERGETIC("Energetic"),
    DEEP_NARRATOR("Deep Narrator"),
    CASUAL_FRIEND("Casual Friend"),
    CALM("Calm & Soothing"),
}

data class VoiceDesignerCandidate(
    val id: String,
    val title: String,
    val prebuiltVoiceName: String,
    val languageCode: String?,
    val styleInstruction: String,
    val sampleText: String,
    val bassGainDb: Float,
    val clarityGainDb: Float,
    val previewWavFile: File? = null,
    val durationMs: Long = 0L,
)

data class VoiceDesignerUiState(
    val age: DesignerAgeGroup = DesignerAgeGroup.YOUNG,
    val gender: DesignerGenderOption = DesignerGenderOption.MALE,
    val accent: DesignerAccentOption = DesignerAccentOption.HINDI,
    val style: DesignerStyleOption = DesignerStyleOption.CASUAL_FRIEND,
    val promptText: String = "",
    val isGenerating: Boolean = false,
    val candidates: List<VoiceDesignerCandidate> = emptyList(),
    val selectedCandidateIndex: Int = 0,
    val customSaveName: String = "",
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
)

object VoiceDesignerCatalog {
    val MALE_PREBUILT_VOICES = listOf(
        "Puck", "Algenib", "Fenrir", "Charon", "Orus", "Achird", "Schedar",
        "Algieba", "Rasalgethi", "Zubenelgenubi", "Alnilam", "Sadachbia",
        "Sadaltager", "Iapetus", "Umbriel",
    )

    val FEMALE_PREBUILT_VOICES = listOf(
        "Kore", "Zephyr", "Aoede", "Callirrhoe", "Gacrux", "Despina", "Leda",
        "Autonoe", "Sulafat", "Vindemiatrix", "Erinome", "Laomedeia", "Achernar",
    )

    private val ALL_PREBUILT_SET = (MALE_PREBUILT_VOICES + FEMALE_PREBUILT_VOICES).toSet()

    fun pickDistinctFallbackPrebuilt(
        gender: DesignerGenderOption,
        index: Int,
        style: DesignerStyleOption,
    ): String {
        val pool = if (gender == DesignerGenderOption.FEMALE) {
            when (style) {
                DesignerStyleOption.DEEP_NARRATOR -> listOf("Gacrux", "Despina", "Vindemiatrix")
                DesignerStyleOption.ENERGETIC -> listOf("Zephyr", "Kore", "Autonoe")
                DesignerStyleOption.CALM -> listOf("Leda", "Callirrhoe", "Sulafat")
                else -> listOf("Aoede", "Kore", "Callirrhoe")
            }
        } else {
            when (style) {
                DesignerStyleOption.DEEP_NARRATOR -> listOf("Algenib", "Algieba", "Charon")
                DesignerStyleOption.ENERGETIC -> listOf("Fenrir", "Orus", "Sadachbia")
                DesignerStyleOption.CALM -> listOf("Achird", "Schedar", "Charon")
                else -> listOf("Puck", "Zubenelgenubi", "Achird")
            }
        }
        return pool[index.coerceIn(0, pool.lastIndex)]
    }

    fun normalizePrebuiltName(candidate: String?, gender: DesignerGenderOption, fallbackIdx: Int, style: DesignerStyleOption): String {
        val clean = candidate?.trim().orEmpty()
        val matched = ALL_PREBUILT_SET.firstOrNull { it.equals(clean, ignoreCase = true) }
        return matched ?: pickDistinctFallbackPrebuilt(gender, fallbackIdx, style)
    }
}

object VoiceDesignerParser {
    fun parseThreeCandidates(
        rawJson: String?,
        promptText: String,
        age: DesignerAgeGroup,
        gender: DesignerGenderOption,
        accent: DesignerAccentOption,
        style: DesignerStyleOption,
    ): List<VoiceDesignerCandidate> {
        val parsedList = mutableListOf<VoiceDesignerCandidate>()
        if (!rawJson.isNullOrBlank()) {
            try {
                val cleaned = rawJson
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()
                val jsonObj = JSONObject(cleaned)
                val arr = jsonObj.optJSONArray("samples")
                    ?: jsonObj.optJSONArray("voices")
                    ?: JSONArray()
                for (i in 0 until arr.length()) {
                    if (parsedList.size >= 3) break
                    val item = arr.optJSONObject(i) ?: continue
                    val title = item.optString("title", "Variation ${i + 1}").trim().ifBlank { "Variation ${i + 1}" }
                    val voiceName = VoiceDesignerCatalog.normalizePrebuiltName(
                        item.optString("prebuiltVoiceName"),
                        gender,
                        i,
                        style,
                    )
                    val instruction = item.optString("styleInstruction", "").trim().ifBlank {
                        buildFallbackInstruction(age, gender, accent, style, promptText, i)
                    }
                    val sampleLine = item.optString("sampleText", "").trim().ifBlank { accent.defaultSample }
                    val bass = item.optDouble("bassGainDb", defaultBassForIndex(style, i).toDouble())
                        .toFloat().coerceIn(0f, 5.5f)
                    val clarity = item.optDouble("clarityGainDb", defaultClarityForIndex(style, i).toDouble())
                        .toFloat().coerceIn(0f, 5.5f)
                    parsedList += VoiceDesignerCandidate(
                        id = "cand_${i + 1}_${UUID.randomUUID().toString().take(6)}",
                        title = title,
                        prebuiltVoiceName = voiceName,
                        languageCode = accent.languageCode,
                        styleInstruction = instruction,
                        sampleText = sampleLine,
                        bassGainDb = bass,
                        clarityGainDb = clarity,
                    )
                }
            } catch (_: Exception) {
                // Fall through to deterministic recipe guarantee
            }
        }

        while (parsedList.size < 3) {
            val idx = parsedList.size
            val usedPrebuilt = parsedList.map { it.prebuiltVoiceName }.toSet()
            var candidateVoice = VoiceDesignerCatalog.pickDistinctFallbackPrebuilt(gender, idx, style)
            if (candidateVoice in usedPrebuilt) {
                val fullPool = if (gender == DesignerGenderOption.FEMALE) {
                    VoiceDesignerCatalog.FEMALE_PREBUILT_VOICES
                } else {
                    VoiceDesignerCatalog.MALE_PREBUILT_VOICES
                }
                candidateVoice = fullPool.firstOrNull { it !in usedPrebuilt } ?: candidateVoice
            }
            val label = when (idx) {
                0 -> "Natural Take"
                1 -> "Warm & Expressive"
                else -> "Crisp Studio Take"
            }
            parsedList += VoiceDesignerCandidate(
                id = "cand_${idx + 1}_${UUID.randomUUID().toString().take(6)}",
                title = label,
                prebuiltVoiceName = candidateVoice,
                languageCode = accent.languageCode,
                styleInstruction = buildFallbackInstruction(age, gender, accent, style, promptText, idx),
                sampleText = accent.defaultSample,
                bassGainDb = defaultBassForIndex(style, idx),
                clarityGainDb = defaultClarityForIndex(style, idx),
            )
        }
        return parsedList.take(3)
    }

    private fun defaultBassForIndex(style: DesignerStyleOption, idx: Int): Float = when (style) {
        DesignerStyleOption.DEEP_NARRATOR -> listOf(3.8f, 4.6f, 2.8f)[idx % 3]
        DesignerStyleOption.WARM, DesignerStyleOption.CASUAL_FRIEND -> listOf(2.2f, 3.0f, 1.6f)[idx % 3]
        DesignerStyleOption.ENERGETIC -> listOf(1.8f, 2.4f, 1.2f)[idx % 3]
        DesignerStyleOption.CALM -> listOf(2.5f, 3.2f, 1.8f)[idx % 3]
    }

    private fun defaultClarityForIndex(style: DesignerStyleOption, idx: Int): Float = when (style) {
        DesignerStyleOption.DEEP_NARRATOR -> listOf(2.2f, 1.8f, 3.0f)[idx % 3]
        DesignerStyleOption.ENERGETIC -> listOf(3.4f, 4.0f, 2.8f)[idx % 3]
        else -> listOf(2.6f, 2.0f, 3.4f)[idx % 3]
    }

    private fun buildFallbackInstruction(
        age: DesignerAgeGroup,
        gender: DesignerGenderOption,
        accent: DesignerAccentOption,
        style: DesignerStyleOption,
        prompt: String,
        variantIdx: Int,
    ): String {
        val nuance = when (variantIdx) {
            0 -> "balanced natural phrasing and authentic relaxed pacing"
            1 -> "slightly warmer closer-mic intimacy with subtle emotional lift"
            else -> "crisper articulation with confident upbeat studio presence"
        }
        val cleanPrompt = prompt.trim().take(220)
        return buildString {
            append("${age.label} ${gender.label} voice speaking in authentic ${accent.label} accent, ")
            append("${style.label} delivery, $nuance")
            if (cleanPrompt.isNotEmpty()) {
                append(", matching user direction: $cleanPrompt")
            }
        }
    }
}

// ==================== 3. SPEECH-TO-TEXT (SCRIBE) ====================

enum class ScribeLanguageOption(
    val label: String,
    val whisperCode: String?,
    val instruction: String,
) {
    AUTO("Auto", null, "Auto-detect spoken language accurately (Hindi, Haryanvi, Hinglish, or English)."),
    HINDI("Hindi", "hi", "Transcribe Hindi speech clearly in Devanagari script."),
    HINGLISH("Hinglish", "hi", "Transcribe mixed Hindi-English conversational speech naturally in Hinglish (Latin script with crisp Hindi words)."),
    HARYANVI("Haryanvi", "hi", "Transcribe rustic Haryanvi dialect accurately preserving authentic regional words."),
    ENGLISH("English", "en", "Transcribe English speech cleanly with accurate punctuation."),
}

data class ScribeSegment(
    val id: String = UUID.randomUUID().toString().take(8),
    val speaker: String,
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

data class ScribeUiState(
    val sourceName: String = "",
    val isVideoSource: Boolean = false,
    val language: ScribeLanguageOption = ScribeLanguageOption.AUTO,
    val isTranscribing: Boolean = false,
    val modelUsed: String? = null,
    val segments: List<ScribeSegment> = emptyList(),
    val fullText: String = "",
    val savedFileNotice: String? = null,
    val errorMessage: String? = null,
)

object ScribeFormatter {

    fun formatClockTimestamp(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L).toInt()
        val mins = totalSec / 60
        val secs = totalSec % 60
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    fun formatSrtTimestamp(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hrs = safe / 3_600_000L
        val mins = (safe % 3_600_000L) / 60_000L
        val secs = (safe % 60_000L) / 1000L
        val millis = safe % 1000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hrs, mins, secs, millis)
    }

    fun toPlainText(segments: List<ScribeSegment>): String {
        if (segments.isEmpty()) return ""
        return segments.joinToString("\n\n") { seg ->
            val range = "[${formatClockTimestamp(seg.startMs)} - ${formatClockTimestamp(seg.endMs)}]"
            "$range ${seg.speaker}:\n${seg.text.trim()}"
        }
    }

    fun toSrtText(segments: List<ScribeSegment>): String {
        if (segments.isEmpty()) return ""
        return segments.mapIndexed { idx, seg ->
            val start = formatSrtTimestamp(seg.startMs)
            val end = formatSrtTimestamp(seg.endMs.coerceAtLeast(seg.startMs + 400L))
            buildString {
                appendLine(idx + 1)
                appendLine("$start --> $end")
                append("[${seg.speaker}] ${seg.text.trim()}")
            }
        }.joinToString("\n\n")
    }

    fun parseDiarizedJson(rawText: String, durationMs: Long): List<ScribeSegment> {
        val cleaned = rawText
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val obj = JSONObject(cleaned)
        val arr = obj.optJSONArray("segments") ?: JSONArray()
        val out = mutableListOf<ScribeSegment>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val txt = item.optString("text", "").trim()
            if (txt.isEmpty()) continue
            val speaker = item.optString("speaker", "Speaker 1").trim().ifBlank { "Speaker 1" }
            val startMs = item.optLong("startMs", (i * 2500L)).coerceAtLeast(0L)
            val endMs = item.optLong("endMs", startMs + 2400L).coerceAtLeast(startMs + 350L)
            out += ScribeSegment(
                speaker = speaker,
                startMs = startMs,
                endMs = endMs,
                text = txt,
            )
        }
        if (out.isEmpty()) {
            val fallbackFull = obj.optString("fullText", "").trim()
            if (fallbackFull.isNotEmpty()) {
                out += ScribeSegment(
                    speaker = "Speaker 1",
                    startMs = 0L,
                    endMs = durationMs.coerceAtLeast(1500L),
                    text = fallbackFull,
                )
            }
        }
        return out
    }
}

// ==================== 4. AUTO DUBBING STUDIO ====================

enum class DubLanguageOption(
    val label: String,
    val ttsHint: String,
    val languageCode: String?,
) {
    ENGLISH("English", "natural spoken English", "en-US"),
    HINDI("Hindi", "natural conversational Hindi", "hi-IN"),
    HINGLISH("Hinglish", "natural everyday Hinglish (Hindi + English mix)", "hi-IN"),
    HARYANVI("Haryanvi", "authentic natural Haryanvi dialect", null),
    PUNJABI("Punjabi", "natural spoken Punjabi", "pa-IN"),
    MARATHI("Marathi", "natural spoken Marathi", "mr-IN"),
    SPANISH("Spanish", "natural spoken Spanish", "es-ES"),
}

data class DubSegment(
    val id: String = UUID.randomUUID().toString().take(8),
    val speaker: String,
    val startMs: Long,
    val endMs: Long,
    val originalText: String,
    val translatedText: String,
    val synthesizedWavPath: String? = null,
)

data class DubbingUiState(
    val sourceUri: Uri? = null,
    val sourceName: String = "",
    val isVideoSource: Boolean = false,
    val videoMeta: VideoSourceMetadata? = null,
    val sourceLanguage: DubLanguageOption = DubLanguageOption.ENGLISH,
    val targetLanguage: DubLanguageOption = DubLanguageOption.HINDI,
    val speakerOneVoice: VoiceProfile = VoiceCatalog.findById("hi_male_casual") ?: VoiceCatalog.defaultVoice,
    val speakerTwoVoice: VoiceProfile = VoiceCatalog.findById("hi_female_soft") ?: VoiceCatalog.defaultSecondSpeaker,
    val segments: List<DubSegment> = emptyList(),
    val isPreparingTranscript: Boolean = false,
    val isSynthesizingDub: Boolean = false,
    val isExportingVideo: Boolean = false,
    val exportProgress: Float = 0f,
    val exportStatusText: String = "",
    val dubbedAudioFile: File? = null,
    val dubbedAudioDurationMs: Long = 0L,
    val originalVideoVolume: Float = 0.15f,
    val isPreviewPlaying: Boolean = false,
    val previewPositionMs: Long = 0L,
    val modelUsed: String? = null,
    val errorMessage: String? = null,
)

data class TimedWavClip(
    val startMs: Long,
    val wavBytes: ByteArray,
)

object DubTimelineMath {

    /**
     * Places each dubbed speech clip onto a continuous 24kHz mono WAV timeline respecting
     * original segment startMs while preventing awkward speech overlap if a translation speaks slightly longer.
     */
    fun alignDubbedClipsToWav(
        clips: List<TimedWavClip>,
        sampleRate: Int = 24000,
        minTotalDurationMs: Long = 0L,
    ): Pair<ByteArray, Long> {
        if (clips.isEmpty()) {
            val minSamples = ((minTotalDurationMs.coerceAtLeast(500L) * sampleRate) / 1000L).toInt()
            return StudioAudioProcessor.floatsToWavBytes(FloatArray(minSamples), sampleRate) to minTotalDurationMs
        }

        val sorted = clips.sortedBy { it.startMs }
        data class PlacedSegment(val startSample: Int, val samples: FloatArray)
        val placed = mutableListOf<PlacedSegment>()
        var cursorSample = 0
        var maxSampleEnd = ((minTotalDurationMs.coerceAtLeast(0L) * sampleRate) / 1000L).toInt()
        val gapSamples = (sampleRate * 0.08f).toInt()

        for (clip in sorted) {
            val parsed = StudioAudioProcessor.parseWav(clip.wavBytes)
            var floats = StudioAudioProcessor.downmixToMonoFloats(
                pcmBytes = parsed.pcmBytes,
                channels = parsed.channels,
                bitsPerSample = parsed.bitsPerSample,
            )
            if (floats.isEmpty()) continue
            if (parsed.sampleRate != sampleRate) {
                floats = StudioAudioProcessor.resampleMonoFloats(floats, parsed.sampleRate, sampleRate)
            }
            val desiredStart = ((clip.startMs.coerceAtLeast(0L) * sampleRate) / 1000L).toInt()
            val actualStart = maxOf(desiredStart, cursorSample)
            placed += PlacedSegment(actualStart, floats)
            cursorSample = actualStart + floats.size + gapSamples
            if (actualStart + floats.size > maxSampleEnd) {
                maxSampleEnd = actualStart + floats.size
            }
        }

        val out = FloatArray(maxSampleEnd.coerceAtLeast(1))
        for (seg in placed) {
            val fadeSamples = (sampleRate * 0.008f).toInt().coerceAtMost(seg.samples.size / 4)
            for (i in seg.samples.indices) {
                val dst = seg.startSample + i
                if (dst >= out.size) break
                val fadeIn = if (i < fadeSamples) i.toFloat() / fadeSamples.coerceAtLeast(1) else 1f
                val distEnd = seg.samples.size - 1 - i
                val fadeOut = if (distEnd < fadeSamples) distEnd.toFloat() / fadeSamples.coerceAtLeast(1) else 1f
                val combined = out[dst] + seg.samples[i] * fadeIn * fadeOut
                out[dst] = if (abs(combined) > 0.92f) tanh(combined.toDouble()).toFloat() else combined
            }
        }

        val wav = StudioAudioProcessor.floatsToWavBytes(out, sampleRate)
        val durMs = (out.size.toLong() * 1000L) / sampleRate.coerceAtLeast(1)
        return wav to durMs
    }

    fun parseTranslationsJson(rawText: String, baseSegments: List<DubSegment>): List<DubSegment> {
        val cleaned = rawText
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val obj = JSONObject(cleaned)
        val arr = obj.optJSONArray("translations")
            ?: obj.optJSONArray("segments")
            ?: JSONArray()
        val byIndex = mutableMapOf<Int, String>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val idx = item.optInt("index", i)
            val txt = item.optString("translatedText", "").trim()
                .ifBlank { item.optString("text", "").trim() }
            if (txt.isNotEmpty()) {
                byIndex[idx] = txt
            }
        }
        return baseSegments.mapIndexed { idx, seg ->
            seg.copy(translatedText = byIndex[idx] ?: seg.translatedText)
        }
    }
}

// ==================== 5. LONG-FORM PROJECTS ====================

enum class LongFormEmotionStyle(val label: String, val instructionHint: String) {
    NATURAL("Natural", "natural clear audiobook narration"),
    WARM("Warm", "warm gentle empathetic storytelling voice"),
    EXCITED("Excited", "enthusiastic bright energetic delivery"),
    SERIOUS("Serious", "serious authoritative firm documentary tone"),
    CALM("Calm", "calm slow soothing reflective cadence"),
    DRAMATIC("Dramatic", "dramatic cinematic vocal emphasis"),
    WHISPER("Soft Whisper", "soft intimate low-volume whisper tone"),
}

data class LongFormParagraphBlock(
    val id: String = UUID.randomUUID().toString().take(8),
    val text: String,
    val voiceId: String,
    val voiceName: String,
    val emotionStyle: LongFormEmotionStyle = LongFormEmotionStyle.NATURAL,
    val pauseAfterSec: Float = 0.8f,
    val renderedWavPath: String? = null,
    val durationMs: Long = 0L,
    val isGenerating: Boolean = false,
)

data class LongFormUiState(
    val activeProjectId: String? = null,
    val projectTitle: String = "Untitled Audiobook",
    val rawScriptInput: String = "",
    val paragraphs: List<LongFormParagraphBlock> = emptyList(),
    val mergedAudioFile: File? = null,
    val mergedDurationMs: Long = 0L,
    val isSplittingOrSaving: Boolean = false,
    val isRenderingAll: Boolean = false,
    val renderProgressText: String = "",
    val errorMessage: String? = null,
)

object LongFormParagraphSplitter {

    fun splitScriptIntoBlocks(
        rawScript: String,
        defaultVoice: VoiceProfile,
    ): List<LongFormParagraphBlock> {
        val normalized = rawScript.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()

        val initialParagraphs = normalized
            .split(Regex("\\n\\s*\\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val finalChunks = mutableListOf<String>()
        for (para in initialParagraphs) {
            if (para.length <= 420) {
                finalChunks += para
            } else {
                // Break long dense paragraphs cleanly at sentence boundaries around ~360 chars
                val sentences = para.split(Regex("(?<=[।.!?])\\s+"))
                val buf = StringBuilder()
                for (sentence in sentences) {
                    if (buf.isNotEmpty() && buf.length + sentence.length > 360) {
                        finalChunks += buf.toString().trim()
                        buf.clear()
                    }
                    if (buf.isNotEmpty()) buf.append(' ')
                    buf.append(sentence)
                }
                if (buf.isNotEmpty()) {
                    finalChunks += buf.toString().trim()
                }
            }
        }

        return finalChunks.map { chunk ->
            LongFormParagraphBlock(
                text = chunk,
                voiceId = defaultVoice.id,
                voiceName = defaultVoice.nameEn,
                emotionStyle = LongFormEmotionStyle.NATURAL,
                pauseAfterSec = 0.8f,
            )
        }
    }

    fun toJson(blocks: List<LongFormParagraphBlock>): String {
        val arr = JSONArray()
        blocks.forEach { b ->
            arr.put(
                JSONObject().apply {
                    put("id", b.id)
                    put("text", b.text)
                    put("voiceId", b.voiceId)
                    put("voiceName", b.voiceName)
                    put("emotionStyle", b.emotionStyle.name)
                    put("pauseAfterSec", b.pauseAfterSec.toDouble())
                    if (!b.renderedWavPath.isNullOrBlank()) {
                        put("renderedWavPath", b.renderedWavPath)
                    }
                    put("durationMs", b.durationMs)
                }
            )
        }
        return arr.toString()
    }

    fun fromJson(rawJson: String): List<LongFormParagraphBlock> {
        if (rawJson.isBlank()) return emptyList()
        val arr = JSONArray(rawJson)
        val list = mutableListOf<LongFormParagraphBlock>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val text = obj.optString("text", "").trim()
            if (text.isEmpty()) continue
            val emotionName = obj.optString("emotionStyle", LongFormEmotionStyle.NATURAL.name)
            val emotion = LongFormEmotionStyle.entries.firstOrNull { it.name == emotionName }
                ?: LongFormEmotionStyle.NATURAL
            val path = obj.optString("renderedWavPath", "").takeIf { it.isNotBlank() }
            list += LongFormParagraphBlock(
                id = obj.optString("id", UUID.randomUUID().toString().take(8)),
                text = text,
                voiceId = obj.optString("voiceId", VoiceCatalog.defaultVoice.id),
                voiceName = obj.optString("voiceName", VoiceCatalog.defaultVoice.nameEn),
                emotionStyle = emotion,
                pauseAfterSec = obj.optDouble("pauseAfterSec", 0.8).toFloat().coerceIn(0f, 4f),
                renderedWavPath = path,
                durationMs = obj.optLong("durationMs", 0L),
            )
        }
        return list
    }
}

// ==================== 6. LIVE AI VOICE AGENT ====================

enum class AgentRolePreset(
    val label: String,
    val defaultVoiceId: String,
    val systemPersonaPrompt: String,
    val greetingHint: String,
) {
    HARYANVI_COACH(
        label = "Haryanvi Fitness Coach",
        defaultVoiceId = "hr_gym_coach",
        systemPersonaPrompt = "You are a motivating, warm young-adult Haryanvi Fitness Coach talking like a real Indian gym buddy on a voice call. Respond naturally in simple Haryanvi/Hindi/Hinglish. Keep replies under 35 words, punchy, real, and human — never sound robotic or repeat filler phrases.",
        greetingHint = "Ask about workout split, diet, or daily motivation.",
    ),
    ENGLISH_FRIEND(
        label = "English Practice Friend",
        defaultVoiceId = "en_indian_warm_m",
        systemPersonaPrompt = "You are a warm, confident young-adult Indian friend helping the user practice spoken English casually on a phone call. Gently encourage them, reply in natural conversational English (or Hinglish if asked), and keep responses concise under 40 words so the voice call flows quickly.",
        greetingHint = "Practice interviews, daily small talk, or pronunciation.",
    ),
    CUSTOMER_CARE(
        label = "Customer Care",
        defaultVoiceId = "hi_female_soft",
        systemPersonaPrompt = "You are a polite, helpful, natural-sounding Customer Care specialist speaking Hindi, Hinglish, or English matching the caller's language. Solve questions concisely in 1-3 short natural sentences suitable for voice playback.",
        greetingHint = "Roleplay support calls, order help, or product Q&A.",
    ),
    CUSTOM(
        label = "Custom Role",
        defaultVoiceId = "hi_male_casual",
        systemPersonaPrompt = "You are a natural, friendly conversational AI voice companion speaking like a real person on a phone call in Hindi, Hinglish, or English. Keep replies concise and natural for spoken voice playback.",
        greetingHint = "Write any custom personality or scenario below.",
    ),
}

enum class AgentOrbPhase {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
}

data class AgentChatMessage(
    val id: String = UUID.randomUUID().toString().take(10),
    val isUser: Boolean,
    val text: String,
    val audioFilePath: String? = null,
    val modelUsed: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class ConversationalAgentUiState(
    val selectedRole: AgentRolePreset = AgentRolePreset.HARYANVI_COACH,
    val customRolePrompt: String = AgentRolePreset.CUSTOM.systemPersonaPrompt,
    val agentVoice: VoiceProfile = VoiceCatalog.findById("hr_gym_coach") ?: VoiceCatalog.defaultVoice,
    val orbPhase: AgentOrbPhase = AgentOrbPhase.IDLE,
    val micLevel: Float = 0.08f,
    val typedInput: String = "",
    val messages: List<AgentChatMessage> = emptyList(),
    val isProcessingTurn: Boolean = false,
    val errorMessage: String? = null,
)
