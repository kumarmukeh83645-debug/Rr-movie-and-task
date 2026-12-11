package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import com.example.R
import com.example.audio.AudioDecoderHelper
import com.example.audio.SfxSoundEngine
import com.example.audio.StudioAudioProcessor
import com.example.audio.VideoAudioExtractor
import com.example.audio.VoiceSampleQualityAnalyzer
import com.example.audio.VoiceSampleQualityReport
import com.example.data.local.AppDatabase
import com.example.data.local.ClonedVoiceEntity
import com.example.data.local.DesignedVoiceEntity
import com.example.data.local.GeneratedSfxEntity
import com.example.data.local.LongFormProjectEntity
import com.example.data.local.SavedSampleEntity
import com.example.data.local.SpeechHistoryEntity
import com.example.data.model.DialogueTurn
import com.example.data.model.EnhanceIntensity
import com.example.data.model.MasteringPreset
import com.example.data.model.ScriptTagParser
import com.example.data.model.SfxType
import com.example.data.model.SpeechHistoryDoc
import com.example.data.model.TtsModels
import com.example.data.model.VoiceCatalog
import com.example.data.model.VoicePreferencesDoc
import com.example.data.model.VoiceProfile
import com.example.data.model.VoiceSampleDoc
import com.example.data.remote.ApiQuotaAndKeyManager
import com.example.data.remote.CloneLanguageOption
import com.example.data.remote.GeminiTtsService
import com.example.data.remote.GroqApiClient
import com.example.data.remote.HttpApiException
import com.example.data.remote.HuggingFaceGradioClient
import com.example.data.remote.OperationType
import com.example.data.remote.QuotaDashboardSnapshot
import com.example.data.remote.SmartEnhanceResult
import com.example.data.remote.SmartEnhanceService
import com.example.data.remote.TextTransformResult
import com.example.data.remote.VoiceCloneSpacePreset
import com.example.data.remote.handleFirestoreError
import kotlinx.coroutines.flow.StateFlow
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import com.example.data.model.VoiceCategory
import java.io.File
import java.security.MessageDigest
import java.util.UUID

private const val TAG = "VoxRepository"
private const val MAX_FIRESTORE_BASE64_CHARS = 780_000
const val DEMO_LOCAL_USER_ID = "demo_local_user"

data class SampleFetchResult(
    val file: File,
    val durationMs: Long,
    val fromCache: Boolean,
    val modelUsed: String,
)

data class SpeechGenerationOutput(
    val historyId: String,
    val file: File,
    val durationMs: Long,
    val modelUsed: String,
)

data class CacheStats(
    val fileCount: Int,
    val totalBytes: Long,
)

class VoxRepository(
    private val db: FirebaseFirestore,
    private val appContext: Context,
    private val localDb: AppDatabase,
    private val quotaManager: ApiQuotaAndKeyManager = ApiQuotaAndKeyManager.getInstance(appContext),
    private val ttsService: GeminiTtsService = GeminiTtsService(quotaManager),
    private val enhanceService: SmartEnhanceService = SmartEnhanceService(quotaManager),
    private val sfxEngine: SfxSoundEngine = SfxSoundEngine(appContext),
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        appContext = context.applicationContext,
        localDb = AppDatabase.getInstance(context.applicationContext),
        quotaManager = ApiQuotaAndKeyManager.getInstance(context.applicationContext),
    )

    val quotaSnapshotFlow: StateFlow<QuotaDashboardSnapshot>
        get() = quotaManager.snapshot

    private val samplesDir: File
        get() = File(appContext.filesDir, "voice_samples").apply { if (!exists()) mkdirs() }

    private val historyDir: File
        get() = File(appContext.filesDir, "history_audio").apply { if (!exists()) mkdirs() }

    private val sfxCacheDir: File
        get() = File(appContext.filesDir, "sfx_cache").apply { if (!exists()) mkdirs() }

    private val cloneSamplesDir: File
        get() = File(appContext.filesDir, "cloned_samples").apply { if (!exists()) mkdirs() }

    private val cloneOutputsDir: File
        get() = File(appContext.filesDir, "cloned_outputs").apply { if (!exists()) mkdirs() }

    private val aiSfxCacheDir: File
        get() = File(appContext.filesDir, "ai_sfx_cache").apply { if (!exists()) mkdirs() }

    private val studioWorkDir: File
        get() = File(appContext.filesDir, "studio_work").apply { if (!exists()) mkdirs() }

    private val designedVoicesDir: File
        get() = File(appContext.filesDir, "designed_voices").apply { if (!exists()) mkdirs() }

    private val speechCacheDir: File
        get() = File(appContext.filesDir, "speech_cache").apply { if (!exists()) mkdirs() }

    val proStudio: com.example.studio.ProStudioService by lazy {
        com.example.studio.ProStudioService(
            appContext = appContext,
            quotaManager = quotaManager,
            ttsService = ttsService,
            sfxEngine = sfxEngine,
        )
    }

    private fun isCloudAuthenticated(uid: String): Boolean {
        val firebaseUid = auth.currentUser?.uid
        return firebaseUid != null && firebaseUid == uid && uid != DEMO_LOCAL_USER_ID
    }

    private fun resolveActiveSessionUid(requestedUid: String?): String {
        val firebaseUid = auth.currentUser?.uid
        if (!firebaseUid.isNullOrBlank()) return firebaseUid
        if (requestedUid == DEMO_LOCAL_USER_ID) return DEMO_LOCAL_USER_ID
        throw IllegalStateException("Please sign in with Google or choose Demo Login.")
    }

    /**
     * Observes saved sample IDs from Firestore when signed in with Google.
     * In Demo Mode, skips Firestore cleanly so no unauthenticated requests ever fire.
     */
    fun observeSavedSamples(userId: String): Flow<List<VoiceSampleDoc>> = flow {
        require(userId.isNotBlank()) { "User ID required" }
        if (!isCloudAuthenticated(userId)) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/voiceSamples"
        emitAll(
            db.collection("users").document(userId).collection("voiceSamples")
                .snapshots()
                .map { snapshot ->
                    val versionSuffix = "_v$VOICE_SAMPLE_CACHE_VERSION"
                    val docs = snapshot.toObjects(
                        VoiceSampleDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    ).filter { it.id.endsWith(versionSuffix) }
                    docs.forEach { doc ->
                        materializeSampleDocLocally(userId, doc)
                    }
                    docs
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeLocalSavedSampleIds(userId: String): Flow<Set<String>> =
        localDb.savedSampleDao().observeByUser(userId).map { list ->
            list.filter { File(it.localFilePath).exists() }.map { it.voiceId }.toSet()
        }

    fun observeSpeechHistory(userId: String): Flow<List<SpeechHistoryDoc>> = flow {
        require(userId.isNotBlank()) { "User ID required" }
        if (!isCloudAuthenticated(userId)) {
            emitAll(
                localDb.speechHistoryDao().observeByUser(userId).map { entities ->
                    entities.map { entity ->
                        SpeechHistoryDoc(
                            id = entity.id,
                            userId = entity.userId,
                            voiceId = entity.voiceId,
                            voiceName = entity.voiceName,
                            languageLabel = entity.languageLabel,
                            styleLabel = entity.styleLabel,
                            scriptText = entity.scriptText,
                            dialogueMode = entity.dialogueMode,
                            speakerTwoId = entity.speakerTwoId,
                            speakerTwoName = entity.speakerTwoName,
                            modelUsed = entity.modelUsed,
                            speed = entity.speed,
                            masteringPreset = entity.masteringPreset,
                            durationMs = entity.durationMs,
                            mimeType = "audio/wav",
                            audioBase64 = null,
                        )
                    }
                }
            )
            return@flow
        }
        val path = "users/$userId/speechHistory"
        emitAll(
            db.collection("users").document(userId).collection("speechHistory")
                .orderBy("createdAt", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    val docs = snapshot.toObjects(
                        SpeechHistoryDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                    docs.forEach { doc ->
                        materializeHistoryAudioLocally(userId, doc)
                    }
                    docs
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(toLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeVoicePreferences(userId: String): Flow<VoicePreferencesDoc?> = flow {
        require(userId.isNotBlank()) { "User ID required" }
        if (!isCloudAuthenticated(userId)) {
            emit(loadLocalDemoPreferences(userId))
            return@flow
        }
        val path = "users/$userId/voicePreferences/default"
        emitAll(
            db.collection("users").document(userId).collection("voicePreferences")
                .document("default")
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            VoicePreferencesDoc::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val toLog = firestoreError ?: (error as? Exception)
                    if (toLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(toLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun enhanceScript(
        rawScript: String,
        intensity: EnhanceIntensity,
        addSoundEffects: Boolean,
        selectedVoice: VoiceProfile,
        pureHaryanviTouch: Boolean = false,
    ): Result<SmartEnhanceResult> = withContext(Dispatchers.IO) {
        enhanceService.enhanceScript(
            rawScript = rawScript,
            intensity = intensity,
            addSoundEffects = addSoundEffects,
            selectedLanguageHint = selectedVoice.languageTag,
            pureHaryanviTouch = pureHaryanviTouch,
        )
    }

    suspend fun translateScript(
        script: String,
        targetLanguage: String,
    ): Result<TextTransformResult> = withContext(Dispatchers.IO) {
        enhanceService.translateScript(
            script = script,
            targetLanguage = targetLanguage,
        )
    }

    suspend fun generateLiveAgentText(
        userPrompt: String,
        preferredLanguage: String,
    ): Result<TextTransformResult> = withContext(Dispatchers.IO) {
        enhanceService.generateLiveAgentText(
            userPromptInput = userPrompt,
            preferredLanguage = preferredLanguage,
        )
    }

    suspend fun transcribeVideoForCaptions(
        videoUri: Uri,
        languageHint: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        val groqConfig = quotaManager.getGroqSlotConfig()
        if (!groqConfig.isConfigured) {
            return@withContext Result.failure(
                IllegalStateException("GROQ_API_KEY is not set in Server Secrets. Add GROQ_API_KEY in AI Studio Secrets for free Whisper auto-captions.")
            )
        }
        val readyGroq = quotaManager.getReadyGroqSlotOrNull()
            ?: return@withContext Result.failure(
                IllegalStateException("Groq API is disabled or cooling down. Enable Groq in Settings or wait for cooldown.")
            )

        val extracted = VideoAudioExtractor.extractAudioForWhisper(appContext, videoUri)
        val audioFile = extracted.getOrElse { return@withContext Result.failure(it) }
        try {
            val transcript = GroqApiClient.transcribeWithGroqWhisper(
                apiKey = readyGroq.apiKey,
                mediaFile = audioFile,
                languageHint = languageHint,
            )
            quotaManager.recordSuccess(
                slotId = readyGroq.id,
                charsProcessed = transcript.length,
                isAudioClipGeneration = false,
                modelUsed = GroqApiClient.GROQ_WHISPER_MODEL,
            )
            Result.success(transcript)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpApiException) {
            if (e.isRateLimit429) quotaManager.markRateLimited429(readyGroq.id, e.message)
            else if (e.isAuthInvalid) quotaManager.markInvalid(readyGroq.id, e.message)
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            audioFile.delete()
        }
    }

    suspend fun transcribeVideoTimedForCaptions(
        videoUri: Uri,
        languageMode: com.example.video.CaptionLanguageMode,
        durationMs: Long,
    ): Result<GroqApiClient.TimedTranscriptResult> = withContext(Dispatchers.IO) {
        val extracted = VideoAudioExtractor.extractAudioForWhisper(appContext, videoUri)
        val audioFile = extracted.getOrElse { return@withContext Result.failure(it) }
        try {
            val readyGroq = quotaManager.getReadyGroqSlotOrNull()
            if (readyGroq != null) {
                try {
                    val timed = GroqApiClient.transcribeWithGroqWhisperTimed(
                        apiKey = readyGroq.apiKey,
                        mediaFile = audioFile,
                        languageMode = languageMode,
                    )
                    quotaManager.recordSuccess(
                        slotId = readyGroq.id,
                        charsProcessed = timed.fullText.length,
                        isAudioClipGeneration = false,
                        modelUsed = GroqApiClient.GROQ_WHISPER_MODEL,
                    )
                    return@withContext Result.success(timed)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpApiException) {
                    if (e.isRateLimit429) quotaManager.markRateLimited429(readyGroq.id, e.message)
                    else if (e.isAuthInvalid) quotaManager.markInvalid(readyGroq.id, e.message)
                    Log.w(TAG, "Groq Whisper timed captions failed, falling back to Gemini Flash Audio", e)
                } catch (e: Exception) {
                    Log.w(TAG, "Groq Whisper error, falling back to Gemini Flash Audio", e)
                }
            }

            // Fallback: Gemini Flash Audio (gemini-3.5-flash-lite)
            val geminiCaptions = com.example.video.GeminiFlashCaptionService(quotaManager)
            val timed = geminiCaptions.transcribeAudioTimed(
                audioFile = audioFile,
                languageMode = languageMode,
                durationMs = durationMs,
            )
            Result.success(timed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            audioFile.delete()
        }
    }

    suspend fun testApiKeySlot(slotId: String): Result<String> = withContext(Dispatchers.IO) {
        val allSlots = quotaManager.getAllGeminiSlotConfigs() +
            quotaManager.getGroqSlotConfig() +
            quotaManager.getHfSlotConfig()
        val target = allSlots.firstOrNull { it.id == slotId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown API key slot"))

        quotaManager.markTesting(slotId, testing = true)
        enhanceService.testKeySlot(target)
    }

    // ==================== PHASE 4: VOICE CLONING & STUDIO TOOLS ====================

    fun observeClonedVoices(userId: String): Flow<List<ClonedVoiceEntity>> =
        localDb.clonedVoiceDao().observeByUser(userId)

    fun observeGeneratedSfx(userId: String): Flow<List<GeneratedSfxEntity>> =
        localDb.generatedSfxDao().observeByUser(userId)

    fun createDraftRecordingFile(): File =
        File(appContext.cacheDir, "clone_mic_draft_${System.currentTimeMillis()}.wav")

    suspend fun importAudioUriAsNormalizedWav(
        uri: Uri,
        fileNamePrefix: String,
    ): Result<Pair<File, VoiceSampleQualityReport>> = withContext(Dispatchers.IO) {
        val destFile = File(studioWorkDir, "${fileNamePrefix}_${System.currentTimeMillis()}.wav")
        val decoded = AudioDecoderHelper.decodeAudioUriToNormalizedWav(appContext, uri, destFile)
        decoded.map { wavFile ->
            val report = VoiceSampleQualityAnalyzer.analyzeWavBytes(wavFile.readBytes())
            wavFile to report
        }
    }

    suspend fun analyzeWavFile(wavFile: File): VoiceSampleQualityReport = withContext(Dispatchers.IO) {
        if (!wavFile.exists()) {
            VoiceSampleQualityAnalyzer.analyzePcmQuality(FloatArray(0), 24000)
        } else {
            VoiceSampleQualityAnalyzer.analyzeWavBytes(wavFile.readBytes())
        }
    }

    suspend fun saveClonedVoiceProfile(
        sessionUid: String,
        name: String,
        spacePresetId: String,
        customSpaceUrl: String,
        languageCode: String,
        sampleWavFile: File,
        qualityReport: VoiceSampleQualityReport,
        lastOutputFile: File? = null,
        lastText: String = "",
    ): Result<ClonedVoiceEntity> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
        val cleanName = name.trim().take(60)
        if (cleanName.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a name for this voice profile."))
        }
        if (!sampleWavFile.exists() || sampleWavFile.length() <= 44L) {
            return@withContext Result.failure(IllegalArgumentException("Record or upload a voice sample first."))
        }

        val id = "cv_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val permSample = File(cloneSamplesDir, "${uid}_${id}_ref.wav")
        if (sampleWavFile.canonicalPath != permSample.canonicalPath) {
            sampleWavFile.copyTo(permSample, overwrite = true)
        }
        if (!permSample.exists() || permSample.length() <= 44L) {
            return@withContext Result.failure(IllegalStateException("Could not copy voice sample into permanent storage."))
        }

        val permOutPath = if (lastOutputFile != null && lastOutputFile.exists()) {
            val outCopy = File(cloneOutputsDir, "${uid}_${id}_out.wav")
            if (lastOutputFile.canonicalPath != outCopy.canonicalPath) {
                lastOutputFile.copyTo(outCopy, overwrite = true)
            }
            outCopy.absolutePath
        } else {
            null
        }

        val entity = ClonedVoiceEntity(
            id = id,
            userId = uid,
            name = cleanName,
            spacePresetId = spacePresetId,
            customSpaceUrl = customSpaceUrl.trim(),
            languageCode = languageCode,
            sampleFilePath = permSample.absolutePath,
            sampleDurationSec = qualityReport.durationSec,
            sampleRmsDb = qualityReport.rmsDb,
            sampleQualityStatus = qualityReport.status.name,
            lastOutputFilePath = permOutPath,
            lastSynthesizedText = lastText.take(2000),
            createdAtMs = System.currentTimeMillis(),
        )
        localDb.clonedVoiceDao().upsert(entity)
        Result.success(entity)
    }

    suspend fun renameClonedVoice(id: String, newName: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = newName.trim().take(60)
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Voice name cannot be empty."))
        }
        localDb.clonedVoiceDao().renameById(id, clean)
        Result.success(clean)
    }

    suspend fun synthesizeClonedSpeech(
        sessionUid: String,
        spaceUrlOrSlug: String,
        referenceWavFile: File,
        targetText: String,
        language: CloneLanguageOption,
        referenceTranscript: String = "",
        savedVoiceId: String? = null,
    ): Result<File> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        val hfSlot = quotaManager.getHfSlotConfig()
        val hfToken = quotaManager.getReadyHfTokenOrNull() ?: hfSlot.apiKey
        if (hfToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("HF_TOKEN is not set in Server Secrets. Add HF_TOKEN in AI Studio Secrets for real Gradio voice cloning.")
            )
        }

        try {
            val wavBytes = HuggingFaceGradioClient.cloneVoiceWithSpace(
                spaceUrlOrSlug = spaceUrlOrSlug,
                hfToken = hfToken,
                referenceWavFile = referenceWavFile,
                targetText = targetText,
                language = language,
                referenceTranscript = referenceTranscript,
                tempCacheDir = appContext.cacheDir,
            )

            val outId = savedVoiceId ?: "tmp_${System.currentTimeMillis()}"
            val outFile = File(cloneOutputsDir, "${uid}_${outId}_${System.currentTimeMillis()}.wav")
            outFile.writeBytes(wavBytes)

            quotaManager.recordSuccess(
                slotId = hfSlot.id,
                charsProcessed = targetText.length,
                isAudioClipGeneration = true,
            )

            if (savedVoiceId != null) {
                localDb.clonedVoiceDao().getById(savedVoiceId)?.let { existing ->
                    localDb.clonedVoiceDao().upsert(
                        existing.copy(
                            lastOutputFilePath = outFile.absolutePath,
                            lastSynthesizedText = targetText.take(2000),
                        )
                    )
                }
            }
            Result.success(outFile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpApiException) {
            if (e.isRateLimit429) quotaManager.markRateLimited429(hfSlot.id, e.message)
            else if (e.isAuthInvalid) quotaManager.markInvalid(hfSlot.id, e.message)
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "synthesizeClonedSpeech failed", e)
            Result.failure(e)
        }
    }

    suspend fun deleteClonedVoice(sessionUid: String, id: String) = withContext(Dispatchers.IO) {
        val existing = localDb.clonedVoiceDao().getById(id)
        if (existing != null) {
            File(existing.sampleFilePath).delete()
            existing.lastOutputFilePath?.let { File(it).delete() }
        }
        localDb.clonedVoiceDao().deleteByIdAnyUser(id)
    }

    suspend fun generateAiSfxVariations(
        sessionUid: String,
        spaceUrlOrSlug: String,
        spaceLabel: String,
        prompt: String,
        durationSec: Float,
    ): Result<List<GeneratedSfxEntity>> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        val hfSlot = quotaManager.getHfSlotConfig()
        val hfToken = quotaManager.getReadyHfTokenOrNull() ?: hfSlot.apiKey
        if (hfToken.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("HF_TOKEN is not set in Server Secrets. Add HF_TOKEN in AI Studio Secrets for AI Sound Effects.")
            )
        }

        try {
            val variations = HuggingFaceGradioClient.generateAiSoundEffectsVariations(
                spaceUrlOrSlug = spaceUrlOrSlug,
                hfToken = hfToken,
                prompt = prompt,
                durationSeconds = durationSec,
                tempCacheDir = appContext.cacheDir,
            )

            val saved = variations.map { v ->
                val id = "sfx_${UUID.randomUUID().toString().replace("-", "").take(14)}"
                val file = File(aiSfxCacheDir, "${uid}_${id}_v${v.variationIndex}.wav")
                file.writeBytes(v.wavBytes)
                val entity = GeneratedSfxEntity(
                    id = id,
                    userId = uid,
                    prompt = prompt.trim().take(400),
                    durationSec = durationSec.coerceIn(2f, 10f),
                    spaceLabel = spaceLabel,
                    variationIndex = v.variationIndex,
                    seed = v.seed,
                    localFilePath = file.absolutePath,
                    createdAtMs = System.currentTimeMillis(),
                )
                localDb.generatedSfxDao().upsert(entity)
                entity
            }

            quotaManager.recordSuccess(
                slotId = hfSlot.id,
                charsProcessed = prompt.length,
                isAudioClipGeneration = true,
            )
            Result.success(saved)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpApiException) {
            if (e.isRateLimit429) quotaManager.markRateLimited429(hfSlot.id, e.message)
            else if (e.isAuthInvalid) quotaManager.markInvalid(hfSlot.id, e.message)
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "generateAiSfxVariations failed", e)
            Result.failure(e)
        }
    }

    suspend fun deleteGeneratedSfx(sessionUid: String, id: String) = withContext(Dispatchers.IO) {
        localDb.generatedSfxDao().getById(sessionUid, id)?.let { File(it.localFilePath).delete() }
        localDb.generatedSfxDao().deleteById(sessionUid, id)
    }

    suspend fun getInstantStudioSfxFile(type: SfxType): File = withContext(Dispatchers.IO) {
        sfxEngine.getOrCreateSfxWavFile(type, 24000)
    }

    suspend fun cleanVoiceAudioFile(
        sourceFile: File,
        noiseReduction: Float,
        bassGainDb: Float,
        clarityGainDb: Float,
        compressorStrength: Float,
    ): Result<Pair<File, Long>> = withContext(Dispatchers.IO) {
        try {
            if (!sourceFile.exists() || sourceFile.length() <= 44L) {
                return@withContext Result.failure(IllegalArgumentException("Select a valid audio source first."))
            }
            val normalizedSourceBytes = AudioDecoderHelper.decodeAudioFileToNormalizedWavBytes(sourceFile).getOrThrow()
            val (cleanedBytes, durMs) = StudioAudioProcessor.cleanVoiceAudio(
                rawWavBytes = normalizedSourceBytes,
                noiseReductionStrength = noiseReduction,
                bassGainDb = bassGainDb,
                clarityGainDb = clarityGainDb,
                compressorStrength = compressorStrength,
            )
            val outFile = File(studioWorkDir, "cleaned_${System.currentTimeMillis()}.wav")
            outFile.writeBytes(cleanedBytes)
            Result.success(outFile to durMs)
        } catch (e: Exception) {
            Log.e(TAG, "cleanVoiceAudioFile failed", e)
            Result.failure(e)
        }
    }

    suspend fun mixVoiceWithMusicFiles(
        voiceFile: File,
        musicFile: File,
        musicVolume: Float,
        autoDuckingEnabled: Boolean,
        duckDepth: Float,
    ): Result<Pair<File, Long>> = withContext(Dispatchers.IO) {
        try {
            if (!voiceFile.exists() || !musicFile.exists()) {
                return@withContext Result.failure(IllegalArgumentException("Select both a voice track and background music first."))
            }
            val voiceBytes = AudioDecoderHelper.decodeAudioFileToNormalizedWavBytes(voiceFile).getOrThrow()
            val musicBytes = AudioDecoderHelper.decodeAudioFileToNormalizedWavBytes(musicFile).getOrThrow()
            val (mixedBytes, durMs) = StudioAudioProcessor.mixVoiceWithMusicAutoDuck(
                voiceWavBytes = voiceBytes,
                musicWavBytes = musicBytes,
                musicBaseVolume = musicVolume,
                autoDuckingEnabled = autoDuckingEnabled,
                duckDepth = duckDepth,
            )
            val outFile = File(studioWorkDir, "mix_${System.currentTimeMillis()}.wav")
            outFile.writeBytes(mixedBytes)
            Result.success(outFile to durMs)
        } catch (e: Exception) {
            Log.e(TAG, "mixVoiceWithMusicFiles failed", e)
            Result.failure(e)
        }
    }

    fun setGroqRoutingEnabled(enabled: Boolean) = quotaManager.setGroqEnabled(enabled)
    fun syncActiveTtsModel(modelId: String) = quotaManager.setActiveModels(ttsModel = modelId)

    // ==================== PHASE 6: PRO STUDIO PERSISTENCE ====================

    fun observeDesignedVoices(userId: String): Flow<List<DesignedVoiceEntity>> =
        localDb.designedVoiceDao().observeByUser(userId)

    suspend fun saveDesignedVoice(
        sessionUid: String,
        candidate: com.example.studio.VoiceDesignerCandidate,
        customName: String,
        age: com.example.studio.DesignerAgeGroup,
        gender: com.example.studio.DesignerGenderOption,
        accent: com.example.studio.DesignerAccentOption,
        style: com.example.studio.DesignerStyleOption,
        promptText: String,
    ): Result<DesignedVoiceEntity> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
        val cleanName = customName.trim().take(60)
        if (cleanName.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a name for this designed voice."))
        }
        val id = "dv_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val permFile = File(designedVoicesDir, "${uid}_${id}.wav")
        val src = candidate.previewWavFile
        if (src != null && src.exists()) {
            src.copyTo(permFile, overwrite = true)
        }

        val entity = DesignedVoiceEntity(
            id = id,
            userId = uid,
            name = cleanName,
            ageGroup = age.label,
            genderLabel = gender.label,
            accentTag = accent.label,
            styleTag = style.label,
            promptDescription = promptText.trim().take(400),
            prebuiltVoiceName = candidate.prebuiltVoiceName,
            languageCode = candidate.languageCode,
            styleInstruction = candidate.styleInstruction,
            sampleText = candidate.sampleText,
            bassGainDb = candidate.bassGainDb,
            clarityGainDb = candidate.clarityGainDb,
            sampleWavPath = permFile.absolutePath,
            createdAtMs = System.currentTimeMillis(),
        )
        localDb.designedVoiceDao().upsert(entity)
        Result.success(entity)
    }

    suspend fun deleteDesignedVoice(sessionUid: String, id: String) = withContext(Dispatchers.IO) {
        localDb.designedVoiceDao().getById(sessionUid, id)?.let { File(it.sampleWavPath).delete() }
        localDb.designedVoiceDao().deleteById(sessionUid, id)
    }

    fun observeLongFormProjects(userId: String): Flow<List<LongFormProjectEntity>> =
        localDb.longFormProjectDao().observeByUser(userId)

    suspend fun upsertLongFormProject(
        sessionUid: String,
        projectId: String?,
        title: String,
        rawScript: String,
        paragraphs: List<com.example.studio.LongFormParagraphBlock>,
        mergedFile: File?,
        mergedDurationMs: Long,
    ): Result<LongFormProjectEntity> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
        val id = projectId ?: "lfp_${UUID.randomUUID().toString().replace("-", "").take(14)}"
        val entity = LongFormProjectEntity(
            id = id,
            userId = uid,
            title = title.trim().ifBlank { "Untitled Audiobook" }.take(80),
            rawScript = rawScript,
            paragraphsJson = com.example.studio.LongFormParagraphSplitter.toJson(paragraphs),
            mergedAudioPath = mergedFile?.takeIf { it.exists() }?.absolutePath,
            mergedDurationMs = mergedDurationMs,
            updatedAtMs = System.currentTimeMillis(),
        )
        localDb.longFormProjectDao().upsert(entity)
        Result.success(entity)
    }

    suspend fun deleteLongFormProject(sessionUid: String, projectId: String) = withContext(Dispatchers.IO) {
        localDb.longFormProjectDao().getById(sessionUid, projectId)?.let { proj ->
            proj.mergedAudioPath?.let { File(it).delete() }
            com.example.studio.LongFormParagraphSplitter.fromJson(proj.paragraphsJson).forEach { block ->
                block.renderedWavPath?.let { File(it).delete() }
            }
        }
        localDb.longFormProjectDao().deleteById(sessionUid, projectId)
    }

    /**
     * One-time record & permanent lock:
     * 1. Check local Room + disk file -> 0 API
     * 2. If cloud authenticated, check Firestore voiceSamples/{voiceId} -> 0 API
     * 3. Only if absent -> synthesize once via Gemini Flash TTS, master locally,
     *    save permanently to local disk + Room (and Firestore when Google-signed-in).
     */
    suspend fun getOrRecordVoiceSample(
        sessionUid: String,
        voice: VoiceProfile,
        bassGainDb: Float,
        clarityGainDb: Float,
        normalizeVolume: Boolean,
        preferredModel: String,
    ): Result<SampleFetchResult> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
        ensureSampleCacheVersionUpToDate()
        val cloudActive = isCloudAuthenticated(uid)
        val versionedDocId = "${voice.id}_v$VOICE_SAMPLE_CACHE_VERSION"
        val docPath = "users/$uid/voiceSamples/$versionedDocId"

        try {
            // 0a. Cloned Voice permanent sample preview -> 0 API
            if (voice.id.startsWith("cv_")) {
                val cv = localDb.clonedVoiceDao().getById(voice.id)
                val cvFile = cv?.sampleFilePath?.let { File(it) }
                if (cvFile != null && cvFile.exists() && cvFile.length() > 44L) {
                    return@withContext Result.success(
                        SampleFetchResult(
                            file = cvFile,
                            durationMs = StudioAudioProcessor.computeDurationMs(cvFile).coerceAtLeast(300L),
                            fromCache = true,
                            modelUsed = "My Cloned Voice (0 API)",
                        )
                    )
                } else {
                    return@withContext Result.failure(
                        IllegalStateException("Saved audio sample for '${voice.nameEn}' was not found on device.")
                    )
                }
            }

            // 0b. Designed Voice local preview check -> 0 API
            if (voice.id.startsWith("dv_")) {
                val dv = localDb.designedVoiceDao().getById(uid, voice.id)
                val dvFile = dv?.sampleWavPath?.let { File(it) }
                if (dvFile != null && dvFile.exists() && dvFile.length() > 44L) {
                    return@withContext Result.success(
                        SampleFetchResult(
                            file = dvFile,
                            durationMs = StudioAudioProcessor.computeDurationMs(dvFile),
                            fromCache = true,
                            modelUsed = "Designed Voice",
                        )
                    )
                }
            }

            // 1. Local disk + Room check
            val localRecord = localDb.savedSampleDao().getByVoiceId(uid, voice.id)
            if (localRecord != null) {
                val localFile = File(localRecord.localFilePath)
                if (localFile.exists() && localFile.length() > 44L) {
                    return@withContext Result.success(
                        SampleFetchResult(
                            file = localFile,
                            durationMs = localRecord.durationMs,
                            fromCache = true,
                            modelUsed = localRecord.modelUsed,
                        )
                    )
                }
            }

            // 2. Cloud Firestore check (only versioned v2 docs when Google-authenticated)
            val docRef = if (cloudActive) {
                db.collection("users").document(uid)
                    .collection("voiceSamples").document(versionedDocId)
            } else {
                null
            }

            if (docRef != null) {
                val remoteSnap = try {
                    docRef.get().await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    handleFirestoreError(e, OperationType.GET, docPath)
                    null
                }

                if (remoteSnap != null && remoteSnap.exists()) {
                    val remoteDoc = remoteSnap.toObject(
                        VoiceSampleDoc::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                    if (remoteDoc != null && remoteDoc.audioBase64.isNotBlank()) {
                        val file = materializeSampleDocLocally(uid, remoteDoc)
                        if (file != null && file.exists()) {
                            return@withContext Result.success(
                                SampleFetchResult(
                                    file = file,
                                    durationMs = remoteDoc.durationMs,
                                    fromCache = true,
                                    modelUsed = remoteDoc.modelUsed,
                                )
                            )
                        }
                    }
                }
            }

            // 3. First-time generation via Gemini Flash TTS
            val synth = ttsService.synthesizeSingle(
                text = voice.sampleText,
                voice = voice,
                customStyle = "",
                speed = 1.0f,
                preferredModel = preferredModel,
            )

            // Apply studio warmth & per-voice timbre trims consistently to previews
            val sampleBass = if (normalizeVolume || bassGainDb > 0.05f) {
                val base = if (voice.category == VoiceCategory.HARYANVI) bassGainDb.coerceAtLeast(2.6f) else bassGainDb
                (base + voice.bassTrimDb).coerceIn(0f, 7.0f)
            } else {
                0f
            }
            val sampleClarity = if (normalizeVolume || clarityGainDb > 0.05f) {
                val base = if (voice.category == VoiceCategory.HARYANVI) clarityGainDb.coerceAtLeast(2.4f) else clarityGainDb
                (base + voice.clarityTrimDb).coerceIn(0f, 6.5f)
            } else {
                0f
            }

            val (masteredWav, durationMs) = StudioAudioProcessor.masterWav(
                rawWavBytes = synth.wavBytes,
                bassGainDb = sampleBass,
                clarityGainDb = sampleClarity,
                normalizeVolume = normalizeVolume,
            )

            val wavFile = File(samplesDir, "${uid}_${voice.id}_v${VOICE_SAMPLE_CACHE_VERSION}.wav")
            wavFile.writeBytes(masteredWav)

            // Save locally in Room immediately
            localDb.savedSampleDao().upsert(
                SavedSampleEntity(
                    voiceId = voice.id,
                    userId = uid,
                    voiceName = voice.nameEn,
                    modelUsed = synth.modelUsed,
                    sampleText = voice.sampleText,
                    localFilePath = wavFile.absolutePath,
                    mimeType = "audio/wav",
                    durationMs = durationMs,
                    locked = true,
                    createdAtMs = System.currentTimeMillis(),
                )
            )

            if (docRef != null) {
                var uploadMime = "audio/wav"
                var uploadBase64 = Base64.encodeToString(masteredWav, Base64.NO_WRAP)
                if (uploadBase64.length > MAX_FIRESTORE_BASE64_CHARS) {
                    val m4aTmp = File(appContext.cacheDir, "tmp_sample_${voice.id}.m4a")
                    val encoded = StudioAudioProcessor.encodeWavToM4aFile(masteredWav, m4aTmp)
                    if (encoded && m4aTmp.exists()) {
                        val m4aB64 = Base64.encodeToString(m4aTmp.readBytes(), Base64.NO_WRAP)
                        if (m4aB64.length <= MAX_FIRESTORE_BASE64_CHARS) {
                            uploadMime = "audio/mp4"
                            uploadBase64 = m4aB64
                        }
                        m4aTmp.delete()
                    }
                }

                if (uploadBase64.length <= MAX_FIRESTORE_BASE64_CHARS) {
                    val payload = mapOf(
                        "userId" to uid,
                        "voiceId" to voice.id,
                        "voiceName" to voice.nameEn.take(120),
                        "modelUsed" to synth.modelUsed.take(80),
                        "sampleText" to voice.sampleText.take(1000),
                        "mimeType" to uploadMime,
                        "audioBase64" to uploadBase64,
                        "durationMs" to durationMs.coerceIn(0L, 120_000L),
                        "locked" to true,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                    try {
                        docRef.set(payload).await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        handleFirestoreError(e, OperationType.CREATE, docPath)
                    }
                }
            }

            Result.success(
                SampleFetchResult(
                    file = wavFile,
                    durationMs = durationMs,
                    fromCache = false,
                    modelUsed = synth.modelUsed,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "getOrRecordVoiceSample failed for ${voice.id}", e)
            Result.failure(e)
        }
    }

    suspend fun generateAndSaveSpeech(
        sessionUid: String,
        scriptText: String,
        voice: VoiceProfile,
        customStyle: String,
        speed: Float,
        preferredModel: String,
        quotaSaverSingleCall: Boolean,
        masteringPreset: MasteringPreset,
        bassGainDb: Float,
        clarityGainDb: Float,
        normalizeVolume: Boolean,
    ): Result<SpeechGenerationOutput> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        val rawInput = scriptText.trim().take(6000)
        if (rawInput.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Please enter a script first."))
        }

        val plan = ScriptTagParser.parseForSynthesis(
            script = rawInput,
            baseVoiceStyle = voice.styleInstruction,
            customStyle = customStyle,
            speed = speed,
        )
        if (plan.segments.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Please include spoken text in your script."))
        }

        val cacheKey = computeSpeechCacheKey(
            rawInput = rawInput,
            voiceId = voice.id,
            prebuiltVoiceName = voice.prebuiltVoiceName,
            customStyle = customStyle.trim(),
            speed = speed,
            preferredModel = preferredModel,
            quotaSaverSingleCall = quotaSaverSingleCall,
            masteringPreset = masteringPreset.name,
            bassGainDb = bassGainDb,
            clarityGainDb = clarityGainDb,
            normalizeVolume = normalizeVolume,
        )
        val cachedSpeechFile = File(speechCacheDir, "$cacheKey.wav")

        try {
            val masteredWav: ByteArray
            val durationMs: Long
            val resolvedModelUsed: String

            if (cachedSpeechFile.exists() && cachedSpeechFile.length() > 44L) {
                masteredWav = cachedSpeechFile.readBytes()
                durationMs = StudioAudioProcessor.computeDurationMs(cachedSpeechFile).coerceAtLeast(300L)
                resolvedModelUsed = if (voice.id.startsWith("cv_")) "HF Clone (Cached • 0 API)" else "Gemini Flash TTS (Cached • 0 API)"
            } else if (voice.id.startsWith("cv_")) {
                // Saved Personal Cloned Voice -> synthesize directly via Hugging Face Voice Cloning engine
                val cloned = localDb.clonedVoiceDao().getById(voice.id)
                    ?: return@withContext Result.failure(
                        IllegalStateException("Cloned voice '${voice.nameEn}' no longer exists in your library.")
                    )
                val refSample = File(cloned.sampleFilePath)
                if (!refSample.exists() || refSample.length() <= 44L) {
                    return@withContext Result.failure(
                        IllegalStateException("Saved audio sample for '${cloned.name}' is missing. Please re-save it in the Clone tab.")
                    )
                }
                val hfSlot = quotaManager.getHfSlotConfig()
                val hfToken = quotaManager.getReadyHfTokenOrNull() ?: hfSlot.apiKey
                if (hfToken.isBlank()) {
                    return@withContext Result.failure(
                        IllegalStateException("HF_TOKEN is not set in Server Secrets. Add HF_TOKEN in AI Studio Secrets to synthesize with your cloned voice.")
                    )
                }
                val preset = VoiceCloneSpacePreset.entries.firstOrNull { it.id == cloned.spacePresetId }
                    ?: VoiceCloneSpacePreset.CHATTERBOX_MULTILINGUAL
                val spaceUrl = if (preset == VoiceCloneSpacePreset.CUSTOM && cloned.customSpaceUrl.isNotBlank()) {
                    cloned.customSpaceUrl
                } else {
                    preset.defaultUrl
                }
                val cloneLang = CloneLanguageOption.entries.firstOrNull {
                    it.code.equals(cloned.languageCode, ignoreCase = true)
                } ?: CloneLanguageOption.HINDI
                val spokenText = ScriptTagParser.scrubAllTagsForPlainSpeech(rawInput).ifBlank { rawInput }

                val clonedRawWav = try {
                    HuggingFaceGradioClient.cloneVoiceWithSpace(
                        spaceUrlOrSlug = spaceUrl,
                        hfToken = hfToken,
                        referenceWavFile = refSample,
                        targetText = spokenText,
                        language = cloneLang,
                        referenceTranscript = "",
                        tempCacheDir = appContext.cacheDir,
                    )
                } catch (e: HttpApiException) {
                    if (e.isRateLimit429) quotaManager.markRateLimited429(hfSlot.id, e.message)
                    else if (e.isAuthInvalid) quotaManager.markInvalid(hfSlot.id, e.message)
                    throw e
                }
                quotaManager.recordSuccess(
                    slotId = hfSlot.id,
                    charsProcessed = spokenText.length,
                    isAudioClipGeneration = true,
                )

                val assembledWav = StudioAudioProcessor.assembleSingleCallTrack(
                    rawWavBytes = clonedRawWav,
                    plan = plan,
                    sfxEngine = sfxEngine,
                )
                val (processedWav, durMs) = StudioAudioProcessor.masterWav(
                    rawWavBytes = assembledWav,
                    bassGainDb = bassGainDb,
                    clarityGainDb = clarityGainDb,
                    normalizeVolume = normalizeVolume,
                )
                masteredWav = processedWav
                durationMs = durMs
                resolvedModelUsed = "HF Clone (${preset.label})"
                runCatching { cachedSpeechFile.writeBytes(masteredWav) }
                runCatching {
                    val outCopy = File(cloneOutputsDir, "${uid}_${cloned.id}_${System.currentTimeMillis()}.wav")
                    outCopy.writeBytes(masteredWav)
                    localDb.clonedVoiceDao().upsert(
                        cloned.copy(
                            lastOutputFilePath = outCopy.absolutePath,
                            lastSynthesizedText = spokenText.take(2000),
                        )
                    )
                }
            } else {
                val synth = ttsService.synthesizeFromPlan(
                    plan = plan,
                    voice = voice,
                    quotaSaverSingleCall = quotaSaverSingleCall,
                    preferredModel = preferredModel,
                )

                // Assemble real silence pauses + mix Reels/Natural SFX locally (0 extra Gemini quota)
                val assembledWav = if (synth.wavParts.size <= 1) {
                    StudioAudioProcessor.assembleSingleCallTrack(
                        rawWavBytes = synth.wavParts.first(),
                        plan = plan,
                        sfxEngine = sfxEngine,
                    )
                } else {
                    StudioAudioProcessor.assembleSegmentedTrack(
                        segmentWavs = synth.wavParts,
                        plan = plan,
                        sfxEngine = sfxEngine,
                    )
                }

                // Give Haryanvi & character voices rich studio depth & vocal presence unless user chose Natural Raw
                val effectiveBass = if (masteringPreset != MasteringPreset.RAW) {
                    val base = if (voice.category == VoiceCategory.HARYANVI) bassGainDb.coerceAtLeast(2.6f) else bassGainDb
                    (base + voice.bassTrimDb).coerceIn(0f, 7.0f)
                } else {
                    0f
                }
                val effectiveClarity = if (masteringPreset != MasteringPreset.RAW) {
                    val base = if (voice.category == VoiceCategory.HARYANVI) clarityGainDb.coerceAtLeast(2.4f) else clarityGainDb
                    (base + voice.clarityTrimDb).coerceIn(0f, 6.5f)
                } else {
                    0f
                }

                val (processedWav, durMs) = StudioAudioProcessor.masterWav(
                    rawWavBytes = assembledWav,
                    bassGainDb = effectiveBass,
                    clarityGainDb = effectiveClarity,
                    normalizeVolume = normalizeVolume,
                )
                masteredWav = processedWav
                durationMs = durMs
                resolvedModelUsed = synth.modelUsed
                runCatching { cachedSpeechFile.writeBytes(masteredWav) }
            }

            val historyId = "sp_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val wavFile = File(historyDir, "${uid}_${historyId}.wav")
            wavFile.writeBytes(masteredWav)

            val styleSummary = customStyle.trim().ifBlank { voice.styleTagEn }.take(300)

            persistHistoryRecord(
                uid = uid,
                historyId = historyId,
                voiceId = voice.id,
                voiceName = voice.nameEn,
                languageLabel = voice.languageTag,
                styleLabel = styleSummary,
                scriptText = rawInput,
                dialogueMode = false,
                speakerTwoId = null,
                speakerTwoName = null,
                modelUsed = resolvedModelUsed,
                speed = speed,
                masteringPreset = masteringPreset.name,
                wavFile = wavFile,
                masteredWavBytes = masteredWav,
                durationMs = durationMs,
            )

            Result.success(
                SpeechGenerationOutput(
                    historyId = historyId,
                    file = wavFile,
                    durationMs = durationMs,
                    modelUsed = resolvedModelUsed,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "generateAndSaveSpeech failed", e)
            Result.failure(e)
        }
    }

    suspend fun generateAndSaveDialogue(
        sessionUid: String,
        turns: List<DialogueTurn>,
        speakerOne: VoiceProfile,
        speakerTwo: VoiceProfile,
        customStyle: String,
        speed: Float,
        preferredModel: String,
        masteringPreset: MasteringPreset,
        bassGainDb: Float,
        clarityGainDb: Float,
        normalizeVolume: Boolean,
    ): Result<SpeechGenerationOutput> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        val cleanTurns = turns.filter { it.text.isNotBlank() }
        if (cleanTurns.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Please enter at least one dialogue line."))
        }

        try {
            val synth = ttsService.synthesizeDialogue(
                turns = cleanTurns.map { it.speakerIndex to it.text },
                speakerOne = speakerOne,
                speakerTwo = speakerTwo,
                customStyle = customStyle,
                speed = speed,
                preferredModel = preferredModel,
            )

            val (masteredWav, durationMs) = StudioAudioProcessor.masterWav(
                rawWavBytes = synth.wavBytes,
                bassGainDb = bassGainDb,
                clarityGainDb = clarityGainDb,
                normalizeVolume = normalizeVolume,
            )

            val historyId = "dlg_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            val wavFile = File(historyDir, "${uid}_${historyId}.wav")
            wavFile.writeBytes(masteredWav)

            val formattedTranscript = cleanTurns.joinToString("\n") { turn ->
                val label = if (turn.speakerIndex == 1) speakerOne.nameEn else speakerTwo.nameEn
                "$label: ${turn.text.trim()}"
            }.take(6000)

            val styleSummary = customStyle.trim().ifBlank {
                "${speakerOne.styleTagEn} × ${speakerTwo.styleTagEn}"
            }.take(300)

            persistHistoryRecord(
                uid = uid,
                historyId = historyId,
                voiceId = speakerOne.id,
                voiceName = "${speakerOne.nameEn} & ${speakerTwo.nameEn}",
                languageLabel = if (speakerOne.languageTag == speakerTwo.languageTag) speakerOne.languageTag else "${speakerOne.languageTag}/${speakerTwo.languageTag}",
                styleLabel = styleSummary,
                scriptText = formattedTranscript,
                dialogueMode = true,
                speakerTwoId = speakerTwo.id,
                speakerTwoName = speakerTwo.nameEn,
                modelUsed = synth.modelUsed,
                speed = speed,
                masteringPreset = masteringPreset.name,
                wavFile = wavFile,
                masteredWavBytes = masteredWav,
                durationMs = durationMs,
            )

            Result.success(
                SpeechGenerationOutput(
                    historyId = historyId,
                    file = wavFile,
                    durationMs = durationMs,
                    modelUsed = synth.modelUsed,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "generateAndSaveDialogue failed", e)
            Result.failure(e)
        }
    }

    private suspend fun persistHistoryRecord(
        uid: String,
        historyId: String,
        voiceId: String,
        voiceName: String,
        languageLabel: String,
        styleLabel: String,
        scriptText: String,
        dialogueMode: Boolean,
        speakerTwoId: String?,
        speakerTwoName: String?,
        modelUsed: String,
        speed: Float,
        masteringPreset: String,
        wavFile: File,
        masteredWavBytes: ByteArray,
        durationMs: Long,
    ) {
        localDb.speechHistoryDao().upsert(
            SpeechHistoryEntity(
                id = historyId,
                userId = uid,
                voiceId = voiceId,
                voiceName = voiceName,
                languageLabel = languageLabel,
                styleLabel = styleLabel,
                scriptText = scriptText,
                dialogueMode = dialogueMode,
                speakerTwoId = speakerTwoId,
                speakerTwoName = speakerTwoName,
                modelUsed = modelUsed,
                speed = speed.toDouble(),
                masteringPreset = masteringPreset,
                localFilePath = wavFile.absolutePath,
                durationMs = durationMs,
                createdAtMs = System.currentTimeMillis(),
            )
        )

        if (!isCloudAuthenticated(uid)) return

        var cloudMime: String? = null
        var cloudBase64: String? = null
        val wavB64 = Base64.encodeToString(masteredWavBytes, Base64.NO_WRAP)
        if (wavB64.length <= MAX_FIRESTORE_BASE64_CHARS) {
            cloudMime = "audio/wav"
            cloudBase64 = wavB64
        } else {
            val m4aTmp = File(appContext.cacheDir, "tmp_hist_${historyId}.m4a")
            val ok = StudioAudioProcessor.encodeWavToM4aFile(masteredWavBytes, m4aTmp)
            if (ok && m4aTmp.exists()) {
                val m4aB64 = Base64.encodeToString(m4aTmp.readBytes(), Base64.NO_WRAP)
                if (m4aB64.length <= MAX_FIRESTORE_BASE64_CHARS) {
                    cloudMime = "audio/mp4"
                    cloudBase64 = m4aB64
                }
                m4aTmp.delete()
            }
        }

        val docPath = "users/$uid/speechHistory/$historyId"
        val payload = mapOf(
            "userId" to uid,
            "voiceId" to voiceId.take(80),
            "voiceName" to voiceName.take(120),
            "languageLabel" to languageLabel.take(60),
            "styleLabel" to styleLabel.take(300),
            "scriptText" to scriptText.take(6000),
            "dialogueMode" to dialogueMode,
            "speakerTwoId" to speakerTwoId?.take(80),
            "speakerTwoName" to speakerTwoName?.take(120),
            "modelUsed" to modelUsed.take(80),
            "speed" to speed.toDouble().coerceIn(0.5, 2.0),
            "masteringPreset" to masteringPreset.take(40),
            "durationMs" to durationMs.coerceIn(0L, 600_000L),
            "mimeType" to cloudMime,
            "audioBase64" to cloudBase64,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        ).filterValues { it != null } as Map<String, Any>

        try {
            db.collection("users").document(uid)
                .collection("speechHistory").document(historyId)
                .set(payload)
                .await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
        }
    }

    suspend fun saveVoicePreferences(
        sessionUid: String,
        voiceId: String,
        voiceModel: String,
        speakingSpeed: Float,
        masteringPreset: MasteringPreset,
        bassGainDb: Float,
        clarityGainDb: Float,
        normalizeVolume: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        if (!isCloudAuthenticated(uid)) {
            saveLocalDemoPreferences(
                uid = uid,
                voiceId = voiceId,
                voiceModel = voiceModel,
                speakingSpeed = speakingSpeed,
                masteringPreset = masteringPreset,
                bassGainDb = bassGainDb,
                clarityGainDb = clarityGainDb,
                normalizeVolume = normalizeVolume,
            )
            return@withContext Result.success(Unit)
        }

        val docPath = "users/$uid/voicePreferences/default"
        return@withContext try {
            val docRef = db.collection("users").document(uid)
                .collection("voicePreferences").document("default")
            val exists = docRef.get().await().exists()
            if (exists) {
                docRef.update(
                    mapOf(
                        "voiceId" to voiceId.take(80),
                        "voiceModel" to voiceModel.take(80),
                        "speakingSpeed" to speakingSpeed.toDouble().coerceIn(0.5, 2.0),
                        "masteringPreset" to masteringPreset.name,
                        "bassGainDb" to bassGainDb.toDouble().coerceIn(0.0, 12.0),
                        "clarityGainDb" to clarityGainDb.toDouble().coerceIn(0.0, 12.0),
                        "normalizeVolume" to normalizeVolume,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            } else {
                docRef.set(
                    mapOf(
                        "userId" to uid,
                        "voiceId" to voiceId.take(80),
                        "voiceModel" to voiceModel.take(80),
                        "speakingSpeed" to speakingSpeed.toDouble().coerceIn(0.5, 2.0),
                        "masteringPreset" to masteringPreset.name,
                        "bassGainDb" to bassGainDb.toDouble().coerceIn(0.0, 12.0),
                        "clarityGainDb" to clarityGainDb.toDouble().coerceIn(0.0, 12.0),
                        "normalizeVolume" to normalizeVolume,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteHistoryItem(sessionUid: String, historyId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val uid = try {
            resolveActiveSessionUid(sessionUid)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }
        val docPath = "users/$uid/speechHistory/$historyId"
        return@withContext try {
            localDb.speechHistoryDao().getById(uid, historyId)?.let { entity ->
                File(entity.localFilePath).delete()
            }
            localDb.speechHistoryDao().deleteById(uid, historyId)
            if (isCloudAuthenticated(uid)) {
                db.collection("users").document(uid)
                    .collection("speechHistory").document(historyId)
                    .delete()
                    .await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun resolveLocalHistoryFile(userId: String, doc: SpeechHistoryDoc): File? = withContext(Dispatchers.IO) {
        val local = localDb.speechHistoryDao().getById(userId, doc.id)
        if (local != null && File(local.localFilePath).exists()) {
            return@withContext File(local.localFilePath)
        }
        materializeHistoryAudioLocally(userId, doc)
    }

    suspend fun getCacheStats(): CacheStats = withContext(Dispatchers.IO) {
        val sampleFiles = samplesDir.listFiles()?.toList().orEmpty()
        val historyFiles = historyDir.listFiles()?.toList().orEmpty()
        val sfxFiles = sfxCacheDir.listFiles()?.toList().orEmpty()
        val aiSfxFiles = aiSfxCacheDir.listFiles()?.toList().orEmpty()
        val workFiles = studioWorkDir.listFiles()?.toList().orEmpty()
        val cloneOutFiles = cloneOutputsDir.listFiles()?.toList().orEmpty()
        val speechCacheFiles = speechCacheDir.listFiles()?.toList().orEmpty()
        val allFiles = sampleFiles + historyFiles + sfxFiles + aiSfxFiles + workFiles + cloneOutFiles + speechCacheFiles
        CacheStats(
            fileCount = allFiles.size,
            totalBytes = allFiles.sumOf { it.length() },
        )
    }

    suspend fun clearLocalDiskCache(userId: String) = withContext(Dispatchers.IO) {
        samplesDir.listFiles()?.forEach { it.delete() }
        historyDir.listFiles()?.forEach { it.delete() }
        sfxCacheDir.listFiles()?.forEach { it.delete() }
        aiSfxCacheDir.listFiles()?.forEach { it.delete() }
        studioWorkDir.listFiles()?.forEach { it.delete() }
        cloneOutputsDir.listFiles()?.forEach { it.delete() }
        speechCacheDir.listFiles()?.forEach { it.delete() }
        localDb.savedSampleDao().clearUserSamples(userId)
        localDb.speechHistoryDao().clearUserHistory(userId)
        localDb.generatedSfxDao().clearByUser(userId)
    }

    /**
     * One-time quota-safe sample cache version refresh:
     * When VOICE_SAMPLE_CACHE_VERSION bumps, clears stale local voice preview & speech cache
     * files ONCE without pre-generating anything in the background (0 API calls).
     * Never deletes cloned voices, designed voices, or user history.
     */
    suspend fun ensureSampleCacheVersionUpToDate(): Boolean = withContext(Dispatchers.IO) {
        val prefs = appContext.getSharedPreferences(CACHE_META_PREFS, Context.MODE_PRIVATE)
        val storedVersion = prefs.getInt(KEY_SAMPLE_CACHE_VERSION, 1)
        if (storedVersion >= VOICE_SAMPLE_CACHE_VERSION) {
            return@withContext false
        }
        samplesDir.listFiles()?.forEach { it.delete() }
        speechCacheDir.listFiles()?.forEach { it.delete() }
        localDb.savedSampleDao().clearAllSamples()
        prefs.edit().putInt(KEY_SAMPLE_CACHE_VERSION, VOICE_SAMPLE_CACHE_VERSION).apply()
        Log.i(TAG, "Voice sample cache upgraded from v$storedVersion to v$VOICE_SAMPLE_CACHE_VERSION (0 API)")
        true
    }

    companion object {
        const val VOICE_SAMPLE_CACHE_VERSION = 2
        private const val CACHE_META_PREFS = "vox_cache_meta"
        private const val KEY_SAMPLE_CACHE_VERSION = "voice_sample_cache_version"

        fun computeSpeechCacheKey(
            rawInput: String,
            voiceId: String,
            prebuiltVoiceName: String,
            customStyle: String,
            speed: Float,
            preferredModel: String,
            quotaSaverSingleCall: Boolean,
            masteringPreset: String,
            bassGainDb: Float,
            clarityGainDb: Float,
            normalizeVolume: Boolean,
        ): String {
            val payload = listOf(
                "v$VOICE_SAMPLE_CACHE_VERSION",
                rawInput.trim(),
                voiceId,
                prebuiltVoiceName,
                customStyle.trim(),
                "%.2f".format(java.util.Locale.US, speed),
                preferredModel,
                quotaSaverSingleCall.toString(),
                masteringPreset,
                "%.1f".format(java.util.Locale.US, bassGainDb),
                "%.1f".format(java.util.Locale.US, clarityGainDb),
                normalizeVolume.toString(),
            ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.take(32)
        }
    }

    private fun saveLocalDemoPreferences(
        uid: String,
        voiceId: String,
        voiceModel: String,
        speakingSpeed: Float,
        masteringPreset: MasteringPreset,
        bassGainDb: Float,
        clarityGainDb: Float,
        normalizeVolume: Boolean,
    ) {
        val prefs = appContext.getSharedPreferences("vox_demo_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("${uid}_voiceId", voiceId)
            .putString("${uid}_voiceModel", voiceModel)
            .putFloat("${uid}_speed", speakingSpeed)
            .putString("${uid}_preset", masteringPreset.name)
            .putFloat("${uid}_bass", bassGainDb)
            .putFloat("${uid}_clarity", clarityGainDb)
            .putBoolean("${uid}_norm", normalizeVolume)
            .apply()
    }

    private fun loadLocalDemoPreferences(uid: String): VoicePreferencesDoc? {
        val prefs = appContext.getSharedPreferences("vox_demo_prefs", Context.MODE_PRIVATE)
        val voiceId = prefs.getString("${uid}_voiceId", null) ?: return null
        return VoicePreferencesDoc(
            id = "default",
            userId = uid,
            voiceId = voiceId,
            voiceModel = prefs.getString("${uid}_voiceModel", TtsModels.FLASH_LITE) ?: TtsModels.FLASH_LITE,
            speakingSpeed = prefs.getFloat("${uid}_speed", 1.0f).toDouble(),
            masteringPreset = prefs.getString("${uid}_preset", MasteringPreset.STUDIO_WARMTH.name) ?: MasteringPreset.STUDIO_WARMTH.name,
            bassGainDb = prefs.getFloat("${uid}_bass", MasteringPreset.STUDIO_WARMTH.bassGainDb).toDouble(),
            clarityGainDb = prefs.getFloat("${uid}_clarity", MasteringPreset.STUDIO_WARMTH.clarityGainDb).toDouble(),
            normalizeVolume = prefs.getBoolean("${uid}_norm", true),
        )
    }

    private suspend fun materializeSampleDocLocally(userId: String, doc: VoiceSampleDoc): File? {
        if (doc.audioBase64.isBlank()) return null
        val ext = if (doc.mimeType.contains("mp4") || doc.mimeType.contains("aac")) "m4a" else "wav"
        val targetFile = File(samplesDir, "${userId}_${doc.voiceId}_v${VOICE_SAMPLE_CACHE_VERSION}.$ext")
        if (!targetFile.exists()) {
            try {
                val decoded = Base64.decode(doc.audioBase64, Base64.DEFAULT)
                targetFile.writeBytes(decoded)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode cloud sample for ${doc.voiceId}", e)
                return null
            }
        }
        localDb.savedSampleDao().upsert(
            SavedSampleEntity(
                voiceId = doc.voiceId,
                userId = userId,
                voiceName = doc.voiceName,
                modelUsed = doc.modelUsed,
                sampleText = doc.sampleText,
                localFilePath = targetFile.absolutePath,
                mimeType = doc.mimeType,
                durationMs = doc.durationMs,
                locked = doc.locked,
                createdAtMs = doc.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
            )
        )
        return targetFile
    }

    private suspend fun materializeHistoryAudioLocally(userId: String, doc: SpeechHistoryDoc): File? {
        val b64 = doc.audioBase64 ?: return null
        if (b64.isBlank()) return null
        val ext = if (doc.mimeType?.contains("mp4") == true || doc.mimeType?.contains("aac") == true) "m4a" else "wav"
        val targetFile = File(historyDir, "${userId}_${doc.id}.$ext")
        if (!targetFile.exists()) {
            try {
                val decoded = Base64.decode(b64, Base64.DEFAULT)
                targetFile.writeBytes(decoded)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decode cloud history audio ${doc.id}", e)
                return null
            }
        }
        localDb.speechHistoryDao().upsert(
            SpeechHistoryEntity(
                id = doc.id,
                userId = userId,
                voiceId = doc.voiceId,
                voiceName = doc.voiceName,
                languageLabel = doc.languageLabel,
                styleLabel = doc.styleLabel,
                scriptText = doc.scriptText,
                dialogueMode = doc.dialogueMode,
                speakerTwoId = doc.speakerTwoId,
                speakerTwoName = doc.speakerTwoName,
                modelUsed = doc.modelUsed,
                speed = doc.speed,
                masteringPreset = doc.masteringPreset,
                localFilePath = targetFile.absolutePath,
                durationMs = doc.durationMs,
                createdAtMs = doc.createdAt?.toDate()?.time ?: System.currentTimeMillis(),
            )
        )
        return targetFile
    }
}
