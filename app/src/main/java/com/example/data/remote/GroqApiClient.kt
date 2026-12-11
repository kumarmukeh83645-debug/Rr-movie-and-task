package com.example.data.remote

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

class HttpApiException(
    val httpCode: Int,
    override val message: String,
) : IllegalStateException("HTTP $httpCode: $message") {
    val isRateLimit429: Boolean
        get() = httpCode == 429 ||
            "rate limit" in message.lowercase() ||
            "quota" in message.lowercase() ||
            "resource_exhausted" in message.lowercase() ||
            "too many requests" in message.lowercase()

    val isAuthInvalid: Boolean
        get() = httpCode == 401 || httpCode == 403 ||
            (httpCode == 400 && (
                "api_key_invalid" in message.lowercase() ||
                    "api key not valid" in message.lowercase() ||
                    "invalid api key" in message.lowercase()
                ))

    val isTransientServer: Boolean
        get() = httpCode in listOf(408, 429, 500, 502, 503, 504)
}

data class ChatCompletionResponse(
    val content: String,
    val modelUsed: String,
    val observedDailyLimit: Int? = null,
)

object GroqApiClient {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val OCTET_AUDIO_MEDIA = "audio/mp4".toMediaType()

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    const val GROQ_TEXT_MODEL = "llama-3.3-70b-versatile"
    const val GROQ_FAST_FALLBACK_MODEL = "llama-3.1-8b-instant"
    const val GROQ_WHISPER_MODEL = "whisper-large-v3-turbo"

    /**
     * Calls Groq using the primary active production model (llama-3.3-70b-versatile)
     * and automatically falls back to llama-3.1-8b-instant on non-auth errors so
     * script enhancement and routing stay fast without burning Gemini TTS quota.
     */
    fun callGroqChatWithFallback(
        apiKey: String,
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean,
        maxTokens: Int = 2048,
    ): ChatCompletionResponse {
        return try {
            callGroqChat(
                apiKey = apiKey,
                model = GROQ_TEXT_MODEL,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                expectJson = expectJson,
                maxTokens = maxTokens,
            )
        } catch (e: HttpApiException) {
            if (e.isAuthInvalid) throw e
            callGroqChat(
                apiKey = apiKey,
                model = GROQ_FAST_FALLBACK_MODEL,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                expectJson = expectJson,
                maxTokens = maxTokens,
            )
        }
    }

    fun callGroqChat(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        expectJson: Boolean,
        maxTokens: Int = 2048,
    ): ChatCompletionResponse {
        val url = "https://api.groq.com/openai/v1/chat/completions"

        val messages = JSONArray().apply {
            if (systemPrompt.isNotBlank()) {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
            }
            put(JSONObject().put("role", "user").put("content", userPrompt))
        }

        val payload = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("temperature", 0.35)
            put("max_tokens", maxTokens)
            if (expectJson) {
                put("response_format", JSONObject().put("type", "json_object"))
            }
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            val rateLimitHeader = response.header("x-ratelimit-limit-requests")?.toIntOrNull()
            if (!response.isSuccessful) {
                throw HttpApiException(response.code, extractApiErrorMessage(rawBody, response.message))
            }
            val json = JSONObject(rawBody)
            val content = json.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
                .trim()
            if (content.isEmpty()) {
                throw IllegalStateException("Groq returned an empty text response.")
            }
            return ChatCompletionResponse(
                content = content,
                modelUsed = model,
                observedDailyLimit = rateLimitHeader,
            )
        }
    }

    data class TimedTranscriptResult(
        val fullText: String,
        val lines: List<com.example.video.CaptionLine>,
        val modelUsed: String,
    )

    fun transcribeWithGroqWhisper(
        apiKey: String,
        mediaFile: File,
        languageHint: String? = null,
    ): String {
        val multipartBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", GROQ_WHISPER_MODEL)
            .addFormDataPart("response_format", "json")
            .addFormDataPart(
                "file",
                mediaFile.name,
                mediaFile.asRequestBody(OCTET_AUDIO_MEDIA),
            )
        if (!languageHint.isNullOrBlank()) {
            multipartBuilder.addFormDataPart("language", languageHint)
        }

        val request = Request.Builder()
            .url("https://api.groq.com/openai/v1/audio/transcriptions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(multipartBuilder.build())
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpApiException(response.code, extractApiErrorMessage(rawBody, response.message))
            }
            val text = JSONObject(rawBody).optString("text", "").trim()
            if (text.isEmpty()) {
                throw IllegalStateException("Groq Whisper returned an empty transcript.")
            }
            return text
        }
    }

    fun transcribeWithGroqWhisperTimed(
        apiKey: String,
        mediaFile: File,
        languageMode: com.example.video.CaptionLanguageMode,
    ): TimedTranscriptResult {
        val multipartBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", GROQ_WHISPER_MODEL)
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("timestamp_granularities[]", "word")
            .addFormDataPart("timestamp_granularities[]", "segment")
            .addFormDataPart("prompt", languageMode.whisperPromptHint)
            .addFormDataPart(
                "file",
                mediaFile.name,
                mediaFile.asRequestBody(OCTET_AUDIO_MEDIA),
            )
        val langCode = languageMode.whisperLanguageCode
        if (!langCode.isNullOrBlank()) {
            multipartBuilder.addFormDataPart("language", langCode)
        }

        val request = Request.Builder()
            .url("https://api.groq.com/openai/v1/audio/transcriptions")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(multipartBuilder.build())
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpApiException(response.code, extractApiErrorMessage(rawBody, response.message))
            }
            return parseVerboseWhisperJson(rawBody)
        }
    }

    internal fun parseVerboseWhisperJson(rawBody: String): TimedTranscriptResult {
        val json = JSONObject(rawBody)
        val fullText = json.optString("text", "").trim()
        val wordsJson = json.optJSONArray("words")
        val allWords = mutableListOf<com.example.video.CaptionWordTiming>()
        if (wordsJson != null) {
            for (i in 0 until wordsJson.length()) {
                val obj = wordsJson.optJSONObject(i) ?: continue
                val w = obj.optString("word", "").trim()
                if (w.isEmpty()) continue
                val startMs = (obj.optDouble("start", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val endMs = (obj.optDouble("end", 0.0) * 1000.0).toLong().coerceAtLeast(startMs + 80L)
                allWords += com.example.video.CaptionWordTiming(word = w, startMs = startMs, endMs = endMs)
            }
        }

        val segmentsJson = json.optJSONArray("segments")
        val lines = mutableListOf<com.example.video.CaptionLine>()
        if (segmentsJson != null && segmentsJson.length() > 0) {
            for (i in 0 until segmentsJson.length()) {
                val segObj = segmentsJson.optJSONObject(i) ?: continue
                val segText = segObj.optString("text", "").trim()
                if (segText.isEmpty()) continue
                val segStartMs = (segObj.optDouble("start", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val segEndMs = (segObj.optDouble("end", 0.0) * 1000.0).toLong().coerceAtLeast(segStartMs + 250L)

                val matchedWords = allWords.filter { w ->
                    val mid = (w.startMs + w.endMs) / 2L
                    mid in segStartMs..segEndMs
                }
                val finalWords = if (matchedWords.isNotEmpty()) {
                    matchedWords
                } else {
                    com.example.video.CaptionLayoutEngine.redistributeWordTimings(segText, segStartMs, segEndMs)
                }
                lines += com.example.video.CaptionLine(
                    startMs = segStartMs,
                    endMs = segEndMs,
                    text = segText,
                    words = finalWords,
                )
            }
        }

        if (lines.isEmpty() && allWords.isNotEmpty()) {
            allWords.chunked(6).forEach { group ->
                val text = group.joinToString(" ") { it.word }
                lines += com.example.video.CaptionLine(
                    startMs = group.first().startMs,
                    endMs = group.last().endMs,
                    text = text,
                    words = group,
                )
            }
        }

        if (lines.isEmpty() && fullText.isNotEmpty()) {
            lines += com.example.video.CaptionLayoutEngine.splitPlainTextToTimedLines(
                text = fullText,
                totalDurationMs = 8000L,
            )
        }

        val resolvedText = fullText.ifBlank { lines.joinToString(" ") { it.text } }.trim()
        if (resolvedText.isEmpty()) {
            throw IllegalStateException("Groq Whisper returned no speech words in this video.")
        }
        return TimedTranscriptResult(
            fullText = resolvedText,
            lines = lines,
            modelUsed = "Groq Whisper ($GROQ_WHISPER_MODEL)",
        )
    }

    fun callGeminiDirectText(
        apiKey: String,
        modelName: String,
        systemInstruction: String,
        userPrompt: String,
        expectJson: Boolean,
        maxOutputTokens: Int = 2048,
    ): String {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent"

        val payload = JSONObject().apply {
            if (systemInstruction.isNotBlank()) {
                put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemInstruction)),
                    ),
                )
            }
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userPrompt))),
                ),
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("maxOutputTokens", maxOutputTokens)
                    if (expectJson) {
                        put("responseMimeType", "application/json")
                    }
                },
            )
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpApiException(response.code, extractApiErrorMessage(rawBody, response.message))
            }
            val json = JSONObject(rawBody)
            val parts = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val txt = parts.optJSONObject(i)?.optString("text").orEmpty()
                    if (txt.isNotEmpty()) sb.append(txt)
                }
            }
            val text = sb.toString().trim()
            if (text.isEmpty()) {
                throw IllegalStateException("Gemini REST returned an empty text response.")
            }
            return text
        }
    }

    fun callGeminiDirectTts(
        apiKey: String,
        modelName: String,
        requestPayload: JSONObject,
    ): ByteArray {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent"
        val request = Request.Builder()
            .url(url)
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(requestPayload.toString().toRequestBody(JSON_MEDIA))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpApiException(response.code, extractApiErrorMessage(rawBody, response.message))
            }
            val json = JSONObject(rawBody)
            val parts = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?: throw IllegalStateException("Gemini REST TTS returned no content parts.")

            val audioChunks = mutableListOf<Pair<ByteArray, String>>()
            for (i in 0 until parts.length()) {
                val inlineData = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val b64 = inlineData.optString("data", "")
                val mime = inlineData.optString("mimeType", "audio/pcm;rate=24000")
                if (b64.isNotBlank()) {
                    val decoded = Base64.decode(b64, Base64.DEFAULT)
                    if (decoded.isNotEmpty()) {
                        audioChunks += decoded to mime
                    }
                }
            }
            if (audioChunks.isEmpty()) {
                throw IllegalStateException("Gemini REST TTS returned no audio bytes.")
            }

            return decodeGeminiAudioChunksToWav(audioChunks)
        }
    }

    private val MIME_RATE_REGEX = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE)

    /**
     * Decodes raw Gemini TTS audio inlineData chunks into a clean 16-bit PCM WAV byte array.
     * - Reads explicit sample rate from mimeType (defaulting to 24000 Hz for Gemini Flash TTS).
     * - Handles both RIFF WAV chunks (via real chunk parsing, never hardcoded 44-byte offset)
     *   and raw L16/PCM chunks with even 16-bit alignment and optional big-endian swap.
     */
    fun decodeGeminiAudioChunksToWav(chunks: List<Pair<ByteArray, String>>): ByteArray {
        require(chunks.isNotEmpty()) { "Audio chunks cannot be empty." }
        val firstBytes = chunks.first().first
        val firstMime = chunks.first().second

        if (hasRiffWavHeader(firstBytes)) {
            if (chunks.size == 1) {
                val parsed = com.example.audio.StudioAudioProcessor.parseWav(firstBytes)
                val alignedLen = parsed.pcmBytes.size and 1.inv()
                val pcm = if (alignedLen == parsed.pcmBytes.size) parsed.pcmBytes else parsed.pcmBytes.copyOf(alignedLen)
                return com.example.audio.StudioAudioProcessor.buildWavBytes(
                    pcmData = pcm,
                    sampleRate = parsed.sampleRate,
                    channels = parsed.channels,
                    bitsPerSample = parsed.bitsPerSample,
                )
            }
            return concatenateWavParts(chunks.map { it.first })
        }

        val parsedRate = MIME_RATE_REGEX.find(firstMime)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
            ?.coerceIn(8000, 48000)
            ?: 24000

        val isBigEndian = firstMime.contains("endianness=big", ignoreCase = true) ||
            firstMime.contains("pcm_s16be", ignoreCase = true)

        val pcmStream = ByteArrayOutputStream()
        chunks.forEach { (bytes, _) ->
            val evenLen = bytes.size and 1.inv()
            if (evenLen <= 0) return@forEach
            if (isBigEndian) {
                val swapped = ByteArray(evenLen)
                var i = 0
                while (i < evenLen) {
                    swapped[i] = bytes[i + 1]
                    swapped[i + 1] = bytes[i]
                    i += 2
                }
                pcmStream.write(swapped)
            } else {
                pcmStream.write(bytes, 0, evenLen)
            }
        }
        return wrapPcm24kMonoAsWav(pcmStream.toByteArray(), sampleRate = parsedRate)
    }

    fun extractApiErrorMessage(rawBody: String, fallback: String): String {
        return try {
            val obj = JSONObject(rawBody)
            obj.optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
                ?: fallback.ifBlank { "Request failed" }
        } catch (_: Exception) {
            rawBody.take(180).ifBlank { fallback.ifBlank { "Request failed" } }
        }
    }

    fun hasRiffWavHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
    }

    fun concatenateWavParts(parts: List<ByteArray>): ByteArray {
        val pcmStream = ByteArrayOutputStream()
        var detectedRate = 24000
        parts.forEachIndexed { idx, part ->
            if (hasRiffWavHeader(part)) {
                val parsed = com.example.audio.StudioAudioProcessor.parseWav(part)
                if (idx == 0) detectedRate = parsed.sampleRate
                val evenLen = parsed.pcmBytes.size and 1.inv()
                if (evenLen > 0) pcmStream.write(parsed.pcmBytes, 0, evenLen)
            } else {
                val evenLen = part.size and 1.inv()
                if (evenLen > 0) pcmStream.write(part, 0, evenLen)
            }
        }
        return wrapPcm24kMonoAsWav(pcmStream.toByteArray(), sampleRate = detectedRate)
    }

    fun wrapPcm24kMonoAsWav(pcmData: ByteArray, sampleRate: Int = 24000): ByteArray {
        val safeLen = pcmData.size and 1.inv()
        val alignedPcm = if (safeLen == pcmData.size) pcmData else pcmData.copyOf(safeLen)
        val totalDataLen = alignedPcm.size + 36
        val byteRate = sampleRate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(alignedPcm.size)
        }.array()
        return header + alignedPcm
    }
}
