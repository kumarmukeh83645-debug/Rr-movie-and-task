@file:OptIn(PublicPreviewAPI::class)

package com.example.data.remote

import android.util.Log
import com.example.data.model.ScriptTagParser
import com.example.data.model.TtsModels
import com.example.data.model.VoiceProfile
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.MultiSpeakerVoiceConfig
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SpeakerVoiceConfig
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.SpeechMetadata
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

private const val TAG = "GeminiTtsService"
private const val PRIMARY_TIMEOUT_MS = 28_000L
private const val FALLBACK_TIMEOUT_MS = 32_000L

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class TtsSynthesisResult(
    val wavBytes: ByteArray,
    val modelUsed: String,
)

data class TtsPlanSynthesisResult(
    val wavParts: List<ByteArray>,
    val modelUsed: String,
)

class GeminiTtsService(
    private val quotaManager: ApiQuotaAndKeyManager? = null,
) {

    private fun createSingleSpeakerModel(
        modelName: String,
        voice: VoiceProfile,
    ): GenerativeModel {
        val speechConfig = SpeechConfig(
            voice = Voice(voice.prebuiltVoiceName),
            languageCode = voice.languageCode,
        )
        val config = generationConfig {
            responseModalities = listOf(ResponseModality.AUDIO)
            this.speechConfig = speechConfig
        }
        return Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(
                modelName = modelName,
                generationConfig = config,
            )
    }

    private fun createMultiSpeakerModel(
        modelName: String,
        speakerOne: VoiceProfile,
        speakerTwo: VoiceProfile,
    ): GenerativeModel {
        val sharedLanguageCode = if (
            speakerOne.languageCode != null &&
            speakerOne.languageCode == speakerTwo.languageCode
        ) {
            speakerOne.languageCode
        } else {
            null
        }
        val multiConfig = SpeechConfig(
            multiSpeakerVoiceConfig = MultiSpeakerVoiceConfig(
                speakerVoiceConfigs = listOf(
                    SpeakerVoiceConfig(
                        speaker = "Speaker 1",
                        voice = Voice(speakerOne.prebuiltVoiceName),
                    ),
                    SpeakerVoiceConfig(
                        speaker = "Speaker 2",
                        voice = Voice(speakerTwo.prebuiltVoiceName),
                    ),
                )
            ),
            languageCode = sharedLanguageCode,
        )
        val config = generationConfig {
            responseModalities = listOf(ResponseModality.AUDIO)
            this.speechConfig = multiConfig
        }
        return Firebase.ai(backend = GenerativeBackend.googleAI())
            .generativeModel(
                modelName = modelName,
                generationConfig = config,
            )
    }

    suspend fun synthesizeFromPlan(
        plan: com.example.data.model.ParsedSynthesisPlan,
        voice: VoiceProfile,
        quotaSaverSingleCall: Boolean,
        preferredModel: String,
    ): TtsPlanSynthesisResult {
        require(plan.segments.isNotEmpty()) { "Script text cannot be empty." }

        val secondaryModel = if (preferredModel == TtsModels.FLASH_LITE) {
            TtsModels.FLASH_HD
        } else {
            TtsModels.FLASH_LITE
        }

        if (quotaSaverSingleCall || plan.segments.size == 1) {
            // Single-Call Mode: sends every segment with its own SpeechMetadata(style) in ONE TTS API call.
            val promptParts = mutableListOf<Pair<String, String>>()
            val prompt = content {
                plan.segments.forEach { seg ->
                    val spoken = buildString {
                        if (!seg.inlineCuePrefix.isNullOrBlank()) {
                            append(seg.inlineCuePrefix)
                            append(' ')
                        }
                        append(ScriptTagParser.scrubAllTagsForPlainSpeech(seg.cleanText))
                    }.trim()
                    if (spoken.isNotEmpty()) {
                        promptParts += spoken to seg.directorStyle
                        text(
                            text = spoken,
                            speechMetadata = SpeechMetadata(style = seg.directorStyle),
                        )
                    }
                }
            }
            val charCount = plan.fullCleanText.length.coerceAtLeast(1)

            val singleRes = executeAcrossGeminiPool(
                primaryModelName = preferredModel,
                fallbackModelName = secondaryModel,
                charCount = charCount,
                isAudioClipGeneration = true,
                buildFirebaseModel = { modelName -> createSingleSpeakerModel(modelName, voice) },
                firebasePrompt = prompt,
                buildDirectRestPayload = {
                    buildSingleSpeakerRestPayload(
                        styledParts = promptParts,
                        voice = voice,
                    )
                },
            )
            return TtsPlanSynthesisResult(
                wavParts = listOf(singleRes.wavBytes),
                modelUsed = singleRes.modelUsed,
            )
        } else {
            // Multi-Segment Director Mode (Quota Saver OFF)
            val parts = mutableListOf<ByteArray>()
            var lastModel = preferredModel
            val validSegments = plan.segments.mapNotNull { seg ->
                val spoken = buildString {
                    if (!seg.inlineCuePrefix.isNullOrBlank()) {
                        append(seg.inlineCuePrefix)
                        append(' ')
                    }
                    append(ScriptTagParser.scrubAllTagsForPlainSpeech(seg.cleanText))
                }.trim()
                if (spoken.isEmpty()) null else seg to spoken
            }
            validSegments.forEachIndexed { idx, (seg, spoken) ->
                val prompt = content {
                    text(
                        text = spoken,
                        speechMetadata = SpeechMetadata(style = seg.directorStyle),
                    )
                }
                val res = executeAcrossGeminiPool(
                    primaryModelName = preferredModel,
                    fallbackModelName = secondaryModel,
                    charCount = spoken.length,
                    isAudioClipGeneration = idx == validSegments.lastIndex,
                    buildFirebaseModel = { modelName -> createSingleSpeakerModel(modelName, voice) },
                    firebasePrompt = prompt,
                    buildDirectRestPayload = {
                        buildSingleSpeakerRestPayload(
                            styledParts = listOf(spoken to seg.directorStyle),
                            voice = voice,
                        )
                    },
                )
                parts += res.wavBytes
                lastModel = res.modelUsed
            }
            return TtsPlanSynthesisResult(
                wavParts = parts,
                modelUsed = lastModel,
            )
        }
    }

    suspend fun synthesizeSingle(
        text: String,
        voice: VoiceProfile,
        customStyle: String,
        speed: Float,
        preferredModel: String,
    ): TtsSynthesisResult {
        val cleanText = ScriptTagParser.scrubAllTagsForPlainSpeech(text)
        require(cleanText.isNotEmpty()) { "Script text cannot be empty." }

        val paceHint = when {
            speed < 0.85f -> "speaking slowly and deliberately"
            speed > 1.18f -> "speaking briskly and energetically"
            else -> null
        }
        val combinedStyle = listOfNotNull(
            voice.styleInstruction.takeIf { it.isNotBlank() },
            customStyle.trim().takeIf { it.isNotBlank() },
            paceHint,
        ).joinToString(", ")

        val prompt = content {
            text(
                text = cleanText,
                speechMetadata = SpeechMetadata(style = combinedStyle),
            )
        }

        val secondaryModel = if (preferredModel == TtsModels.FLASH_LITE) {
            TtsModels.FLASH_HD
        } else {
            TtsModels.FLASH_LITE
        }

        return executeAcrossGeminiPool(
            primaryModelName = preferredModel,
            fallbackModelName = secondaryModel,
            charCount = cleanText.length,
            isAudioClipGeneration = false,
            buildFirebaseModel = { modelName -> createSingleSpeakerModel(modelName, voice) },
            firebasePrompt = prompt,
            buildDirectRestPayload = {
                buildSingleSpeakerRestPayload(
                    styledParts = listOf(cleanText to combinedStyle),
                    voice = voice,
                )
            },
        )
    }

    suspend fun synthesizeDialogue(
        turns: List<Pair<Int, String>>,
        speakerOne: VoiceProfile,
        speakerTwo: VoiceProfile,
        customStyle: String,
        speed: Float,
        preferredModel: String,
    ): TtsSynthesisResult {
        val validTurns = turns.mapNotNull { (idx, line) ->
            val trimmed = ScriptTagParser.scrubAllTagsForPlainSpeech(line)
            if (trimmed.isEmpty()) null else idx to trimmed
        }
        require(validTurns.isNotEmpty()) { "Dialogue requires at least one spoken line." }

        val paceHint = when {
            speed < 0.85f -> "speaking slowly"
            speed > 1.18f -> "speaking briskly"
            else -> null
        }

        val prompt = content {
            validTurns.forEach { (speakerIdx, lineText) ->
                val isFirst = speakerIdx == 1
                val voice = if (isFirst) speakerOne else speakerTwo
                val speakerLabel = if (isFirst) "Speaker 1" else "Speaker 2"
                val turnStyle = listOfNotNull(
                    voice.styleInstruction.takeIf { it.isNotBlank() },
                    customStyle.trim().takeIf { it.isNotBlank() },
                    paceHint,
                ).joinToString(", ")

                text(
                    text = lineText,
                    speechMetadata = SpeechMetadata(
                        speaker = speakerLabel,
                        style = turnStyle,
                    ),
                )
            }
        }

        val secondaryModel = if (preferredModel == TtsModels.FLASH_LITE) {
            TtsModels.FLASH_HD
        } else {
            TtsModels.FLASH_LITE
        }

        val totalChars = validTurns.sumOf { it.second.length }.coerceAtLeast(1)

        return executeAcrossGeminiPool(
            primaryModelName = preferredModel,
            fallbackModelName = secondaryModel,
            charCount = totalChars,
            isAudioClipGeneration = true,
            buildFirebaseModel = { modelName -> createMultiSpeakerModel(modelName, speakerOne, speakerTwo) },
            firebasePrompt = prompt,
            buildDirectRestPayload = {
                buildMultiSpeakerRestPayload(
                    turns = validTurns,
                    speakerOne = speakerOne,
                    speakerTwo = speakerTwo,
                    customStyle = customStyle,
                    paceHint = paceHint,
                )
            },
        )
    }

    private suspend fun executeAcrossGeminiPool(
        primaryModelName: String,
        fallbackModelName: String,
        charCount: Int,
        isAudioClipGeneration: Boolean,
        buildFirebaseModel: (String) -> GenerativeModel,
        firebasePrompt: Content,
        buildDirectRestPayload: () -> JSONObject,
    ): TtsSynthesisResult {
        val manager = quotaManager
        if (manager == null) {
            return executeFirebaseWithFlashFailover(
                primaryModelName = primaryModelName,
                fallbackModelName = fallbackModelName,
                buildModel = buildFirebaseModel,
                prompt = firebasePrompt,
            )
        }

        val readySlots = manager.getOrderedReadyGeminiSlots()
        if (readySlots.isEmpty()) {
            throw manager.buildAllGeminiExhaustedException()
        }

        var lastError: Exception? = null
        for (slot in readySlots) {
            try {
                val res = if (slot.isFirebaseAppCheck) {
                    executeFirebaseWithFlashFailover(
                        primaryModelName = primaryModelName,
                        fallbackModelName = fallbackModelName,
                        buildModel = buildFirebaseModel,
                        prompt = firebasePrompt,
                    )
                } else {
                    executeRestWithFlashFailover(
                        apiKey = slot.apiKey,
                        primaryModelName = primaryModelName,
                        fallbackModelName = fallbackModelName,
                        payload = buildDirectRestPayload(),
                    )
                }

                manager.recordSuccess(
                    slotId = slot.id,
                    charsProcessed = charCount,
                    isAudioClipGeneration = isAudioClipGeneration,
                    modelUsed = res.modelUsed,
                )
                return res
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                when {
                    isRateLimit429Exception(e) -> {
                        manager.markRateLimited429(slot.id, e.localizedMessage)
                        Log.w(TAG, "Gemini TTS slot ${slot.secretName} hit 429 -> 60s cooldown, failing over")
                    }
                    isAuthInvalidException(e) -> {
                        manager.markInvalid(slot.id, e.localizedMessage)
                        Log.w(TAG, "Gemini TTS slot ${slot.secretName} invalid key, failing over")
                    }
                    isTransientAiFailure(e) -> {
                        Log.w(TAG, "Gemini TTS slot ${slot.secretName} transient failure, trying next slot", e)
                    }
                    else -> throw e
                }
            }
        }

        val allExhaustedNow = manager.getOrderedReadyGeminiSlots().isEmpty()
        if (allExhaustedNow) {
            throw manager.buildAllGeminiExhaustedException()
        }
        throw lastError ?: manager.buildAllGeminiExhaustedException()
    }

    private suspend fun executeRestWithFlashFailover(
        apiKey: String,
        primaryModelName: String,
        fallbackModelName: String,
        payload: JSONObject,
    ): TtsSynthesisResult {
        try {
            val wav = withTimeout(PRIMARY_TIMEOUT_MS) {
                GroqApiClient.callGeminiDirectTts(
                    apiKey = apiKey,
                    modelName = primaryModelName,
                    requestPayload = payload,
                )
            }
            return TtsSynthesisResult(wavBytes = wav, modelUsed = primaryModelName)
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "REST TTS $primaryModelName timed out; trying $fallbackModelName", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isRateLimit429Exception(e) || isAuthInvalidException(e) || !isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "REST TTS $primaryModelName hit transient error; trying $fallbackModelName", e)
        }

        val fallbackWav = withTimeout(FALLBACK_TIMEOUT_MS) {
            GroqApiClient.callGeminiDirectTts(
                apiKey = apiKey,
                modelName = fallbackModelName,
                requestPayload = payload,
            )
        }
        return TtsSynthesisResult(wavBytes = fallbackWav, modelUsed = fallbackModelName)
    }

    private suspend fun executeFirebaseWithFlashFailover(
        primaryModelName: String,
        fallbackModelName: String,
        buildModel: (String) -> GenerativeModel,
        prompt: Content,
    ): TtsSynthesisResult {
        try {
            val wav = withTimeout(PRIMARY_TIMEOUT_MS) {
                callModelAndExtractWav(buildModel(primaryModelName), prompt)
            }
            return TtsSynthesisResult(wavBytes = wav, modelUsed = primaryModelName)
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary TTS model $primaryModelName timed out; failing over to $fallbackModelName", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isRateLimit429Exception(e) || !isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary TTS model $primaryModelName hit transient error; failing over to $fallbackModelName", e)
        }

        val fallbackWav = withTimeout(FALLBACK_TIMEOUT_MS) {
            callModelAndExtractWav(buildModel(fallbackModelName), prompt)
        }
        return TtsSynthesisResult(wavBytes = fallbackWav, modelUsed = fallbackModelName)
    }

    private suspend fun callModelAndExtractWav(
        model: GenerativeModel,
        prompt: Content,
    ): ByteArray {
        val response = model.generateContent(prompt)
        val audioParts = response.candidates
            .firstOrNull()
            ?.content
            ?.parts
            ?.filterIsInstance<InlineDataPart>()
            .orEmpty()

        if (audioParts.isEmpty()) {
            throw IllegalStateException("TTS model returned no audio output.")
        }

        val validChunks = audioParts.mapNotNull { part ->
            if (part.inlineData.isEmpty()) null else (part.inlineData to part.mimeType)
        }
        if (validChunks.isEmpty()) {
            throw IllegalStateException("TTS audio payload was empty.")
        }

        return GroqApiClient.decodeGeminiAudioChunksToWav(validChunks)
    }

    internal fun buildSingleSpeakerRestPayload(
        styledParts: List<Pair<String, String>>,
        voice: VoiceProfile,
    ): JSONObject {
        val speechConfig = JSONObject().apply {
            put(
                "voiceConfig",
                JSONObject().put(
                    "prebuiltVoiceConfig",
                    JSONObject().put("voiceName", voice.prebuiltVoiceName),
                ),
            )
            if (!voice.languageCode.isNullOrBlank()) {
                put("languageCode", voice.languageCode)
            }
        }
        val partsArray = JSONArray().apply {
            styledParts.forEach { (partText, partStyle) ->
                if (partText.isNotBlank()) {
                    put(
                        JSONObject().apply {
                            put("text", partText)
                            if (partStyle.isNotBlank()) {
                                put("speechMetadata", JSONObject().put("style", partStyle))
                            }
                        }
                    )
                }
            }
        }
        return JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", partsArray),
                ),
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", speechConfig),
            )
        }
    }

    internal fun buildMultiSpeakerRestPayload(
        turns: List<Pair<Int, String>>,
        speakerOne: VoiceProfile,
        speakerTwo: VoiceProfile,
        customStyle: String,
        paceHint: String?,
    ): JSONObject {
        val partsArray = JSONArray().apply {
            turns.forEach { (speakerIdx, lineText) ->
                val isFirst = speakerIdx == 1
                val voice = if (isFirst) speakerOne else speakerTwo
                val speakerLabel = if (isFirst) "Speaker 1" else "Speaker 2"
                val turnStyle = listOfNotNull(
                    voice.styleInstruction.takeIf { it.isNotBlank() },
                    customStyle.trim().takeIf { it.isNotBlank() },
                    paceHint,
                ).joinToString(", ")

                put(
                    JSONObject().apply {
                        put("text", lineText)
                        put(
                            "speechMetadata",
                            JSONObject().apply {
                                put("speaker", speakerLabel)
                                if (turnStyle.isNotBlank()) {
                                    put("style", turnStyle)
                                }
                            },
                        )
                    }
                )
            }
        }

        val speakerConfigs = JSONArray().apply {
            put(
                JSONObject()
                    .put("speaker", "Speaker 1")
                    .put(
                        "voiceConfig",
                        JSONObject().put(
                            "prebuiltVoiceConfig",
                            JSONObject().put("voiceName", speakerOne.prebuiltVoiceName),
                        ),
                    ),
            )
            put(
                JSONObject()
                    .put("speaker", "Speaker 2")
                    .put(
                        "voiceConfig",
                        JSONObject().put(
                            "prebuiltVoiceConfig",
                            JSONObject().put("voiceName", speakerTwo.prebuiltVoiceName),
                        ),
                    ),
            )
        }

        val speechConfig = JSONObject().apply {
            put(
                "multiSpeakerVoiceConfig",
                JSONObject().put("speakerVoiceConfigs", speakerConfigs),
            )
            if (speakerOne.languageCode != null && speakerOne.languageCode == speakerTwo.languageCode) {
                put("languageCode", speakerOne.languageCode)
            }
        }

        return JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", partsArray),
                ),
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", speechConfig),
            )
        }
    }

    private fun isRateLimit429Exception(e: Exception): Boolean {
        if (e is HttpApiException) return e.isRateLimit429
        if (e is QuotaExceededException) return true
        val msg = e.message.orEmpty().lowercase()
        return "429" in msg || "quota" in msg || "rate limit" in msg ||
            "resource_exhausted" in msg || "resource exhausted" in msg || "too many requests" in msg
    }

    private fun isAuthInvalidException(e: Exception): Boolean {
        if (e is HttpApiException) return e.isAuthInvalid
        val msg = e.message.orEmpty().lowercase()
        return "api key not valid" in msg || "invalid api key" in msg ||
            "401" in msg || ("403" in msg && "app check" !in msg)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is HttpApiException) return e.isTransientServer
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_REGEX.containsMatchIn(message) ||
                TRANSIENT_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }
}
