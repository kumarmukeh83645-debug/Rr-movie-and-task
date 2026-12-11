package com.example.video

import android.util.Base64
import android.util.Log
import com.example.data.remote.ApiProviderType
import com.example.data.remote.ApiQuotaAndKeyManager
import com.example.data.remote.GroqApiClient
import com.example.data.remote.HttpApiException
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val TAG = "GeminiFlashCaptions"
private const val CAPTION_MODEL = "gemini-3.5-flash-lite"
private const val MAX_INLINE_AUDIO_BYTES = 14 * 1024 * 1024

class GeminiFlashCaptionService(
    private val quotaManager: ApiQuotaAndKeyManager,
) {

    suspend fun transcribeAudioTimed(
        audioFile: File,
        languageMode: CaptionLanguageMode,
        durationMs: Long,
    ): GroqApiClient.TimedTranscriptResult {
        if (!audioFile.exists() || audioFile.length() <= 0L) {
            throw IllegalStateException("No audio track found to transcribe.")
        }
        if (audioFile.length() > MAX_INLINE_AUDIO_BYTES) {
            throw IllegalStateException("Video audio exceeds Gemini Flash inline limit (14 MB). Trim video or add GROQ_API_KEY.")
        }

        val audioBytes = audioFile.readBytes()
        val mimeType = when (audioFile.extension.lowercase()) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "mp4", "m4a" -> "audio/mp4"
            else -> "audio/mp4"
        }

        val promptText = buildString {
            appendLine("You are an accurate video subtitle transcriber.")
            appendLine("Instruction: ${languageMode.geminiInstruction}")
            appendLine("Total duration of audio is approximately ${durationMs.coerceAtLeast(1000L)} ms.")
            appendLine("Return ONLY a valid JSON object with keys:")
            appendLine("{\"fullText\": \"complete transcript\", \"lines\": [{\"startMs\": 0, \"endMs\": 2400, \"text\": \"short phrase\"}]}")
            appendLine("Keep each line 3 to 10 words, cleanly synchronized with exact spoken millisecond timestamps.")
        }

        val readySlots = quotaManager.getOrderedReadyGeminiSlots()
        var lastError: Throwable? = null

        for (slot in readySlots) {
            if (!slot.isFirebaseAppCheck) {
                try {
                    val rawJson = callGeminiRestAudio(
                        apiKey = slot.apiKey,
                        mimeType = mimeType,
                        audioBytes = audioBytes,
                        prompt = promptText,
                    )
                    val parsed = parseGeminiTimedJson(rawJson, durationMs)
                    quotaManager.recordSuccess(
                        slotId = slot.id,
                        charsProcessed = parsed.fullText.length,
                        isAudioClipGeneration = false,
                        modelUsed = CAPTION_MODEL,
                    )
                    return parsed
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpApiException) {
                    lastError = e
                    if (e.isRateLimit429) {
                        quotaManager.markRateLimited429(slot.id, e.message)
                    } else if (e.isAuthInvalid) {
                        quotaManager.markInvalid(slot.id, e.message)
                    } else {
                        Log.w(TAG, "Gemini REST audio caption failed on ${slot.secretName}: ${e.message}")
                    }
                } catch (e: Exception) {
                    lastError = e
                    Log.w(TAG, "Gemini REST audio caption error on ${slot.secretName}", e)
                }
            } else {
                // Firebase AI Logic SDK slot
                try {
                    val model = Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                        modelName = CAPTION_MODEL,
                        generationConfig = generationConfig {
                            responseMimeType = "application/json"
                            maxOutputTokens = 4096
                        },
                    )
                    val inputContent = content {
                        inlineData(audioBytes, mimeType)
                        text(promptText)
                    }
                    val response = withTimeout(45_000L) { model.generateContent(inputContent) }
                    val rawText = response.text.orEmpty().trim()
                    val parsed = parseGeminiTimedJson(rawText, durationMs)
                    quotaManager.recordSuccess(
                        slotId = slot.id,
                        charsProcessed = parsed.fullText.length,
                        isAudioClipGeneration = false,
                        modelUsed = CAPTION_MODEL,
                    )
                    return parsed
                } catch (e: CancellationException) {
                    throw e
                } catch (e: QuotaExceededException) {
                    lastError = e
                    quotaManager.markRateLimited429(slot.id, e.message)
                } catch (e: ServerException) {
                    lastError = e
                } catch (e: RequestTimeoutException) {
                    lastError = e
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }

        throw (lastError ?: quotaManager.buildAllGeminiExhaustedException())
    }

    private fun callGeminiRestAudio(
        apiKey: String,
        mimeType: String,
        audioBytes: ByteArray,
        prompt: String,
    ): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$CAPTION_MODEL:generateContent"
        val b64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val parts = JSONArray().apply {
            put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", mimeType)
                        .put("data", b64),
                ),
            )
            put(JSONObject().put("text", prompt))
        }
        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts),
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

        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        GroqApiClient.httpClient.newCall(request).execute().use { resp ->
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
            return sb.toString().trim()
        }
    }

    companion object {
        internal fun parseGeminiTimedJson(rawText: String, durationMs: Long): GroqApiClient.TimedTranscriptResult {
            val cleaned = rawText
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val obj = JSONObject(cleaned)
            val fullText = obj.optString("fullText", "").trim()
            val linesArr = obj.optJSONArray("lines")
            val lines = mutableListOf<CaptionLine>()
            if (linesArr != null) {
                for (i in 0 until linesArr.length()) {
                    val item = linesArr.optJSONObject(i) ?: continue
                    val text = item.optString("text", "").trim()
                    if (text.isEmpty()) continue
                    val startMs = item.optLong("startMs", 0L).coerceAtLeast(0L)
                    val endMs = item.optLong("endMs", startMs + 1200L).coerceAtLeast(startMs + 250L)
                    lines += CaptionLine(
                        startMs = startMs,
                        endMs = endMs,
                        text = text,
                        words = CaptionLayoutEngine.redistributeWordTimings(text, startMs, endMs),
                    )
                }
            }
            if (lines.isEmpty() && fullText.isNotEmpty()) {
                lines += CaptionLayoutEngine.splitPlainTextToTimedLines(fullText, durationMs)
            }
            val resolvedFull = fullText.ifBlank { lines.joinToString(" ") { it.text } }.trim()
            if (resolvedFull.isEmpty()) {
                throw IllegalStateException("Gemini Flash Audio detected no spoken words in the video.")
            }
            return GroqApiClient.TimedTranscriptResult(
                fullText = resolvedFull,
                lines = lines,
                modelUsed = "Gemini Flash ($CAPTION_MODEL)",
            )
        }
    }
}
