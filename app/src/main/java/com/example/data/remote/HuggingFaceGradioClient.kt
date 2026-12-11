package com.example.data.remote

import android.util.Log
import com.example.audio.AudioDecoderHelper
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.random.Random

private const val TAG = "HfGradioClient"

enum class VoiceCloneSpacePreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val defaultUrl: String,
) {
    CHATTERBOX_MULTILINGUAL(
        id = "chatterbox",
        label = "Chatterbox Multilingual",
        subtitle = "ResembleAI/Chatterbox-Multilingual-TTS • Zero-shot voice cloning",
        defaultUrl = "https://resembleai-chatterbox-multilingual-tts.hf.space",
    ),
    E2_F5_TTS(
        id = "e2f5",
        label = "E2 / F5-TTS",
        subtitle = "mrfakename/E2-F5-TTS • Fast reference-guided voice cloning",
        defaultUrl = "https://mrfakename-e2-f5-tts.hf.space",
    ),
    CUSTOM(
        id = "custom",
        label = "Custom Space URL",
        subtitle = "Enter owner/space or https://...hf.space URL",
        defaultUrl = "",
    ),
}

enum class AiSfxSpacePreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val defaultUrl: String,
) {
    AUDIOLDM2(
        id = "audioldm2",
        label = "AudioLDM 2",
        subtitle = "haoheliu/audioldm2 • Open-source Text-to-Audio SFX",
        defaultUrl = "https://haoheliu-audioldm2.hf.space",
    ),
    STABLE_AUDIO_OPEN(
        id = "stable_audio",
        label = "Stable Audio Open",
        subtitle = "stabilityai/stable-audio-open-1.0 • High-fidelity SFX generation",
        defaultUrl = "https://stabilityai-stable-audio-open-1-0.hf.space",
    ),
    CUSTOM(
        id = "custom",
        label = "Custom Space URL",
        subtitle = "Enter owner/space or https://...hf.space URL",
        defaultUrl = "",
    ),
}

enum class CloneLanguageOption(val code: String, val label: String) {
    ENGLISH("en", "English"),
    HINDI("hi", "Hindi"),
    SPANISH("es", "Spanish"),
    FRENCH("fr", "French"),
    GERMAN("de", "German"),
    ARABIC("ar", "Arabic"),
    JAPANESE("ja", "Japanese"),
}

class HfSpaceUnavailableException(
    message: String,
    val httpCode: Int = 503,
) : IllegalStateException(message)

data class GradioEndpointParam(
    val label: String,
    val parameterName: String,
    val type: String,
    val defaultValue: Any?,
    val choices: List<String>,
)

data class GradioEndpointSpec(
    val apiName: String,
    val params: List<GradioEndpointParam>,
)

data class GeneratedAiSfxBytes(
    val variationIndex: Int,
    val seed: Int,
    val wavBytes: ByteArray,
)

object HuggingFaceGradioClient {

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val WAV_MEDIA = "audio/wav".toMediaType()

    private val gradioClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(150, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Resolves a Hugging Face Space URL or slug (`owner/space`, `https://huggingface.co/spaces/owner/space`,
     * or `https://owner-space.hf.space`) into a clean base URL for Gradio HTTP API calls.
     */
    fun resolveSpaceBaseUrl(rawInput: String): String {
        val trimmed = rawInput.trim().trimEnd('/')
        require(trimmed.isNotEmpty()) { "Enter a valid Hugging Face Space URL or owner/space slug." }

        if (trimmed.contains(".hf.space", ignoreCase = true)) {
            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
            val uri = java.net.URI(withScheme)
            val host = uri.host ?: throw IllegalArgumentException("Invalid .hf.space host.")
            return "https://$host"
        }

        val slugPart = when {
            trimmed.contains("huggingface.co/spaces/", ignoreCase = true) -> {
                trimmed.substringAfter("huggingface.co/spaces/", "")
                    .substringBefore('?')
                    .substringBefore('#')
                    .trim('/')
            }
            else -> trimmed.removePrefix("https://").removePrefix("http://").trim('/')
        }

        val parts = slugPart.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) {
            throw IllegalArgumentException("Use owner/space format (e.g., ResembleAI/Chatterbox-Multilingual-TTS) or a full .hf.space URL.")
        }

        val owner = sanitizeHfSubdomainToken(parts[0])
        val repo = sanitizeHfSubdomainToken(parts[1])
        return "https://$owner-$repo.hf.space"
    }

    private fun sanitizeHfSubdomainToken(token: String): String {
        return token.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9-]+"), "-")
            .trim('-')
    }

    fun verifyHfToken(hfToken: String): String {
        val token = hfToken.trim()
        if (token.isEmpty()) {
            throw HttpApiException(401, "HF_TOKEN is not set in Server Secrets.")
        }
        val req = Request.Builder()
            .url("https://huggingface.co/api/whoami-v2")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build()

        gradioClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw HttpApiException(resp.code, GroqApiClient.extractApiErrorMessage(body, resp.message))
            }
            val obj = JSONObject(body)
            return obj.optString("name").ifBlank {
                obj.optString("fullname").ifBlank { "verified" }
            }
        }
    }

    suspend fun cloneVoiceWithSpace(
        spaceUrlOrSlug: String,
        hfToken: String,
        referenceWavFile: File,
        targetText: String,
        language: CloneLanguageOption,
        referenceTranscript: String = "",
        tempCacheDir: File,
    ): ByteArray {
        val cleanText = targetText.trim()
        require(cleanText.isNotEmpty()) { "Enter the target text to speak in your cloned voice." }
        require(referenceWavFile.exists() && referenceWavFile.length() > 44L) {
            "Record or upload a valid voice sample first."
        }

        val token = hfToken.trim()
        if (token.isEmpty()) {
            throw HfSpaceUnavailableException(
                "HF_TOKEN is missing in AI Studio Secrets. Add your Hugging Face token in the Secrets panel to run open-source voice cloning.",
                401,
            )
        }

        val baseUrl = resolveSpaceBaseUrl(spaceUrlOrSlug)
        val endpoint = fetchBestEndpointSpec(
            baseUrl = baseUrl,
            hfToken = token,
            preferredNames = listOf("generate_tts", "generate", "synthesize", "infer", "predict", "basic_tts", "tts"),
            requireAudioInput = true,
        )

        val uploadedPath = uploadFileToGradio(baseUrl, token, referenceWavFile)
        val args = buildVoiceCloneArgs(
            params = endpoint.params,
            uploadedAudioPath = uploadedPath,
            targetText = cleanText,
            language = language,
            referenceTranscript = referenceTranscript,
        )

        val audioFileUrl = invokeGradioCallAndAwaitFileUrl(
            baseUrl = baseUrl,
            hfToken = token,
            apiName = endpoint.apiName,
            args = args,
        )
        return downloadAndNormalizeWav(baseUrl, token, audioFileUrl, tempCacheDir)
    }

    suspend fun generateAiSoundEffectsVariations(
        spaceUrlOrSlug: String,
        hfToken: String,
        prompt: String,
        durationSeconds: Float,
        tempCacheDir: File,
    ): List<GeneratedAiSfxBytes> {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotEmpty()) { "Enter a sound effect description first." }
        val duration = durationSeconds.coerceIn(2f, 10f)

        val token = hfToken.trim()
        if (token.isEmpty()) {
            throw HfSpaceUnavailableException(
                "HF_TOKEN is missing in AI Studio Secrets. Add HF_TOKEN in AI Studio Secrets to generate AI Sound Effects.",
                401,
            )
        }

        val baseUrl = resolveSpaceBaseUrl(spaceUrlOrSlug)
        val endpoint = fetchBestEndpointSpec(
            baseUrl = baseUrl,
            hfToken = token,
            preferredNames = listOf("predict", "generate", "text2audio", "infer", "process"),
            requireAudioInput = false,
        )

        val seed1 = Random.nextInt(1000, 999999)
        val seed2 = seed1 + Random.nextInt(101, 50000)
        val results = mutableListOf<GeneratedAiSfxBytes>()

        listOf(seed1, seed2).forEachIndexed { idx, seed ->
            val args = buildAiSfxArgs(
                params = endpoint.params,
                prompt = cleanPrompt,
                durationSec = duration,
                seed = seed,
            )
            val fileUrl = invokeGradioCallAndAwaitFileUrl(
                baseUrl = baseUrl,
                hfToken = token,
                apiName = endpoint.apiName,
                args = args,
            )
            val wav = downloadAndNormalizeWav(baseUrl, token, fileUrl, tempCacheDir)
            results += GeneratedAiSfxBytes(
                variationIndex = idx + 1,
                seed = seed,
                wavBytes = wav,
            )
        }
        return results
    }

    private fun fetchBestEndpointSpec(
        baseUrl: String,
        hfToken: String,
        preferredNames: List<String>,
        requireAudioInput: Boolean,
    ): GradioEndpointSpec {
        val infoUrls = listOf("$baseUrl/gradio_api/info", "$baseUrl/info")
        for (url in infoUrls) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer $hfToken")
                    .get()
                    .build()
                gradioClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        checkSpaceUnavailableOrAuth(resp.code, body, baseUrl)
                        return@use
                    }
                    if (!body.trimStart().startsWith("{")) {
                        checkSpaceHtmlSleep(body, baseUrl)
                        return@use
                    }
                    val root = JSONObject(body)
                    val named = root.optJSONObject("named_endpoints") ?: return@use
                    val parsed = parseNamedEndpoints(named)
                    if (parsed.isNotEmpty()) {
                        return selectMatchingEndpoint(parsed, preferredNames, requireAudioInput)
                    }
                }
            } catch (e: HfSpaceUnavailableException) {
                throw e
            } catch (e: HttpApiException) {
                if (e.isAuthInvalid) throw e
            } catch (_: Exception) {
            }
        }

        throw HfSpaceUnavailableException(
            "Unable to inspect Gradio API on $baseUrl. The Hugging Face Space may be sleeping, paused, or building—open it in a browser once to wake it up, or check your HF_TOKEN.",
            503,
        )
    }

    private fun parseNamedEndpoints(named: JSONObject): List<GradioEndpointSpec> {
        val specs = mutableListOf<GradioEndpointSpec>()
        val keys = named.keys()
        while (keys.hasNext()) {
            val apiKey = keys.next()
            val epObj = named.optJSONObject(apiKey) ?: continue
            val paramsArr = epObj.optJSONArray("parameters") ?: JSONArray()
            val params = mutableListOf<GradioEndpointParam>()
            for (i in 0 until paramsArr.length()) {
                val p = paramsArr.optJSONObject(i) ?: continue
                val label = p.optString("label", "")
                val pName = p.optString("parameter_name", label)
                val pythonType = p.optJSONObject("python_type")?.optString("type", "").orEmpty()
                val typeDesc = p.optJSONObject("type")?.optString("type", "").orEmpty()
                val component = p.optString("component", "").lowercase(Locale.US)
                val resolvedType = listOf(component, pythonType, typeDesc).joinToString(" ").lowercase(Locale.US)
                val defaultVal = if (p.has("parameter_default") && !p.isNull("parameter_default")) {
                    p.opt("parameter_default")
                } else {
                    null
                }
                val enumArr = p.optJSONObject("type")?.optJSONArray("enum")
                val choices = mutableListOf<String>()
                if (enumArr != null) {
                    for (j in 0 until enumArr.length()) {
                        choices += enumArr.optString(j)
                    }
                }
                params += GradioEndpointParam(
                    label = label,
                    parameterName = pName,
                    type = resolvedType,
                    defaultValue = defaultVal,
                    choices = choices,
                )
            }
            specs += GradioEndpointSpec(apiName = apiKey, params = params)
        }
        return specs
    }

    private fun selectMatchingEndpoint(
        specs: List<GradioEndpointSpec>,
        preferredNames: List<String>,
        requireAudioInput: Boolean,
    ): GradioEndpointSpec {
        val candidates = if (requireAudioInput) {
            specs.filter { spec ->
                spec.params.any { isAudioParam(it) } && spec.params.any { isTextParam(it) }
            }.ifEmpty { specs }
        } else {
            specs.filter { spec ->
                spec.params.any { isTextParam(it) }
            }.ifEmpty { specs }
        }

        for (pref in preferredNames) {
            candidates.firstOrNull {
                it.apiName.trimStart('/').equals(pref, ignoreCase = true)
            }?.let { return it }
        }
        for (pref in preferredNames) {
            candidates.firstOrNull {
                it.apiName.contains(pref, ignoreCase = true)
            }?.let { return it }
        }
        return candidates.first()
    }

    private fun isAudioParam(p: GradioEndpointParam): Boolean {
        val combined = "${p.label} ${p.parameterName} ${p.type}".lowercase(Locale.US)
        return "audio" in combined || "filepath" in combined || "filedata" in combined || "ref_audio" in combined
    }

    private fun isTextParam(p: GradioEndpointParam): Boolean {
        val combined = "${p.label} ${p.parameterName} ${p.type}".lowercase(Locale.US)
        return "textbox" in combined || "str" in combined || "prompt" in combined || "text" in combined
    }

    private fun buildVoiceCloneArgs(
        params: List<GradioEndpointParam>,
        uploadedAudioPath: String,
        targetText: String,
        language: CloneLanguageOption,
        referenceTranscript: String,
    ): JSONArray {
        val arr = JSONArray()
        var placedTargetText = false
        var placedAudio = false

        params.forEach { p ->
            val key = "${p.label} ${p.parameterName}".lowercase(Locale.US)
            when {
                isAudioParam(p) && !placedAudio -> {
                    placedAudio = true
                    arr.put(
                        JSONObject().apply {
                            put("path", uploadedAudioPath)
                            put("meta", JSONObject().put("_type", "gradio.FileData"))
                        }
                    )
                }

                ("ref_text" in key || "reference text" in key || "ref text" in key) -> {
                    arr.put(referenceTranscript.ifBlank { p.defaultValue?.toString() ?: "" })
                }

                ("language" in key || "lang" in key) -> {
                    val matchedChoice = p.choices.firstOrNull {
                        it.equals(language.code, true) ||
                            it.equals(language.label, true) ||
                            it.contains(language.label, true)
                    } ?: language.code
                    arr.put(matchedChoice)
                }

                ("target" in key || "gen_text" in key || "text" in key || "input" in key) && !placedTargetText -> {
                    placedTargetText = true
                    arr.put(targetText)
                }

                isTextParam(p) && !placedTargetText && "negative" !in key -> {
                    placedTargetText = true
                    arr.put(targetText)
                }

                else -> {
                    arr.put(p.defaultValue ?: JSONObject.NULL)
                }
            }
        }
        return arr
    }

    private fun buildAiSfxArgs(
        params: List<GradioEndpointParam>,
        prompt: String,
        durationSec: Float,
        seed: Int,
    ): JSONArray {
        val arr = JSONArray()
        var placedPrompt = false
        params.forEach { p ->
            val key = "${p.label} ${p.parameterName}".lowercase(Locale.US)
            when {
                "negative" in key -> {
                    arr.put(p.defaultValue ?: "low quality, distortion, clipping, noise")
                }

                ("prompt" in key || "text" in key || "caption" in key || isTextParam(p)) && !placedPrompt -> {
                    placedPrompt = true
                    arr.put(prompt)
                }

                "duration" in key || "seconds" in key || "length" in key || "audio_length" in key -> {
                    arr.put(durationSec.toDouble())
                }

                "seed" in key && "bool" !in p.type -> {
                    arr.put(seed)
                }

                "randomize" in key || "random_seed" in key -> {
                    arr.put(false)
                }

                else -> {
                    arr.put(p.defaultValue ?: JSONObject.NULL)
                }
            }
        }
        return arr
    }

    private fun uploadFileToGradio(
        baseUrl: String,
        hfToken: String,
        wavFile: File,
    ): String {
        val uploadUrls = listOf("$baseUrl/gradio_api/upload", "$baseUrl/upload")
        var lastErr: Exception? = null
        for (url in uploadUrls) {
            try {
                val body = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("files", wavFile.name, wavFile.asRequestBody(WAV_MEDIA))
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .addHeader("Authorization", "Bearer $hfToken")
                    .post(body)
                    .build()
                gradioClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        checkSpaceUnavailableOrAuth(resp.code, raw, baseUrl)
                        throw HttpApiException(resp.code, raw)
                    }
                    val arr = JSONArray(raw)
                    val path = arr.optString(0).trim()
                    if (path.isNotEmpty()) return path
                }
            } catch (e: HfSpaceUnavailableException) {
                throw e
            } catch (e: HttpApiException) {
                if (e.isAuthInvalid) throw e
                lastErr = e
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: HfSpaceUnavailableException("Failed to upload voice sample to $baseUrl.")
    }

    private fun invokeGradioCallAndAwaitFileUrl(
        baseUrl: String,
        hfToken: String,
        apiName: String,
        args: JSONArray,
    ): String {
        val cleanApi = apiName.trimStart('/')
        val callPrefixes = listOf("$baseUrl/gradio_api/call/$cleanApi", "$baseUrl/call/$cleanApi")
        var lastError: Exception? = null

        for (callUrl in callPrefixes) {
            try {
                val postPayload = JSONObject().put("data", args).toString()
                val postReq = Request.Builder()
                    .url(callUrl)
                    .addHeader("Authorization", "Bearer $hfToken")
                    .addHeader("Content-Type", "application/json")
                    .post(postPayload.toRequestBody(JSON_MEDIA))
                    .build()

                val eventId = gradioClient.newCall(postReq).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        checkSpaceUnavailableOrAuth(resp.code, raw, baseUrl)
                        throw HttpApiException(resp.code, raw)
                    }
                    JSONObject(raw).optString("event_id")
                }

                if (eventId.isBlank()) {
                    continue
                }

                val streamReq = Request.Builder()
                    .url("$callUrl/$eventId")
                    .addHeader("Authorization", "Bearer $hfToken")
                    .addHeader("Accept", "text/event-stream")
                    .get()
                    .build()

                gradioClient.newCall(streamReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val errBody = resp.body?.string().orEmpty()
                        checkSpaceUnavailableOrAuth(resp.code, errBody, baseUrl)
                        throw HttpApiException(resp.code, errBody)
                    }
                    val stream = resp.body?.byteStream()
                        ?: throw HfSpaceUnavailableException("Empty SSE stream from $baseUrl.")
                    val reader = BufferedReader(InputStreamReader(stream))

                    var currentEvent = ""
                    while (true) {
                        val line = reader.readLine() ?: break
                        when {
                            line.startsWith("event:") -> {
                                currentEvent = line.removePrefix("event:").trim()
                            }
                            line.startsWith("data:") -> {
                                val dataStr = line.removePrefix("data:").trim()
                                if (currentEvent.equals("error", ignoreCase = true)) {
                                    throw HfSpaceUnavailableException(
                                        extractSpaceErrorText(dataStr),
                                        503,
                                    )
                                }
                                if (currentEvent.equals("complete", ignoreCase = true)) {
                                    val found = extractAudioRefFromGradioOutput(baseUrl, dataStr)
                                    if (found != null) return found
                                }
                            }
                        }
                    }
                }
            } catch (e: HfSpaceUnavailableException) {
                throw e
            } catch (e: HttpApiException) {
                if (e.isAuthInvalid) throw e
                lastError = e
            } catch (e: Exception) {
                Log.w(TAG, "Gradio call failed at $callUrl", e)
                lastError = e
            }
        }

        throw lastError ?: HfSpaceUnavailableException(
            "Hugging Face Space did not return an audio file. It may be sleeping or overloaded right now.",
            503,
        )
    }

    private fun extractAudioRefFromGradioOutput(baseUrl: String, dataJson: String): String? {
        val arr = try {
            JSONArray(dataJson)
        } catch (_: Exception) {
            return null
        }

        fun resolveItem(item: Any?): String? {
            return when (item) {
                is JSONObject -> {
                    val url = item.optString("url", "")
                    if (url.startsWith("http")) return url
                    val path = item.optString("path", "")
                    if (path.isNotBlank()) {
                        return if (path.startsWith("http")) path
                        else "$baseUrl/gradio_api/file=$path"
                    }
                    val name = item.optString("name", "")
                    if (name.isNotBlank() && (name.endsWith(".wav") || name.endsWith(".mp3") || name.endsWith(".flac"))) {
                        return "$baseUrl/gradio_api/file=$name"
                    }
                    null
                }
                is JSONArray -> {
                    for (i in 0 until item.length()) {
                        resolveItem(item.opt(i))?.let { return it }
                    }
                    null
                }
                is String -> {
                    when {
                        item.startsWith("http") -> item
                        item.endsWith(".wav", true) || item.endsWith(".mp3", true) || item.endsWith(".flac", true) ->
                            "$baseUrl/gradio_api/file=$item"
                        else -> null
                    }
                }
                else -> null
            }
        }

        return resolveItem(arr)
    }

    private suspend fun downloadAndNormalizeWav(
        baseUrl: String,
        hfToken: String,
        audioUrl: String,
        tempCacheDir: File,
    ): ByteArray {
        val primaryReq = Request.Builder()
            .url(audioUrl)
            .addHeader("Authorization", "Bearer $hfToken")
            .get()
            .build()

        var bytes: ByteArray? = null
        var contentType = ""

        gradioClient.newCall(primaryReq).execute().use { resp ->
            if (resp.isSuccessful) {
                contentType = resp.header("Content-Type").orEmpty()
                bytes = resp.body?.bytes()
            } else if (audioUrl.contains("/gradio_api/file=")) {
                val altUrl = audioUrl.replace("/gradio_api/file=", "/file=")
                val altReq = Request.Builder()
                    .url(altUrl)
                    .addHeader("Authorization", "Bearer $hfToken")
                    .get()
                    .build()
                gradioClient.newCall(altReq).execute().use { altResp ->
                    if (!altResp.isSuccessful) {
                        throw HfSpaceUnavailableException("Failed to download audio from $baseUrl (HTTP ${altResp.code}).", altResp.code)
                    }
                    contentType = altResp.header("Content-Type").orEmpty()
                    bytes = altResp.body?.bytes()
                }
            } else {
                throw HfSpaceUnavailableException("Failed to download generated audio (HTTP ${resp.code}).", resp.code)
            }
        }

        val raw = bytes ?: throw HfSpaceUnavailableException("Downloaded audio from $baseUrl was empty.")
        if ("text/html" in contentType.lowercase(Locale.US)) {
            throw HfSpaceUnavailableException("Space returned an HTML sleep/queue page instead of audio.")
        }

        val ext = when {
            raw.size >= 4 && raw[0] == 'R'.code.toByte() && raw[1] == 'I'.code.toByte() -> "wav"
            "mpeg" in contentType || audioUrl.endsWith(".mp3", true) -> "mp3"
            "flac" in contentType || audioUrl.endsWith(".flac", true) -> "flac"
            "ogg" in contentType || audioUrl.endsWith(".ogg", true) -> "ogg"
            else -> "wav"
        }

        val tmpFile = File(tempCacheDir, "hf_dl_${System.currentTimeMillis()}.$ext")
        return try {
            tmpFile.parentFile?.mkdirs()
            tmpFile.writeBytes(raw)
            AudioDecoderHelper.decodeAudioFileToNormalizedWavBytes(tmpFile).getOrThrow()
        } finally {
            tmpFile.delete()
        }
    }

    private fun checkSpaceUnavailableOrAuth(code: Int, body: String, baseUrl: String) {
        if (code == 401 || code == 403) {
            throw HttpApiException(code, "HF_TOKEN unauthorized or missing permission for $baseUrl.")
        }
        val lower = body.lowercase(Locale.US)
        if (code in listOf(404, 429, 502, 503, 504) ||
            "sleeping" in lower || "paused" in lower || "building" in lower ||
            "runtime error" in lower || "zero gpu" in lower || "quota" in lower
        ) {
            throw HfSpaceUnavailableException(
                "Hugging Face Space ($baseUrl) is sleeping, warming up, or busy (HTTP $code). Wake it in a browser or switch Space presets.",
                code,
            )
        }
    }

    private fun checkSpaceHtmlSleep(body: String, baseUrl: String) {
        val lower = body.lowercase(Locale.US)
        if ("<html" in lower || "sleeping" in lower || "building" in lower || "paused" in lower) {
            throw HfSpaceUnavailableException(
                "Hugging Face Space ($baseUrl) is currently sleeping or building. Open the Space once on huggingface.co to wake it up, then retry.",
                503,
            )
        }
    }

    private fun extractSpaceErrorText(raw: String): String {
        val cleaned = try {
            if (raw.startsWith("{")) {
                JSONObject(raw).optString("error").ifBlank { raw }
            } else {
                raw
            }
        } catch (_: Exception) {
            raw
        }
        return if (cleaned.isBlank() || cleaned == "null") {
            "Hugging Face Space returned a runtime/GPU queue error. Wait a moment or try another Space."
        } else {
            "Hugging Face Space error: ${cleaned.take(220)}"
        }
    }
}
