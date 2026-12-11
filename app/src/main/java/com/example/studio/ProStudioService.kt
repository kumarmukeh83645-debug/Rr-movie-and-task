package com.example.studio

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import com.example.audio.AudioDecoderHelper
import com.example.audio.StudioAudioProcessor
import com.example.audio.VideoAudioExtractor
import com.example.data.model.ParsedSynthesisPlan
import com.example.data.model.ScriptTagParser
import com.example.data.model.TtsModels
import com.example.data.model.VoiceProfile
import com.example.data.remote.ApiProviderType
import com.example.data.remote.ApiQuotaAndKeyManager
import com.example.data.remote.GeminiTtsService
import com.example.data.remote.GroqApiClient
import com.example.data.remote.HttpApiException
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets

private const val TAG = "ProStudioService"
private const val FLASH_MULTIMODAL_MODEL = "gemini-3.5-flash-lite"
private const val MAX_INLINE_AUDIO_BYTES = 13 * 1024 * 1024

data class VoiceChangerResult(
    val transcriptWithTags: String,
    val moodSummary: String,
    val convertedWavFile: File,
    val durationMs: Long,
    val modelUsed: String,
)

data class ScribeResult(
    val segments: List<ScribeSegment>,
    val fullText: String,
    val modelUsed: String,
)

data class AgentTurnResult(
    val userTranscript: String,
    val replyText: String,
    val replyAudioFile: File,
    val durationMs: Long,
    val modelUsed: String,
)

class ProStudioService(
    private val appContext: Context,
    private val quotaManager: ApiQuotaAndKeyManager,
    private val ttsService: GeminiTtsService,
    private val sfxEngine: com.example.audio.SfxSoundEngine,
) {
    private val workDir: File
        get() = File(appContext.filesDir, "pro_studio_work").apply { if (!exists()) mkdirs() }

    // ==================== 1. VOICE CHANGER (SPEECH-TO-SPEECH) ====================

    suspend fun convertVoiceSpeechToSpeech(
        sourceAudioFile: File,
        targetVoice: VoiceProfile,
        preferredModel: String = TtsModels.FLASH_LITE,
    ): Result<VoiceChangerResult> = withContext(Dispatchers.IO) {
        try {
            if (!sourceAudioFile.exists() || sourceAudioFile.length() <= 44L) {
                return@withContext Result.failure(IllegalArgumentException("Record or upload an audio clip first."))
            }

            val uploadAudio = prepareCompactAudioForUpload(sourceAudioFile)
            val analysisPrompt = """
                Listen carefully to the user's speech in this audio clip.
                1) Transcribe the EXACT spoken words verbatim in the same language/script (Hindi, Haryanvi, Hinglish, or English).
                2) Observe the speaker's vocal emotions, laugh, whisper, excitement, anger, seriousness, or slow cadence, AND real pause gaps between phrases.
                3) Insert ONLY valid inline tags ONLY where genuinely present in the audio:
                   Allowed emotion tags: [laugh], [chuckle], [excited], [angry], [whisper], [slow], [serious], [sad]
                   Allowed pause tags: [pause 0.7s], [pause 1.5s], [pause 2.5s]
                Return ONLY a valid JSON object:
                {"transcriptWithTags": "...", "moodSummary": "short 2-4 word expression summary"}
            """.trimIndent()

            var transcriptWithTags = ""
            var moodSummary = "Natural"
            var analysisModel = FLASH_MULTIMODAL_MODEL

            val multimodalAttempt = runCatching {
                callGeminiFlashAudioJson(
                    audioFile = uploadAudio,
                    prompt = analysisPrompt,
                )
            }

            if (multimodalAttempt.isSuccess) {
                val (rawJson, modelLabel) = multimodalAttempt.getOrThrow()
                analysisModel = modelLabel
                val obj = JSONObject(stripCodeFence(rawJson))
                transcriptWithTags = obj.optString("transcriptWithTags", "").trim()
                moodSummary = obj.optString("moodSummary", "Natural").trim().ifBlank { "Natural" }
            } else {
                // Fallback: Groq Whisper STT + smart mood tagging if Gemini multimodal keys are cooling down
                val groqSlot = quotaManager.getReadyGroqSlotOrNull()
                if (groqSlot != null) {
                    val text = GroqApiClient.transcribeWithGroqWhisper(
                        apiKey = groqSlot.apiKey,
                        mediaFile = uploadAudio,
                    )
                    quotaManager.recordSuccess(groqSlot.id, text.length, false, GroqApiClient.GROQ_WHISPER_MODEL)
                    transcriptWithTags = text
                    analysisModel = GroqApiClient.GROQ_WHISPER_MODEL
                } else {
                    throw multimodalAttempt.exceptionOrNull()
                        ?: IllegalStateException("Unable to analyze source speech right now.")
                }
            }

            if (transcriptWithTags.isBlank()) {
                return@withContext Result.failure(IllegalStateException("No speech words were detected in your recording."))
            }

            val plan = ScriptTagParser.parseForSynthesis(
                script = transcriptWithTags,
                baseVoiceStyle = targetVoice.styleInstruction,
                customStyle = moodSummary,
                speed = 1.0f,
            )

            val synth = ttsService.synthesizeFromPlan(
                plan = plan,
                voice = targetVoice,
                quotaSaverSingleCall = true,
                preferredModel = preferredModel,
            )

            val assembledWav = StudioAudioProcessor.assembleSingleCallTrack(
                rawWavBytes = synth.wavParts.first(),
                plan = plan,
                sfxEngine = sfxEngine,
            )
            val (masteredWav, durMs) = StudioAudioProcessor.masterWav(
                rawWavBytes = assembledWav,
                bassGainDb = 2.0f,
                clarityGainDb = 2.5f,
                normalizeVolume = true,
            )

            val outFile = File(workDir, "vc_${System.currentTimeMillis()}.wav")
            outFile.writeBytes(masteredWav)

            Result.success(
                VoiceChangerResult(
                    transcriptWithTags = transcriptWithTags,
                    moodSummary = moodSummary,
                    convertedWavFile = outFile,
                    durationMs = durMs,
                    modelUsed = "$analysisModel → ${synth.modelUsed}",
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Voice Changer conversion failed", e)
            Result.failure(e)
        }
    }

    // ==================== 2. VOICE DESIGNER (PROMPT-TO-VOICE) ====================

    suspend fun generateVoiceDesignerSamples(
        age: DesignerAgeGroup,
        gender: DesignerGenderOption,
        accent: DesignerAccentOption,
        style: DesignerStyleOption,
        promptText: String,
        preferredModel: String = TtsModels.FLASH_LITE,
    ): Result<List<VoiceDesignerCandidate>> = withContext(Dispatchers.IO) {
        try {
            val allowedVoices = if (gender == DesignerGenderOption.FEMALE) {
                VoiceDesignerCatalog.FEMALE_PREBUILT_VOICES
            } else {
                VoiceDesignerCatalog.MALE_PREBUILT_VOICES
            }

            val sysPrompt = """
                You are an expert voice casting director for Gemini Audio TTS.
                Design exactly 3 genuinely DISTINCT voice options matching the user's specs.
                CRITICAL: Each option MUST use a DIFFERENT "prebuiltVoiceName" picked strictly from this allowlist:
                ${allowedVoices.joinToString(", ")}
                Return ONLY valid JSON:
                {
                  "samples": [
                    {
                      "title": "short 2-3 word label e.g. Warm Baritone",
                      "prebuiltVoiceName": "exact name from allowlist",
                      "styleInstruction": "detailed vocal style, accent, pacing, resonance description",
                      "sampleText": "1 natural sentence in ${accent.label} matching the persona",
                      "bassGainDb": 2.2,
                      "clarityGainDb": 2.6
                    }
                  ]
                }
            """.trimIndent()

            val userPrompt = buildString {
                appendLine("Age Group: ${age.label}")
                appendLine("Gender: ${gender.label}")
                appendLine("Accent / Language: ${accent.label}")
                appendLine("Primary Style: ${style.label}")
                if (promptText.isNotBlank()) {
                    appendLine("User Description: ${promptText.trim()}")
                }
            }

            val rawJson = runCatching {
                callSmartTextRouter(sysPrompt, userPrompt, expectJson = true).first
            }.getOrNull()

            val recipes = VoiceDesignerParser.parseThreeCandidates(
                rawJson = rawJson,
                promptText = promptText,
                age = age,
                gender = gender,
                accent = accent,
                style = style,
            )

            val synthesized = recipes.mapIndexed { idx, candidate ->
                val tempProfile = VoiceProfile(
                    id = candidate.id,
                    nameEn = candidate.title,
                    nameHi = candidate.title,
                    category = com.example.data.model.VoiceCategory.ENGLISH,
                    languageTag = accent.label,
                    styleTagEn = style.label,
                    styleTagHi = style.label,
                    gender = if (gender == DesignerGenderOption.FEMALE) com.example.data.model.VoiceGender.FEMALE else com.example.data.model.VoiceGender.MALE,
                    prebuiltVoiceName = candidate.prebuiltVoiceName,
                    languageCode = candidate.languageCode,
                    styleInstruction = candidate.styleInstruction,
                    sampleText = candidate.sampleText,
                )
                val ttsRes = ttsService.synthesizeSingle(
                    text = candidate.sampleText,
                    voice = tempProfile,
                    customStyle = candidate.styleInstruction,
                    speed = 1.0f,
                    preferredModel = preferredModel,
                )
                val (mastered, durMs) = StudioAudioProcessor.masterWav(
                    rawWavBytes = ttsRes.wavBytes,
                    bassGainDb = candidate.bassGainDb,
                    clarityGainDb = candidate.clarityGainDb,
                    normalizeVolume = true,
                )
                val file = File(workDir, "vd_${idx + 1}_${System.currentTimeMillis()}.wav")
                file.writeBytes(mastered)
                candidate.copy(previewWavFile = file, durationMs = durMs)
            }

            Result.success(synthesized)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Voice Designer generation failed", e)
            Result.failure(e)
        }
    }

    // ==================== 3. SPEECH-TO-TEXT (SCRIBE WITH DIARIZATION) ====================

    suspend fun transcribeUriWithDiarization(
        sourceUri: Uri,
        isVideo: Boolean,
        language: ScribeLanguageOption,
    ): Result<ScribeResult> = withContext(Dispatchers.IO) {
        var tempMedia: File? = null
        try {
            val (mediaFile, durationMs) = extractAudioMediaForAi(sourceUri, isVideo)
            tempMedia = mediaFile

            val prompt = """
                You are VoxStudio Scribe, a studio-grade multilingual Speech-to-Text transcriber with Speaker Diarization.
                Instruction: ${language.instruction}
                Approximate total duration: ${durationMs.coerceAtLeast(1000L)} ms.
                Rules:
                - Identify distinct speakers consistently as "Speaker 1", "Speaker 2", etc. (use "Speaker 1" if single speaker).
                - Provide accurate startMs and endMs millisecond timestamps for each spoken segment.
                - Keep each segment a natural spoken sentence or phrase.
                Return ONLY valid JSON:
                {
                  "fullText": "complete transcript",
                  "segments": [
                    {"speaker": "Speaker 1", "startMs": 0, "endMs": 2800, "text": "..."}
                  ]
                }
            """.trimIndent()

            val geminiAttempt = runCatching {
                val (rawJson, modelName) = callGeminiFlashAudioJson(mediaFile, prompt)
                val segs = ScribeFormatter.parseDiarizedJson(rawJson, durationMs)
                if (segs.isEmpty()) throw IllegalStateException("No speech segments recognized.")
                ScribeResult(
                    segments = segs,
                    fullText = ScribeFormatter.toPlainText(segs),
                    modelUsed = "Gemini ($modelName)",
                )
            }

            if (geminiAttempt.isSuccess) {
                return@withContext Result.success(geminiAttempt.getOrThrow())
            }

            // Fallback to Groq Whisper timed + speaker assignment via LLM
            val groqSlot = quotaManager.getReadyGroqSlotOrNull()
            if (groqSlot != null) {
                val captionMode = when (language) {
                    ScribeLanguageOption.HINDI -> com.example.video.CaptionLanguageMode.HINDI_DEVANAGARI
                    ScribeLanguageOption.HINGLISH,
                    ScribeLanguageOption.HARYANVI,
                    ScribeLanguageOption.AUTO,
                    -> com.example.video.CaptionLanguageMode.HINGLISH
                    ScribeLanguageOption.ENGLISH -> com.example.video.CaptionLanguageMode.ENGLISH
                }
                val timed = GroqApiClient.transcribeWithGroqWhisperTimed(
                    apiKey = groqSlot.apiKey,
                    mediaFile = mediaFile,
                    languageMode = captionMode,
                )
                quotaManager.recordSuccess(groqSlot.id, timed.fullText.length, false, GroqApiClient.GROQ_WHISPER_MODEL)
                val segs = timed.lines.map { line ->
                    ScribeSegment(
                        speaker = "Speaker 1",
                        startMs = line.startMs,
                        endMs = line.endMs,
                        text = line.text,
                    )
                }
                return@withContext Result.success(
                    ScribeResult(
                        segments = segs,
                        fullText = ScribeFormatter.toPlainText(segs),
                        modelUsed = timed.modelUsed,
                    )
                )
            }

            Result.failure(
                geminiAttempt.exceptionOrNull()
                    ?: IllegalStateException("Transcription failed. Check Gemini or Groq API quota.")
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Scribe transcription failed", e)
            Result.failure(e)
        } finally {
            try { tempMedia?.delete() } catch (_: Exception) {}
        }
    }

    suspend fun saveTextToPublicDownloads(
        context: Context,
        fileName: String,
        content: String,
        mimeType: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/VoxStudio")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IllegalStateException("Could not create file in Downloads."))
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(StandardCharsets.UTF_8))
                } ?: return@withContext Result.failure(IllegalStateException("Could not open download output stream."))
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "VoxStudio")
                if (!dir.exists()) dir.mkdirs()
                File(dir, fileName).writeText(content, StandardCharsets.UTF_8)
            }
            Result.success(fileName)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ==================== 4. AUTO DUBBING STUDIO ====================

    suspend fun extractAndTranslateForDubbing(
        sourceUri: Uri,
        isVideo: Boolean,
        sourceLanguage: DubLanguageOption,
        targetLanguage: DubLanguageOption,
    ): Result<Pair<List<DubSegment>, String>> = withContext(Dispatchers.IO) {
        try {
            val scribeLang = when (sourceLanguage) {
                DubLanguageOption.HINDI -> ScribeLanguageOption.HINDI
                DubLanguageOption.HINGLISH -> ScribeLanguageOption.HINGLISH
                DubLanguageOption.HARYANVI -> ScribeLanguageOption.HARYANVI
                DubLanguageOption.ENGLISH -> ScribeLanguageOption.ENGLISH
                else -> ScribeLanguageOption.AUTO
            }
            val scribeRes = transcribeUriWithDiarization(sourceUri, isVideo, scribeLang).getOrThrow()
            val baseSegments = scribeRes.segments.map { seg ->
                DubSegment(
                    speaker = seg.speaker,
                    startMs = seg.startMs,
                    endMs = seg.endMs,
                    originalText = seg.text,
                    translatedText = seg.text,
                )
            }
            if (sourceLanguage == targetLanguage) {
                return@withContext Result.success(baseSegments to scribeRes.modelUsed)
            }

            val indexedArray = JSONArray().apply {
                baseSegments.forEachIndexed { index, seg ->
                    put(
                        JSONObject()
                            .put("index", index)
                            .put("text", seg.originalText)
                    )
                }
            }
            val sysPrompt = """
                You are a natural dialogue translator for video/audio dubbing.
                Translate each line from ${sourceLanguage.label} into ${targetLanguage.ttsHint}.
                Keep conversational emotion, human phrasing, and similar spoken length so the dubbing syncs well to the original timestamps.
                Do not add labels or explanations.
                Return ONLY valid JSON:
                {"translations": [{"index": 0, "translatedText": "..."}]}
            """.trimIndent()

            val (rawTransJson, transModel) = callSmartTextRouter(
                systemPrompt = sysPrompt,
                userPrompt = indexedArray.toString(),
                expectJson = true,
            )
            val translated = DubTimelineMath.parseTranslationsJson(rawTransJson, baseSegments)
            Result.success(translated to "${scribeRes.modelUsed} → $transModel")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Auto Dubbing extract & translate failed", e)
            Result.failure(e)
        }
    }

    suspend fun synthesizeDubbedAudioTrack(
        segments: List<DubSegment>,
        speakerOneVoice: VoiceProfile,
        speakerTwoVoice: VoiceProfile,
        targetLanguage: DubLanguageOption,
        minTotalDurationMs: Long,
        preferredModel: String = TtsModels.FLASH_LITE,
    ): Result<Triple<List<DubSegment>, File, Long>> = withContext(Dispatchers.IO) {
        try {
            val activeSegs = segments.filter { it.translatedText.isNotBlank() }
            if (activeSegs.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("No dialogue segments available to dub."))
            }

            val updatedSegments = mutableListOf<DubSegment>()
            val timedClips = mutableListOf<TimedWavClip>()

            for (seg in segments) {
                val cleanLine = seg.translatedText.trim()
                if (cleanLine.isEmpty()) {
                    updatedSegments += seg
                    continue
                }
                val isSecondSpeaker = seg.speaker.contains("2") || seg.speaker.contains("3")
                val baseVoice = if (isSecondSpeaker) speakerTwoVoice else speakerOneVoice
                val langProfile = if (targetLanguage.languageCode != null) {
                    baseVoice.copy(languageCode = targetLanguage.languageCode)
                } else {
                    baseVoice
                }
                val synth = ttsService.synthesizeSingle(
                    text = cleanLine,
                    voice = langProfile,
                    customStyle = "natural ${targetLanguage.ttsHint} dubbing delivery",
                    speed = 1.0f,
                    preferredModel = preferredModel,
                )
                val segFile = File(workDir, "dub_seg_${seg.id}_${System.currentTimeMillis()}.wav")
                segFile.writeBytes(synth.wavBytes)
                updatedSegments += seg.copy(synthesizedWavPath = segFile.absolutePath)
                timedClips += TimedWavClip(startMs = seg.startMs, wavBytes = synth.wavBytes)
            }

            val (alignedWav, _) = DubTimelineMath.alignDubbedClipsToWav(
                clips = timedClips,
                sampleRate = 24000,
                minTotalDurationMs = minTotalDurationMs,
            )
            val (masteredWav, totalDurMs) = StudioAudioProcessor.masterWav(
                rawWavBytes = alignedWav,
                bassGainDb = 1.8f,
                clarityGainDb = 2.4f,
                normalizeVolume = true,
            )
            val outFile = File(workDir, "dubbed_master_${System.currentTimeMillis()}.wav")
            outFile.writeBytes(masteredWav)
            Result.success(Triple(updatedSegments, outFile, totalDurMs))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Dub synthesis failed", e)
            Result.failure(e)
        }
    }

    // ==================== 5. LONG-FORM PROJECTS ====================

    suspend fun synthesizeParagraphBlock(
        block: LongFormParagraphBlock,
        voice: VoiceProfile,
        preferredModel: String = TtsModels.FLASH_LITE,
    ): Result<Pair<File, Long>> = withContext(Dispatchers.IO) {
        try {
            val cleanText = block.text.trim()
            if (cleanText.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Paragraph text cannot be empty."))
            }
            val plan = ScriptTagParser.parseForSynthesis(
                script = cleanText,
                baseVoiceStyle = voice.styleInstruction,
                customStyle = block.emotionStyle.instructionHint,
                speed = 1.0f,
            )
            val synth = ttsService.synthesizeFromPlan(
                plan = plan,
                voice = voice,
                quotaSaverSingleCall = true,
                preferredModel = preferredModel,
            )
            val assembled = StudioAudioProcessor.assembleSingleCallTrack(
                rawWavBytes = synth.wavParts.first(),
                plan = plan,
                sfxEngine = sfxEngine,
            )
            val (mastered, durMs) = StudioAudioProcessor.masterWav(
                rawWavBytes = assembled,
                bassGainDb = 2.0f,
                clarityGainDb = 2.5f,
                normalizeVolume = true,
            )
            val clipFile = File(workDir, "lf_para_${block.id}_${System.currentTimeMillis()}.wav")
            clipFile.writeBytes(mastered)
            Result.success(clipFile to durMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Long-form paragraph synthesis failed", e)
            Result.failure(e)
        }
    }

    suspend fun mergeLongFormParagraphWavs(
        blocks: List<LongFormParagraphBlock>,
    ): Result<Pair<File, Long>> = withContext(Dispatchers.IO) {
        try {
            val sampleRate = 24000
            val outSamples = mutableListOf<Float>()
            blocks.forEachIndexed { idx, block ->
                val path = block.renderedWavPath ?: return@forEachIndexed
                val file = File(path)
                if (!file.exists()) return@forEachIndexed
                val parsed = StudioAudioProcessor.parseWav(file.readBytes())
                var floats = StudioAudioProcessor.downmixToMonoFloats(
                    pcmBytes = parsed.pcmBytes,
                    channels = parsed.channels,
                    bitsPerSample = parsed.bitsPerSample,
                )
                if (parsed.sampleRate != sampleRate && floats.isNotEmpty()) {
                    floats = StudioAudioProcessor.resampleMonoFloats(floats, parsed.sampleRate, sampleRate)
                }
                for (f in floats) outSamples.add(f)

                if (idx < blocks.lastIndex && block.pauseAfterSec > 0.05f) {
                    val silenceLen = (block.pauseAfterSec.coerceIn(0f, 4f) * sampleRate).toInt()
                    repeat(silenceLen) { outSamples.add(0f) }
                }
            }
            if (outSamples.isEmpty()) {
                return@withContext Result.failure(IllegalStateException("No generated paragraph audio clips to merge."))
            }
            val rawWav = StudioAudioProcessor.floatsToWavBytes(outSamples.toFloatArray(), sampleRate)
            val (mastered, durMs) = StudioAudioProcessor.masterWav(
                rawWavBytes = rawWav,
                bassGainDb = 1.6f,
                clarityGainDb = 2.2f,
                normalizeVolume = true,
            )
            val mergedFile = File(workDir, "longform_full_${System.currentTimeMillis()}.wav")
            mergedFile.writeBytes(mastered)
            Result.success(mergedFile to durMs)
        } catch (e: Exception) {
            Log.e(TAG, "Merge long-form failed", e)
            Result.failure(e)
        }
    }

    // ==================== 6. LIVE AI VOICE AGENT ====================

    suspend fun processAgentTurn(
        userAudioFile: File?,
        typedText: String?,
        role: AgentRolePreset,
        customPersonaPrompt: String,
        agentVoice: VoiceProfile,
        history: List<AgentChatMessage>,
        preferredModel: String = TtsModels.FLASH_LITE,
    ): Result<AgentTurnResult> = withContext(Dispatchers.IO) {
        try {
            val personaPrompt = if (role == AgentRolePreset.CUSTOM) {
                customPersonaPrompt.trim().ifBlank { role.systemPersonaPrompt }
            } else {
                role.systemPersonaPrompt
            }

            val recentHistory = history.takeLast(8).joinToString("\n") { msg ->
                val who = if (msg.isUser) "Owner" else "Agent"
                "$who: ${msg.text}"
            }

            var userTranscript = typedText?.trim().orEmpty()
            var replyText = ""
            var llmModelUsed = FLASH_MULTIMODAL_MODEL

            if (userAudioFile != null && userAudioFile.exists() && userAudioFile.length() > 44L) {
                val uploadAudio = prepareCompactAudioForUpload(userAudioFile)

                // 1) Try Groq Whisper + Groq Text FIRST so Gemini quota stays reserved for TTS audio
                val groqSlot = quotaManager.getReadyGroqSlotOrNull()
                var handledByGroq = false
                if (groqSlot != null) {
                    val groqRes = runCatching {
                        val sttText = GroqApiClient.transcribeWithGroqWhisper(groqSlot.apiKey, uploadAudio)
                        quotaManager.recordSuccess(groqSlot.id, sttText.length, false, GroqApiClient.GROQ_WHISPER_MODEL)
                        val (textReply, routedModel) = callSmartTextRouter(
                            systemPrompt = "$personaPrompt Keep replies concise (1-3 natural spoken sentences, no markdown).",
                            userPrompt = "Conversation so far:\n${recentHistory.ifBlank { "(New voice call started)" }}\nCaller: $sttText",
                            expectJson = false,
                        )
                        Triple(sttText, textReply.trim(), "${GroqApiClient.GROQ_WHISPER_MODEL} → $routedModel")
                    }
                    if (groqRes.isSuccess) {
                        val (sttText, textReply, modelLabel) = groqRes.getOrThrow()
                        userTranscript = sttText.ifBlank { "(Voice message)" }
                        replyText = textReply
                        llmModelUsed = modelLabel
                        handledByGroq = replyText.isNotBlank()
                    } else {
                        val err = groqRes.exceptionOrNull()
                        if (err is CancellationException) throw err
                        if (err is Exception) handlePoolError(groqSlot.id, err)
                        Log.w(TAG, "Groq Whisper agent turn failed (${err?.message}), falling back to Gemini Flash Audio")
                    }
                }

                // 2) Fallback: Gemini Flash Audio JSON if Groq is unavailable or failed
                if (!handledByGroq) {
                    val audioAgentPrompt = """
                        $personaPrompt
                        
                        Conversation so far:
                        ${recentHistory.ifBlank { "(New voice call started)" }}
                        
                        Listen to the caller's latest voice message in this audio.
                        1) Transcribe what the caller said concisely in "userTranscript".
                        2) Write your natural, warm, human-friend spoken reply in "reply" (1-3 short natural sentences, no markdown, no robotic phrasing).
                        Return ONLY valid JSON:
                        {"userTranscript": "...", "reply": "..."}
                    """.trimIndent()

                    val (rawJson, modelName) = callGeminiFlashAudioJson(uploadAudio, audioAgentPrompt)
                    llmModelUsed = modelName
                    val obj = JSONObject(stripCodeFence(rawJson))
                    userTranscript = obj.optString("userTranscript", "").trim().ifBlank { "(Voice message)" }
                    replyText = obj.optString("reply", "").trim()
                }
            } else {
                require(userTranscript.isNotBlank()) { "Speak into the microphone or type a message first." }
                val (textReply, routedModel) = callSmartTextRouter(
                    systemPrompt = "$personaPrompt Keep replies concise (1-3 natural spoken sentences, no markdown).",
                    userPrompt = "Conversation so far:\n$recentHistory\nCaller: $userTranscript",
                    expectJson = false,
                )
                replyText = textReply.trim()
                llmModelUsed = routedModel
            }

            if (replyText.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Agent returned an empty response."))
            }

            val synth = ttsService.synthesizeSingle(
                text = replyText,
                voice = agentVoice,
                customStyle = "natural human phone call voice, warm friendly conversational rhythm",
                speed = 1.0f,
                preferredModel = preferredModel,
            )
            val (mastered, durMs) = StudioAudioProcessor.masterWav(
                rawWavBytes = synth.wavBytes,
                bassGainDb = 2.0f,
                clarityGainDb = 2.4f,
                normalizeVolume = true,
            )
            val replyFile = File(workDir, "agent_reply_${System.currentTimeMillis()}.wav")
            replyFile.writeBytes(mastered)

            Result.success(
                AgentTurnResult(
                    userTranscript = userTranscript,
                    replyText = replyText,
                    replyAudioFile = replyFile,
                    durationMs = durMs,
                    modelUsed = "$llmModelUsed + ${synth.modelUsed}",
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Live Agent turn failed", e)
            Result.failure(e)
        }
    }

    // ==================== SHARED MULTIMODAL & SMART ROUTING HELPERS ====================

    private suspend fun prepareCompactAudioForUpload(sourceFile: File): File {
        if (sourceFile.length() <= 6 * 1024 * 1024) return sourceFile
        val wavBytes = AudioDecoderHelper.decodeAudioFileToNormalizedWavBytes(sourceFile, 16000)
            .getOrNull() ?: return sourceFile
        val compactM4a = File(appContext.cacheDir, "compact_upload_${System.currentTimeMillis()}.m4a")
        val encoded = StudioAudioProcessor.encodeWavToM4aFile(wavBytes, compactM4a)
        return if (encoded && compactM4a.exists() && compactM4a.length() > 512L) compactM4a else sourceFile
    }

    private suspend fun extractAudioMediaForAi(uri: Uri, isVideo: Boolean): Pair<File, Long> {
        if (isVideo) {
            val durMs = readMediaDurationMs(uri)
            val extracted = VideoAudioExtractor.extractAudioForWhisper(appContext, uri).getOrThrow()
            return prepareCompactAudioForUpload(extracted) to durMs
        } else {
            val destWav = File(appContext.cacheDir, "scribe_src_${System.currentTimeMillis()}.wav")
            val wavFile = AudioDecoderHelper.decodeAudioUriToNormalizedWav(appContext, uri, destWav, 16000).getOrThrow()
            val durMs = StudioAudioProcessor.computeDurationMs(wavFile).coerceAtLeast(1000L)
            return prepareCompactAudioForUpload(wavFile) to durMs
        }
    }

    private fun readMediaDurationMs(uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            val pfd = appContext.contentResolver.openFileDescriptor(uri, "r") ?: return 10_000L
            pfd.use {
                retriever.setDataSource(it.fileDescriptor)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 10_000L
            }
        } catch (_: Exception) {
            10_000L
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }

    private suspend fun callSmartTextRouter(
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean,
    ): Pair<String, String> {
        var lastError: Exception? = null

        // 1) Groq PRIMARY
        quotaManager.getReadyGroqSlotOrNull()?.let { slot ->
            try {
                val res = withTimeout(18_000L) {
                    GroqApiClient.callGroqChatWithFallback(
                        apiKey = slot.apiKey,
                        systemPrompt = systemPrompt,
                        userPrompt = userPrompt,
                        expectJson = expectJson,
                    )
                }
                val label = "Groq ${res.modelUsed}"
                quotaManager.recordSuccess(slot.id, userPrompt.length, false, label, res.observedDailyLimit)
                return res.content to label
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                handlePoolError(slot.id, e)
            }
        }

        // 2) Gemini Flash fallback
        val readyGemini = quotaManager.getOrderedReadyGeminiSlots()
        for (slot in readyGemini) {
            try {
                val text = if (slot.isFirebaseAppCheck) {
                    val model = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                        modelName = FLASH_MULTIMODAL_MODEL,
                        generationConfig = generationConfig {
                            maxOutputTokens = 2048
                            if (expectJson) responseMimeType = "application/json"
                        },
                        systemInstruction = content { text(systemPrompt) },
                    )
                    withTimeout(22_000L) { model.generateContent(userPrompt).text.orEmpty().trim() }
                } else {
                    withTimeout(22_000L) {
                        GroqApiClient.callGeminiDirectText(
                            apiKey = slot.apiKey,
                            modelName = FLASH_MULTIMODAL_MODEL,
                            systemInstruction = systemPrompt,
                            userPrompt = userPrompt,
                            expectJson = expectJson,
                        )
                    }
                }
                if (text.isNotBlank()) {
                    quotaManager.recordSuccess(slot.id, userPrompt.length, false, FLASH_MULTIMODAL_MODEL)
                    return text to FLASH_MULTIMODAL_MODEL
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                handlePoolError(slot.id, e)
            }
        }
        throw lastError ?: quotaManager.buildAllGeminiExhaustedException()
    }

    private suspend fun callGeminiFlashAudioJson(
        audioFile: File,
        prompt: String,
    ): Pair<String, String> {
        if (audioFile.length() > MAX_INLINE_AUDIO_BYTES) {
            throw IllegalStateException("Audio file exceeds 13 MB Gemini multimodal inline limit.")
        }
        val audioBytes = audioFile.readBytes()
        val mimeType = when (audioFile.extension.lowercase()) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            else -> "audio/mp4"
        }

        val readySlots = quotaManager.getOrderedReadyGeminiSlots()
        if (readySlots.isEmpty()) {
            throw quotaManager.buildAllGeminiExhaustedException()
        }

        var lastError: Throwable? = null
        for (slot in readySlots) {
            if (!slot.isFirebaseAppCheck) {
                try {
                    val raw = withTimeout(45_000L) {
                        executeGeminiRestAudio(slot.apiKey, mimeType, audioBytes, prompt)
                    }
                    quotaManager.recordSuccess(slot.id, raw.length, false, FLASH_MULTIMODAL_MODEL)
                    return raw to FLASH_MULTIMODAL_MODEL
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    handlePoolError(slot.id, e)
                }
            } else {
                try {
                    val model = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                        modelName = FLASH_MULTIMODAL_MODEL,
                        generationConfig = generationConfig {
                            responseMimeType = "application/json"
                            maxOutputTokens = 4096
                        },
                    )
                    val resp = withTimeout(45_000L) {
                        model.generateContent(
                            content {
                                inlineData(audioBytes, mimeType)
                                text(prompt)
                            }
                        )
                    }
                    val txt = resp.text.orEmpty().trim()
                    if (txt.isBlank()) throw IllegalStateException("Empty multimodal response")
                    quotaManager.recordSuccess(slot.id, txt.length, false, FLASH_MULTIMODAL_MODEL)
                    return txt to FLASH_MULTIMODAL_MODEL
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    handlePoolError(slot.id, e)
                }
            }
        }
        throw lastError ?: quotaManager.buildAllGeminiExhaustedException()
    }

    private fun executeGeminiRestAudio(
        apiKey: String,
        mimeType: String,
        audioBytes: ByteArray,
        prompt: String,
    ): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$FLASH_MULTIMODAL_MODEL:generateContent"
        val b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val parts = JSONArray().apply {
            put(
                JSONObject().put(
                    "inlineData",
                    JSONObject().put("mimeType", mimeType).put("data", b64),
                )
            )
            put(JSONObject().put("text", prompt))
        }
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put("role", "user").put("parts", parts)
                ),
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("responseMimeType", "application/json")
                    put("maxOutputTokens", 4096)
                },
            )
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        GroqApiClient.httpClient.newCall(req).execute().use { resp ->
            val rawBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw HttpApiException(
                    resp.code,
                    GroqApiClient.extractApiErrorMessage(rawBody, resp.message),
                )
            }
            val json = JSONObject(rawBody)
            val respParts = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            val sb = StringBuilder()
            if (respParts != null) {
                for (i in 0 until respParts.length()) {
                    sb.append(respParts.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
            val res = sb.toString().trim()
            if (res.isEmpty()) throw IllegalStateException("Gemini REST audio returned empty text.")
            return res
        }
    }

    private fun handlePoolError(slotId: String, e: Throwable) {
        when (e) {
            is HttpApiException -> {
                if (e.isRateLimit429) quotaManager.markRateLimited429(slotId, e.message)
                else if (e.isAuthInvalid) quotaManager.markInvalid(slotId, e.message)
            }
            is QuotaExceededException -> quotaManager.markRateLimited429(slotId, e.message)
            is RequestTimeoutException, is ServerException -> {}
            else -> {
                val msg = e.message.orEmpty().lowercase()
                if ("429" in msg || "quota" in msg || "resource_exhausted" in msg) {
                    quotaManager.markRateLimited429(slotId, e.message)
                }
            }
        }
    }

    private fun stripCodeFence(raw: String): String {
        val t = raw.trim()
        if (t.startsWith("```")) {
            val nl = t.indexOf('\n')
            val end = t.lastIndexOf("```")
            if (nl > 0 && end > nl) {
                return t.substring(nl + 1, end).trim()
            }
        }
        return t
    }
}
