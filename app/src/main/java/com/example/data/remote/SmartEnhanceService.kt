package com.example.data.remote

import android.util.Log
import com.example.data.model.EnhanceIntensity
import com.example.data.model.ScriptTagParser
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "SmartEnhanceService"
private const val ENHANCE_PRIMARY_TIMEOUT_MS = 20_000L
private const val ENHANCE_FALLBACK_TIMEOUT_MS = 28_000L

private val ENHANCE_TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val ENHANCE_NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val ENHANCE_TRANSIENT_PHRASES = listOf(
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

data class SmartEnhanceResult(
    val enhancedScript: String,
    val detectedMood: String,
    val modelUsed: String,
)

data class TextTransformResult(
    val text: String,
    val modelUsed: String,
)

class SmartEnhanceService(
    private val quotaManager: ApiQuotaAndKeyManager? = null,
) {

    private val enhanceSchema = Schema.obj(
        properties = mapOf(
            "detectedMood" to Schema.enumeration(
                values = listOf("serious", "informative", "motivational", "storytelling", "comedy", "casual"),
                description = "Primary context/mood of the entire script",
            ),
            "enhancedScript" to Schema.string(
                description = "Exact original words preserved verbatim with only context-appropriate inline bracket tags inserted.",
            ),
        ),
    )

    private val enhanceDirectorSystemPrompt = """
        You are a strict, context-aware voice director for an Indian & Global TTS studio.
        Before inserting ANY tag, analyze the true mood of the entire script (serious, informative, motivational, storytelling, comedy, or casual).

        MANDATORY RULES:
        1. NEVER change, translate, rewrite, correct spelling, or remove ANY original Haryanvi, Hindi, Hinglish, Punjabi, or English word from the script. Keep every spoken word verbatim.
        2. NEVER force tags onto ordinary or neutral lines. Leave normal sentences untagged so delivery sounds natural.
        3. ONLY use [laugh] if the line is genuinely a joke, witty punchline, or playful comedy. NEVER add [laugh] to serious, informative, motivational, news, or emotional lines.
        4. ONLY use [excited] on genuine celebration, victory, fitness motivation, or thrilling announcement lines.
        5. ONLY use [pause 0.7s], [pause 1.5s], or [pause 2.5s] strictly right before a suspense reveal, punchline setup, or major topic shift.
        6. Allowed emotion/tone tags ONLY: [excited], [laugh], [slow], [serious], [angry], [whisper].
        7. Allowed pause tags ONLY: [pause 0.7s], [pause 1.5s], [pause 2.5s].
        8. Allowed sound effect tags ONLY when Sound Effects are enabled: [sfx: whoosh], [sfx: pop], [sfx: bass drop], [sfx: heartbeat], [sfx: drumroll], [sfx: alert beep], [sfx: countdown], [sfx: applause], [sfx: rain], [sfx: crowd].
        9. If Sound Effects are disabled, output ZERO [sfx: ...] tags.
        10. If Sound Effects are enabled, place only 1 to 3 tasteful SFX tags at genuine transitions/peaks in a short script.
        11. Output valid JSON ONLY with keys "detectedMood" and "enhancedScript".
    """.trimIndent()

    private val haryanviTouchDirectorSystemPrompt = """
        You are an authentic Rohtak–Sonipat–Deswali Haryanvi voice script writer & context-aware voice director.
        Before editing or inserting tags, analyze the true mood of the entire script (serious, informative, motivational, storytelling, comedy, or casual).

        MANDATORY RULES:
        1. Convert plain Hindi/Hinglish sentences into natural, authentic theth Haryanvi spoken phrasing (Rohtak–Sonipat–Deswali style: natural words like के हाल सै, रै, भाई, घणा, बढ़िया, म्हारा, थारा, कसूता, लाडले, ताऊ, चालैगा, कोनी, लागै सै) while preserving 100% of the original meaning, facts, names, and script language script (keep Devanagari if input is Devanagari; keep Roman Hinglish if input is Roman).
        2. NEVER force fake comedy or over-the-top caricatures into serious, informative, motivational, or emotional scripts—adapt the Haryanvi tone respectfully to match the real mood.
        3. ONLY use [laugh] if the line is genuinely a joke or witty punchline. NEVER add [laugh] to serious, informative, motivational, news, or emotional lines.
        4. ONLY use [excited] on genuine celebration, victory, fitness motivation, or thrilling announcements.
        5. ONLY use [pause 0.7s], [pause 1.5s], or [pause 2.5s] strictly before a reveal, punchline setup, or major topic shift.
        6. Allowed emotion/tone tags ONLY: [excited], [laugh], [slow], [serious], [angry], [whisper].
        7. Allowed pause tags ONLY: [pause 0.7s], [pause 1.5s], [pause 2.5s].
        8. Allowed sound effect tags ONLY when Sound Effects are enabled: [sfx: whoosh], [sfx: pop], [sfx: bass drop], [sfx: heartbeat], [sfx: drumroll], [sfx: alert beep], [sfx: countdown], [sfx: applause], [sfx: rain], [sfx: crowd].
        9. If Sound Effects are disabled, output ZERO [sfx: ...] tags.
        10. Output valid JSON ONLY with keys "detectedMood" and "enhancedScript".
    """.trimIndent()

    private fun buildSystemInstruction() = content {
        text(enhanceDirectorSystemPrompt)
    }

    private fun createConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = enhanceSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = createConfig(ThinkingLevel.MINIMAL),
            systemInstruction = buildSystemInstruction(),
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = createConfig(ThinkingLevel.LOW),
            systemInstruction = buildSystemInstruction(),
        )
    }

    suspend fun enhanceScript(
        rawScript: String,
        intensity: EnhanceIntensity,
        addSoundEffects: Boolean,
        selectedLanguageHint: String,
        pureHaryanviTouch: Boolean = false,
    ): Result<SmartEnhanceResult> {
        val cleanInput = ScriptTagParser.scrubAllTagsForPlainSpeech(rawScript)
        if (cleanInput.isBlank()) {
            return Result.failure(IllegalArgumentException("Please write some script text first."))
        }

        val activeSystemPrompt = if (pureHaryanviTouch) {
            haryanviTouchDirectorSystemPrompt
        } else {
            enhanceDirectorSystemPrompt
        }

        val userPrompt = """
            Target voice language/dialect: ${if (pureHaryanviTouch) "Pure Theth Haryanvi (Rohtak–Sonipat–Deswali)" else selectedLanguageHint}
            Enhancement intensity: ${intensity.promptGuidance}
            Pure Haryanvi Touch mode: ${if (pureHaryanviTouch) "ENABLED (naturally rewrite plain Hindi into authentic theth Haryanvi phrasing keeping the exact meaning)" else "OFF (keep every original word 100% verbatim)"}
            Sound Effects enabled: ${if (addSoundEffects) "YES (add 1 to 3 fitting [sfx: ...] tags max)" else "NO (0 sfx tags)"}

            Original script:
            $cleanInput
        """.trimIndent()

        return try {
            val (rawJson, modelUsed) = executeTextWithSmartRouting(
                systemPrompt = activeSystemPrompt,
                userPrompt = userPrompt,
                expectJson = true,
                charsCount = cleanInput.length,
                firebaseSchema = if (pureHaryanviTouch) null else enhanceSchema,
            )

            if (rawJson.isBlank()) {
                return Result.failure(IllegalStateException("Smart Enhance returned an empty response."))
            }

            val cleanedJson = stripMarkdownJsonFence(rawJson)
            val json = JSONObject(cleanedJson)
            val mood = json.optString("detectedMood", "casual").ifBlank { "casual" }
            val rawEnhanced = json.optString("enhancedScript", cleanInput).ifBlank { cleanInput }

            val sanitized = ScriptTagParser.sanitizeAiEnhancedScript(
                aiScript = rawEnhanced,
                detectedMood = mood,
                allowSoundEffects = addSoundEffects,
                intensity = intensity,
            )

            Result.success(
                SmartEnhanceResult(
                    enhancedScript = sanitized,
                    detectedMood = mood.replaceFirstChar { it.uppercase() },
                    modelUsed = modelUsed,
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Smart Enhance timed out", e)
            Result.failure(IllegalStateException("Smart Enhance timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Smart Enhance failed", e)
            Result.failure(e)
        }
    }

    suspend fun translateScript(
        script: String,
        targetLanguage: String,
    ): Result<TextTransformResult> {
        val trimmed = script.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Please write some script text first."))
        }

        val systemPrompt = """
            You are a natural bilingual translator for an Indian voiceover studio.
            Translate or adapt the user's script into authentic, conversational $targetLanguage.
            Rules:
            - Keep any existing square-bracket tags like [excited], [laugh], [pause 0.7s], [sfx: whoosh] intact at matching spots.
            - Use natural spoken phrasing (Haryanvi uses natural Devanagari/Hinglish desi flow; Hindi uses natural spoken Hindi; Hinglish uses casual Roman script; English uses clear conversational English).
            - Output ONLY the translated script text with zero commentary or quotes.
        """.trimIndent()

        return try {
            val (translated, modelUsed) = executeTextWithSmartRouting(
                systemPrompt = systemPrompt,
                userPrompt = trimmed,
                expectJson = false,
                charsCount = trimmed.length,
                firebaseSchema = null,
            )
            Result.success(TextTransformResult(text = translated.trim(), modelUsed = modelUsed))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Translate failed", e)
            Result.failure(e)
        }
    }

    suspend fun generateLiveAgentText(
        userPromptInput: String,
        preferredLanguage: String,
    ): Result<TextTransformResult> {
        val clean = userPromptInput.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter a prompt or question first."))
        }

        val systemPrompt = """
            You are a friendly, smart young Indian friend (18-25 age vibe) writing a crisp spoken response in $preferredLanguage (natural Hindi/Hinglish/English).
            Rules:
            - Speak naturally and casually like a real phone call friend — warm, direct, confident, no robotic narrator tone.
            - NEVER start mechanically with "हाँ भाई", "बिल्कुल भाई", or "अच्छा भाई" unless it genuinely fits.
            - Keep simple answers concise and complex answers cleanly structured for spoken voiceover (no markdown bullets or asterisks).
            - Output ONLY the spoken script text.
        """.trimIndent()

        return try {
            val (reply, modelUsed) = executeTextWithSmartRouting(
                systemPrompt = systemPrompt,
                userPrompt = clean,
                expectJson = false,
                charsCount = clean.length,
                firebaseSchema = null,
            )
            Result.success(TextTransformResult(text = reply.trim(), modelUsed = modelUsed))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Live agent text failed", e)
            Result.failure(e)
        }
    }

    suspend fun testKeySlot(slot: ConfiguredKeySlot): Result<String> {
        if (!slot.isConfigured) {
            return Result.failure(IllegalStateException("${slot.secretName} is not set in Server Secrets."))
        }
        return try {
            val summary = when (slot.provider) {
                ApiProviderType.GROQ -> {
                    val res = withTimeout(15_000L) {
                        GroqApiClient.callGroqChat(
                            apiKey = slot.apiKey,
                            model = GroqApiClient.GROQ_TEXT_MODEL,
                            systemPrompt = "Reply with OK.",
                            userPrompt = "OK",
                            expectJson = false,
                            maxTokens = 8,
                        )
                    }
                    "Groq Ready (${res.modelUsed})"
                }

                ApiProviderType.GEMINI -> {
                    if (slot.isFirebaseAppCheck) {
                        val pingModel = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                            modelName = "gemini-3.5-flash-lite",
                            generationConfig = generationConfig { maxOutputTokens = 8 },
                        )
                        val response = withTimeout(18_000L) {
                            pingModel.generateContent("Reply with OK.")
                        }
                        val txt = response.text?.trim().orEmpty()
                        if (txt.isEmpty()) throw IllegalStateException("Empty test response")
                        "App Check Ready (gemini-3.5-flash-lite)"
                    } else {
                        withTimeout(15_000L) {
                            GroqApiClient.callGeminiDirectText(
                                apiKey = slot.apiKey,
                                modelName = "gemini-3.5-flash-lite",
                                systemInstruction = "Reply with OK.",
                                userPrompt = "OK",
                                expectJson = false,
                                maxOutputTokens = 8,
                            )
                        }
                        "Key Ready (gemini-3.5-flash-lite)"
                    }
                }

                ApiProviderType.HUGGING_FACE -> {
                    val userName = withTimeout(15_000L) {
                        HuggingFaceGradioClient.verifyHfToken(slot.apiKey)
                    }
                    "Hugging Face Ready (@$userName)"
                }
            }
            quotaManager?.markTestPassed(slot.id, summary)
            Result.success(summary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val is429 = isRateLimit429Exception(e)
            val isAuth = isAuthErrorException(e)
            val msg = e.localizedMessage ?: "Test failed"
            quotaManager?.markTestFailed(slot.id, isRateLimit429 = is429, isAuthError = isAuth, summary = msg)
            Result.failure(e)
        }
    }

    /**
     * Smart quota router for all text tasks (Enhance, Pure Haryanvi Touch, Translate, Live Agent):
     * 1. Try Groq FIRST (llama-3.3-70b-versatile with llama-3.1-8b-instant fallback) to preserve 100% Gemini free quota for Audio TTS.
     * 2. Fall back to Gemini Flash-Lite slots ONLY if Groq is unavailable or disabled.
     */
    private suspend fun executeTextWithSmartRouting(
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean,
        charsCount: Int,
        firebaseSchema: Schema?,
    ): Pair<String, String> {
        val manager = quotaManager
        var lastError: Exception? = null

        // 1) Try Groq PRIMARY if enabled & ready
        val groqSlot = manager?.getReadyGroqSlotOrNull()
        if (groqSlot != null) {
            try {
                val res = withTimeout(ENHANCE_PRIMARY_TIMEOUT_MS) {
                    GroqApiClient.callGroqChatWithFallback(
                        apiKey = groqSlot.apiKey,
                        systemPrompt = systemPrompt,
                        userPrompt = userPrompt,
                        expectJson = expectJson,
                    )
                }
                val label = "Groq ${res.modelUsed}"
                manager.recordSuccess(
                    slotId = groqSlot.id,
                    charsProcessed = charsCount,
                    isAudioClipGeneration = false,
                    modelUsed = label,
                    observedDailyLimit = res.observedDailyLimit,
                )
                return res.content to label
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                handleProviderError(manager, groqSlot.id, e)
                Log.w(TAG, "Groq primary failed (${e.message}), failing over to Gemini", e)
            }
        }

        // 2) Fall back to Gemini Flash-Lite slots
        if (manager == null) {
            return executeWithFirebaseFallback(systemPrompt, userPrompt, expectJson, firebaseSchema)
        }

        val readyGeminiSlots = manager.getOrderedReadyGeminiSlots()
        if (readyGeminiSlots.isEmpty()) {
            throw lastError ?: manager.buildAllGeminiExhaustedException()
        }

        for (slot in readyGeminiSlots) {
            try {
                val textResult = if (slot.isFirebaseAppCheck) {
                    executeWithFirebaseFallback(systemPrompt, userPrompt, expectJson, firebaseSchema)
                } else {
                    val text = withTimeout(ENHANCE_PRIMARY_TIMEOUT_MS) {
                        GroqApiClient.callGeminiDirectText(
                            apiKey = slot.apiKey,
                            modelName = "gemini-3.5-flash-lite",
                            systemInstruction = systemPrompt,
                            userPrompt = userPrompt,
                            expectJson = expectJson,
                        )
                    }
                    text to "gemini-3.5-flash-lite"
                }
                manager.recordSuccess(
                    slotId = slot.id,
                    charsProcessed = charsCount,
                    isAudioClipGeneration = false,
                    modelUsed = textResult.second,
                )
                return textResult
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                lastError = e
                Log.w(TAG, "Gemini text timed out on slot ${slot.secretName}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                handleProviderError(manager, slot.id, e)
                if (!isRateLimit429Exception(e) && !isAuthErrorException(e) && !isTransientAiFailure(e)) {
                    throw e
                }
                Log.w(TAG, "Gemini slot ${slot.secretName} failed (${e.message}), rotating to next slot")
            }
        }

        throw lastError ?: manager.buildAllGeminiExhaustedException()
    }

    private suspend fun executeWithFirebaseFallback(
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean,
        firebaseSchema: Schema?,
    ): Pair<String, String> {
        val runBlock: suspend (GenerativeModel) -> String = { model ->
            val buffer = StringBuilder()
            model.generateContentStream(userPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        val primary: GenerativeModel
        val fallback: GenerativeModel
        if (expectJson && firebaseSchema != null) {
            primary = primaryModel
            fallback = fallbackModel
        } else {
            val plainConfig = generationConfig {
                maxOutputTokens = 2048
                thinkingConfig = thinkingConfig { thinkingLevel = ThinkingLevel.MINIMAL }
            }
            primary = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                modelName = "gemini-3.5-flash-lite",
                generationConfig = plainConfig,
                systemInstruction = content { text(systemPrompt) },
            )
            fallback = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                modelName = "gemini-4-hydrogen",
                generationConfig = plainConfig,
                systemInstruction = content { text(systemPrompt) },
            )
        }

        try {
            val res = withTimeout(ENHANCE_PRIMARY_TIMEOUT_MS) { runBlock(primary) }
            return res to "gemini-3.5-flash-lite"
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary flash-lite timed out; falling back to gemini-4-hydrogen", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e) || isRateLimit429Exception(e)) throw e
            Log.w(TAG, "Primary flash-lite hit transient error; falling back to gemini-4-hydrogen", e)
        }

        val fallbackRes = withTimeout(ENHANCE_FALLBACK_TIMEOUT_MS) { runBlock(fallback) }
        return fallbackRes to "gemini-4-hydrogen"
    }

    private fun handleProviderError(manager: ApiQuotaAndKeyManager, slotId: String, e: Exception) {
        when {
            isRateLimit429Exception(e) -> manager.markRateLimited429(slotId, e.localizedMessage)
            isAuthErrorException(e) -> manager.markInvalid(slotId, e.localizedMessage)
        }
    }

    private fun isRateLimit429Exception(e: Exception): Boolean {
        if (e is HttpApiException) return e.isRateLimit429
        if (e is QuotaExceededException) return true
        val msg = e.message.orEmpty().lowercase()
        return "429" in msg || "quota" in msg || "rate limit" in msg ||
            "resource_exhausted" in msg || "resource exhausted" in msg || "too many requests" in msg
    }

    private fun isAuthErrorException(e: Exception): Boolean {
        if (e is HttpApiException) return e.isAuthInvalid
        val msg = e.message.orEmpty().lowercase()
        return "api key not valid" in msg || "invalid api key" in msg ||
            "401" in msg || ("403" in msg && "app check" !in msg)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is HttpApiException) return e.isTransientServer
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || ENHANCE_NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return ENHANCE_TRANSIENT_HTTP_REGEX.containsMatchIn(msg) ||
                ENHANCE_TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private fun stripMarkdownJsonFence(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("```")) {
            val firstNewline = trimmed.indexOf('\n')
            val lastFence = trimmed.lastIndexOf("```")
            if (firstNewline > 0 && lastFence > firstNewline) {
                return trimmed.substring(firstNewline + 1, lastFence).trim()
            }
        }
        return trimmed
    }
}
