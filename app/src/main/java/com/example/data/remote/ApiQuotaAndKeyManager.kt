package com.example.data.remote

import android.content.Context
import android.content.SharedPreferences
import com.example.BuildConfig
import com.example.data.model.TtsModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.roundToInt

enum class ApiProviderType {
    GEMINI,
    GROQ,
    HUGGING_FACE,
}

enum class KeySlotStatus {
    READY,
    COOLDOWN,
    INVALID,
    NOT_SET,
}

data class ConfiguredKeySlot(
    val id: String,
    val provider: ApiProviderType,
    val secretName: String,
    val apiKey: String, // Empty for Firebase App Check built-in slot or NOT_SET slots
    val isFirebaseAppCheck: Boolean = false,
    val estimatedDailyLimit: Int,
) {
    val isConfigured: Boolean
        get() = isFirebaseAppCheck || apiKey.isNotEmpty()
}

data class ApiKeySlotUi(
    val id: String,
    val provider: ApiProviderType,
    val secretName: String,
    val maskedKey: String,
    val isConfigured: Boolean,
    val isFirebaseAppCheck: Boolean,
    val status: KeySlotStatus,
    val cooldownRemainingSec: Int,
    val requestsToday: Int,
    val charsToday: Int,
    val estimatedDailyLimit: Int,
    val lastError: String?,
    val lastTestedSummary: String?,
    val isTesting: Boolean,
) {
    val usageFraction: Float
        get() = if (estimatedDailyLimit <= 0) 0f
        else (requestsToday.toFloat() / estimatedDailyLimit.toFloat()).coerceIn(0f, 1f)
}

data class QuotaDashboardSnapshot(
    val geminiSlots: List<ApiKeySlotUi>,
    val groqSlot: ApiKeySlotUi,
    val hfSlot: ApiKeySlotUi,
    val groqEnabled: Boolean,
    val combinedGeminiDailyQuota: Int,
    val combinedGeminiUsedRequests: Int,
    val combinedGeminiUsedChars: Int,
    val combinedRemainingPercent: Int,
    val estimatedRemainingClips: Int,
    val allGeminiInCooldownOrExhausted: Boolean,
    val shortestCooldownRemainingSec: Int,
    val resetCountdownHms: String,
    val resetLocalHint: String,
    val activeTtsModel: String,
    val activeTextModel: String,
    val recentAvgCharsPerClip: Int,
) {
    val shortEnhanceEngineLabel: String
        get() {
            val lower = activeTextModel.lowercase(Locale.US)
            return if ("groq" in lower) "Groq" else "Gemini"
        }

    val shortTtsEngineLabel: String
        get() = if (activeTtsModel == TtsModels.FLASH_HD) "Flash HD" else "Flash"
}

class AllGeminiKeysExhaustedException(
    val shortestCooldownSec: Int,
    val resetCountdownHms: String,
    message: String,
) : IllegalStateException(message)

object SecretKeyParser {
    private val PLACEHOLDER_PREFIXES = listOf("MY_", "YOUR_", "REPLACE_", "ENTER_", "TODO", "<")

    fun normalizeSecretOrNull(raw: String?): String? {
        if (raw == null) return null
        val cleaned = raw.trim().trim('"', '\'')
        if (cleaned.isEmpty()) return null
        val upper = cleaned.uppercase(Locale.US)
        if (upper == "NULL" || upper == "NONE" || upper == "EMPTY") return null
        if (PLACEHOLDER_PREFIXES.any { upper.startsWith(it) }) return null
        if (cleaned.length < 12) return null
        return cleaned
    }

    fun parseCommaBackupKeys(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(',', ';', '\n')
            .mapNotNull { normalizeSecretOrNull(it) }
    }

    fun maskKey(rawKey: String?): String {
        val clean = rawKey?.trim().orEmpty()
        if (clean.isEmpty()) return "Not Set"
        if (clean.length <= 8) return "••••"
        return "••••${clean.takeLast(4)}"
    }

    fun buildGeminiSlots(
        primaryKey: String?,
        commaBackupKeys: String?,
        numberedKeys: List<Pair<String, String?>>,
        includeFirebaseAppCheck: Boolean = true,
    ): List<ConfiguredKeySlot> {
        val seenKeys = mutableSetOf<String>()
        val result = mutableListOf<ConfiguredKeySlot>()

        fun addKeyIfUnique(id: String, secretName: String, rawValue: String?) {
            val clean = normalizeSecretOrNull(rawValue) ?: return
            if (seenKeys.add(clean)) {
                result += ConfiguredKeySlot(
                    id = id,
                    provider = ApiProviderType.GEMINI,
                    secretName = secretName,
                    apiKey = clean,
                    isFirebaseAppCheck = false,
                    estimatedDailyLimit = GEMINI_KEY_DAILY_ESTIMATE,
                )
            }
        }

        addKeyIfUnique("gemini_primary", "GEMINI_API_KEY", primaryKey)

        var backupNumber = 1
        parseCommaBackupKeys(commaBackupKeys).forEach { key ->
            if (seenKeys.add(key)) {
                result += ConfiguredKeySlot(
                    id = "gemini_backup_$backupNumber",
                    provider = ApiProviderType.GEMINI,
                    secretName = "GEMINI_BACKUP_API_KEYS #$backupNumber",
                    apiKey = key,
                    isFirebaseAppCheck = false,
                    estimatedDailyLimit = GEMINI_KEY_DAILY_ESTIMATE,
                )
                backupNumber++
            }
        }

        numberedKeys.forEach { (secretName, rawVal) ->
            addKeyIfUnique(
                id = secretName.lowercase(Locale.US),
                secretName = secretName,
                rawValue = rawVal,
            )
        }

        if (includeFirebaseAppCheck) {
            result += ConfiguredKeySlot(
                id = FIREBASE_APP_CHECK_SLOT_ID,
                provider = ApiProviderType.GEMINI,
                secretName = "Firebase App Check",
                apiKey = "",
                isFirebaseAppCheck = true,
                estimatedDailyLimit = GEMINI_KEY_DAILY_ESTIMATE,
            )
        }

        return result
    }

    const val FIREBASE_APP_CHECK_SLOT_ID = "firebase_app_check"
    const val GEMINI_KEY_DAILY_ESTIMATE = 250
    const val GROQ_DAILY_ESTIMATE = 1000
    const val HF_DAILY_ESTIMATE = 200
}

object QuotaResetMath {
    private val pacificTz: TimeZone get() = TimeZone.getTimeZone("America/Los_Angeles")

    fun pacificDateKey(nowMs: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance(pacificTz).apply { timeInMillis = nowMs }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH),
        )
    }

    fun millisUntilPacificMidnight(nowMs: Long = System.currentTimeMillis()): Long {
        val nextMidnight = Calendar.getInstance(pacificTz).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_MONTH, 1)
        }
        return (nextMidnight.timeInMillis - nowMs).coerceAtLeast(0L)
    }

    fun formatCountdownHms(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, mins, secs)
    }

    fun estimateRemainingClips(
        remainingRequests: Int,
        recentAvgCharsPerClip: Int,
    ): Int {
        if (remainingRequests <= 0) return 0
        // Single-call TTS consumes ~1 request per clip up to ~1500 chars
        val factor = when {
            recentAvgCharsPerClip <= 350 -> 1.0f
            recentAvgCharsPerClip <= 900 -> 1.2f
            else -> 1.6f
        }
        return (remainingRequests / factor).roundToInt().coerceAtLeast(1)
    }
}

interface QuotaPersistence {
    fun getString(key: String, def: String?): String?
    fun putString(key: String, value: String)
    fun getInt(key: String, def: Int): Int
    fun putInt(key: String, value: Int)
    fun getLong(key: String, def: Long): Long
    fun putLong(key: String, value: Long)
    fun getBoolean(key: String, def: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
}

private class SharedPrefsQuotaPersistence(
    private val prefs: SharedPreferences,
) : QuotaPersistence {
    override fun getString(key: String, def: String?): String? = prefs.getString(key, def)
    override fun putString(key: String, value: String) = prefs.edit().putString(key, value).apply()
    override fun getInt(key: String, def: Int): Int = prefs.getInt(key, def)
    override fun putInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()
    override fun getLong(key: String, def: Long): Long = prefs.getLong(key, def)
    override fun putLong(key: String, value: Long) = prefs.edit().putLong(key, value).apply()
    override fun getBoolean(key: String, def: Boolean): Boolean = prefs.getBoolean(key, def)
    override fun putBoolean(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
}

private data class RuntimeSlotMutableState(
    var cooldownUntilMs: Long = 0L,
    var isInvalid: Boolean = false,
    var lastError: String? = null,
    var lastTestedSummary: String? = null,
    var isTesting: Boolean = false,
    var requestsToday: Int = 0,
    var charsToday: Int = 0,
    var customLimitOverride: Int? = null,
)

class ApiQuotaAndKeyManager(
    private val storage: QuotaPersistence,
    private val geminiSlots: List<ConfiguredKeySlot>,
    private val groqSlotConfig: ConfiguredKeySlot,
    private val hfSlotConfig: ConfiguredKeySlot = ConfiguredKeySlot(
        id = "hf_primary",
        provider = ApiProviderType.HUGGING_FACE,
        secretName = "HF_TOKEN",
        apiKey = "",
        estimatedDailyLimit = SecretKeyParser.HF_DAILY_ESTIMATE,
    ),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    startTicker: Boolean = true,
) {
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val slotStates = mutableMapOf<String, RuntimeSlotMutableState>()
    private var currentPacificDate: String = QuotaResetMath.pacificDateKey(clockMs())
    private var totalClipsGeneratedToday: Int = 0
    private var totalClipCharsToday: Int = 0
    private var groqEnabled: Boolean = true
    private var activeTtsModel: String = TtsModels.FLASH_LITE
    private var activeTextModel: String = resolveDefaultTextModelName()

    private val _snapshot = MutableStateFlow(buildSnapshotLocked(clockMs()))
    val snapshot: StateFlow<QuotaDashboardSnapshot> = _snapshot.asStateFlow()

    init {
        loadFromStorageLocked()
        _snapshot.value = buildSnapshotLocked(clockMs())
        if (startTicker) {
            scope.launch {
                while (isActive) {
                    delay(1000L)
                    synchronized(lock) {
                        rolloverDayIfNeededLocked(clockMs())
                        _snapshot.value = buildSnapshotLocked(clockMs())
                    }
                }
            }
        }
    }

    private fun allKnownSlotConfigs(): List<ConfiguredKeySlot> =
        geminiSlots + groqSlotConfig + hfSlotConfig

    private fun loadFromStorageLocked() {
        val now = clockMs()
        val today = QuotaResetMath.pacificDateKey(now)
        val storedDay = storage.getString(KEY_PACIFIC_DATE, null)
        val sameDay = storedDay == today
        currentPacificDate = today

        if (sameDay) {
            totalClipsGeneratedToday = storage.getInt(KEY_CLIPS_COUNT, 0)
            totalClipCharsToday = storage.getInt(KEY_CLIPS_CHARS, 0)
        } else {
            storage.putString(KEY_PACIFIC_DATE, today)
            storage.putInt(KEY_CLIPS_COUNT, 0)
            storage.putInt(KEY_CLIPS_CHARS, 0)
        }

        groqEnabled = storage.getBoolean(KEY_GROQ_ENABLED, true)
        activeTtsModel = storage.getString(KEY_ACTIVE_TTS_MODEL, TtsModels.FLASH_LITE) ?: TtsModels.FLASH_LITE

        allKnownSlotConfigs().forEach { slot ->
            val st = RuntimeSlotMutableState()
            if (sameDay) {
                st.requestsToday = storage.getInt("req_${slot.id}", 0)
                st.charsToday = storage.getInt("chr_${slot.id}", 0)
                st.isInvalid = storage.getBoolean("inv_${slot.id}", false)
                val cooldownUntil = storage.getLong("cd_${slot.id}", 0L)
                st.cooldownUntilMs = if (cooldownUntil > now) cooldownUntil else 0L
            } else {
                storage.putInt("req_${slot.id}", 0)
                storage.putInt("chr_${slot.id}", 0)
                storage.putBoolean("inv_${slot.id}", false)
                storage.putLong("cd_${slot.id}", 0L)
            }
            slotStates[slot.id] = st
        }
        activeTextModel = resolveDefaultTextModelNameLocked()
    }

    private fun rolloverDayIfNeededLocked(now: Long): Boolean {
        val today = QuotaResetMath.pacificDateKey(now)
        if (today == currentPacificDate) return false
        currentPacificDate = today
        totalClipsGeneratedToday = 0
        totalClipCharsToday = 0
        storage.putString(KEY_PACIFIC_DATE, today)
        storage.putInt(KEY_CLIPS_COUNT, 0)
        storage.putInt(KEY_CLIPS_CHARS, 0)
        slotStates.forEach { (id, st) ->
            st.requestsToday = 0
            st.charsToday = 0
            st.isInvalid = false
            st.cooldownUntilMs = 0L
            st.lastError = null
            storage.putInt("req_$id", 0)
            storage.putInt("chr_$id", 0)
            storage.putBoolean("inv_$id", false)
            storage.putLong("cd_$id", 0L)
        }
        return true
    }

    private fun resolveDefaultTextModelName(): String {
        return if (groqEnabled && groqSlotConfig.isConfigured) {
            "Groq Llama-3.3-70B"
        } else {
            "gemini-3.5-flash-lite"
        }
    }

    private fun resolveDefaultTextModelNameLocked(): String {
        val now = clockMs()
        val groqReady = groqEnabled && groqSlotConfig.isConfigured &&
            isSlotReadyLocked(groqSlotConfig, now)
        return if (groqReady) "Groq Llama-3.3-70B" else "gemini-3.5-flash-lite"
    }

    private fun isSlotReadyLocked(slot: ConfiguredKeySlot, now: Long): Boolean {
        if (!slot.isConfigured) return false
        val st = slotStates[slot.id] ?: return true
        return !st.isInvalid && st.cooldownUntilMs <= now
    }

    fun getOrderedReadyGeminiSlots(): List<ConfiguredKeySlot> = synchronized(lock) {
        val now = clockMs()
        if (rolloverDayIfNeededLocked(now)) {
            _snapshot.value = buildSnapshotLocked(now)
        }
        geminiSlots.filter { isSlotReadyLocked(it, now) }
    }

    fun getReadyGroqSlotOrNull(): ConfiguredKeySlot? = synchronized(lock) {
        val now = clockMs()
        if (rolloverDayIfNeededLocked(now)) {
            _snapshot.value = buildSnapshotLocked(now)
        }
        if (groqEnabled && isSlotReadyLocked(groqSlotConfig, now)) groqSlotConfig else null
    }

    fun getAllGeminiSlotConfigs(): List<ConfiguredKeySlot> = geminiSlots
    fun getGroqSlotConfig(): ConfiguredKeySlot = groqSlotConfig
    fun getHfSlotConfig(): ConfiguredKeySlot = hfSlotConfig

    fun getReadyHfTokenOrNull(): String? = synchronized(lock) {
        val now = clockMs()
        if (rolloverDayIfNeededLocked(now)) {
            _snapshot.value = buildSnapshotLocked(now)
        }
        if (isSlotReadyLocked(hfSlotConfig, now)) hfSlotConfig.apiKey else null
    }

    fun setGroqEnabled(enabled: Boolean) {
        synchronized(lock) {
            groqEnabled = enabled
            storage.putBoolean(KEY_GROQ_ENABLED, enabled)
            activeTextModel = resolveDefaultTextModelNameLocked()
            _snapshot.value = buildSnapshotLocked(clockMs())
        }
    }

    fun setActiveModels(ttsModel: String? = null, textModel: String? = null) {
        synchronized(lock) {
            if (!ttsModel.isNullOrBlank()) {
                activeTtsModel = ttsModel
                storage.putString(KEY_ACTIVE_TTS_MODEL, ttsModel)
            }
            if (!textModel.isNullOrBlank()) {
                activeTextModel = textModel
            }
            _snapshot.value = buildSnapshotLocked(clockMs())
        }
    }

    fun recordSuccess(
        slotId: String,
        charsProcessed: Int,
        isAudioClipGeneration: Boolean = false,
        modelUsed: String? = null,
        observedDailyLimit: Int? = null,
    ) {
        synchronized(lock) {
            val now = clockMs()
            rolloverDayIfNeededLocked(now)
            val st = slotStates.getOrPut(slotId) { RuntimeSlotMutableState() }
            st.requestsToday += 1
            st.charsToday += charsProcessed.coerceAtLeast(0)
            st.cooldownUntilMs = 0L
            st.isInvalid = false
            st.lastError = null
            if (observedDailyLimit != null && observedDailyLimit > 0) {
                st.customLimitOverride = observedDailyLimit
            }
            storage.putInt("req_$slotId", st.requestsToday)
            storage.putInt("chr_$slotId", st.charsToday)
            storage.putBoolean("inv_$slotId", false)
            storage.putLong("cd_$slotId", 0L)

            if (isAudioClipGeneration && charsProcessed > 0) {
                totalClipsGeneratedToday += 1
                totalClipCharsToday += charsProcessed
                storage.putInt(KEY_CLIPS_COUNT, totalClipsGeneratedToday)
                storage.putInt(KEY_CLIPS_CHARS, totalClipCharsToday)
            }
            if (!modelUsed.isNullOrBlank()) {
                val lower = modelUsed.lowercase(Locale.US)
                if ("tts" in lower) {
                    activeTtsModel = modelUsed
                    storage.putString(KEY_ACTIVE_TTS_MODEL, modelUsed)
                } else {
                    activeTextModel = modelUsed
                }
            }
            _snapshot.value = buildSnapshotLocked(now)
        }
    }

    fun markRateLimited429(slotId: String, errorDetail: String? = null) {
        synchronized(lock) {
            val now = clockMs()
            rolloverDayIfNeededLocked(now)
            val st = slotStates.getOrPut(slotId) { RuntimeSlotMutableState() }
            st.cooldownUntilMs = now + COOLDOWN_DURATION_MS
            st.lastError = errorDetail ?: "429 Rate Limit — 60s cooldown"
            storage.putLong("cd_$slotId", st.cooldownUntilMs)
            _snapshot.value = buildSnapshotLocked(now)
        }
    }

    fun markInvalid(slotId: String, errorDetail: String? = null) {
        synchronized(lock) {
            val now = clockMs()
            val st = slotStates.getOrPut(slotId) { RuntimeSlotMutableState() }
            st.isInvalid = true
            st.lastError = errorDetail ?: "Invalid or unauthorized API key"
            storage.putBoolean("inv_$slotId", true)
            _snapshot.value = buildSnapshotLocked(now)
        }
    }

    fun markTesting(slotId: String, testing: Boolean, summary: String? = null) {
        synchronized(lock) {
            val st = slotStates.getOrPut(slotId) { RuntimeSlotMutableState() }
            st.isTesting = testing
            if (summary != null) {
                st.lastTestedSummary = summary
            }
            _snapshot.value = buildSnapshotLocked(clockMs())
        }
    }

    fun markTestPassed(slotId: String, summary: String) {
        synchronized(lock) {
            val now = clockMs()
            val st = slotStates.getOrPut(slotId) { RuntimeSlotMutableState() }
            st.isTesting = false
            st.isInvalid = false
            st.cooldownUntilMs = 0L
            st.lastError = null
            st.lastTestedSummary = summary
            st.requestsToday += 1
            storage.putInt("req_$slotId", st.requestsToday)
            storage.putBoolean("inv_$slotId", false)
            storage.putLong("cd_$slotId", 0L)
            _snapshot.value = buildSnapshotLocked(now)
        }
    }

    fun markTestFailed(slotId: String, isRateLimit429: Boolean, isAuthError: Boolean, summary: String) {
        synchronized(lock) {
            val now = clockMs()
            val st = slotStates.getOrPut(slotId) { RuntimeSlotMutableState() }
            st.isTesting = false
            st.lastError = summary
            st.lastTestedSummary = summary
            if (isRateLimit429) {
                st.cooldownUntilMs = now + COOLDOWN_DURATION_MS
                storage.putLong("cd_$slotId", st.cooldownUntilMs)
            } else if (isAuthError) {
                st.isInvalid = true
                storage.putBoolean("inv_$slotId", true)
            }
            _snapshot.value = buildSnapshotLocked(now)
        }
    }

    fun buildAllGeminiExhaustedException(): AllGeminiKeysExhaustedException = synchronized(lock) {
        val snap = buildSnapshotLocked(clockMs())
        val cd = snap.shortestCooldownRemainingSec
        val msg = if (cd > 0) {
            "All Gemini keys are cooling down (${cd}s left). Quota resets in ${snap.resetCountdownHms}. Tap 'Use Free Device Voice' below."
        } else {
            "No ready Gemini API key available right now. Resets in ${snap.resetCountdownHms}. Tap 'Use Free Device Voice' below."
        }
        AllGeminiKeysExhaustedException(
            shortestCooldownSec = cd,
            resetCountdownHms = snap.resetCountdownHms,
            message = msg,
        )
    }

    private fun buildSlotUi(config: ConfiguredKeySlot, now: Long): ApiKeySlotUi {
        val st = slotStates[config.id] ?: RuntimeSlotMutableState()
        val cdSec = if (st.cooldownUntilMs > now) {
            ((st.cooldownUntilMs - now + 999L) / 1000L).toInt().coerceAtLeast(1)
        } else {
            0
        }
        val status = when {
            !config.isConfigured -> KeySlotStatus.NOT_SET
            st.isInvalid -> KeySlotStatus.INVALID
            cdSec > 0 -> KeySlotStatus.COOLDOWN
            else -> KeySlotStatus.READY
        }
        val masked = when {
            config.isFirebaseAppCheck -> "App Check"
            !config.isConfigured -> "Not Set"
            else -> SecretKeyParser.maskKey(config.apiKey)
        }
        return ApiKeySlotUi(
            id = config.id,
            provider = config.provider,
            secretName = config.secretName,
            maskedKey = masked,
            isConfigured = config.isConfigured,
            isFirebaseAppCheck = config.isFirebaseAppCheck,
            status = status,
            cooldownRemainingSec = cdSec,
            requestsToday = st.requestsToday,
            charsToday = st.charsToday,
            estimatedDailyLimit = st.customLimitOverride ?: config.estimatedDailyLimit,
            lastError = st.lastError,
            lastTestedSummary = st.lastTestedSummary,
            isTesting = st.isTesting,
        )
    }

    private fun buildSnapshotLocked(now: Long): QuotaDashboardSnapshot {
        val geminiUis = geminiSlots.map { buildSlotUi(it, now) }
        val groqUi = buildSlotUi(groqSlotConfig, now)
        val hfUi = buildSlotUi(hfSlotConfig, now)

        val validGemini = geminiUis.filter { it.isConfigured && it.status != KeySlotStatus.INVALID }
        val combinedQuota = validGemini.sumOf { it.estimatedDailyLimit }.coerceAtLeast(
            if (geminiUis.isNotEmpty()) SecretKeyParser.GEMINI_KEY_DAILY_ESTIMATE else 0
        )
        val combinedUsedReq = geminiUis.sumOf { it.requestsToday }
        val combinedUsedChars = geminiUis.sumOf { it.charsToday }
        val remainingReq = (combinedQuota - combinedUsedReq).coerceAtLeast(0)
        val remainingPct = if (combinedQuota > 0) {
            ((remainingReq.toFloat() / combinedQuota.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        } else {
            0
        }

        val readyGeminiCount = geminiUis.count { it.isConfigured && it.status == KeySlotStatus.READY }
        val shortestCooldown = geminiUis
            .filter { it.status == KeySlotStatus.COOLDOWN }
            .minOfOrNull { it.cooldownRemainingSec } ?: 0

        val avgChars = if (totalClipsGeneratedToday > 0) {
            (totalClipCharsToday / totalClipsGeneratedToday).coerceIn(60, 2500)
        } else {
            180
        }

        val resetMs = QuotaResetMath.millisUntilPacificMidnight(now)

        return QuotaDashboardSnapshot(
            geminiSlots = geminiUis,
            groqSlot = groqUi,
            hfSlot = hfUi,
            groqEnabled = groqEnabled,
            combinedGeminiDailyQuota = combinedQuota,
            combinedGeminiUsedRequests = combinedUsedReq,
            combinedGeminiUsedChars = combinedUsedChars,
            combinedRemainingPercent = remainingPct,
            estimatedRemainingClips = QuotaResetMath.estimateRemainingClips(remainingReq, avgChars),
            allGeminiInCooldownOrExhausted = readyGeminiCount == 0,
            shortestCooldownRemainingSec = shortestCooldown,
            resetCountdownHms = QuotaResetMath.formatCountdownHms(resetMs),
            resetLocalHint = "Resets 00:00 PT (~12:30–1:30 PM IST)",
            activeTtsModel = activeTtsModel,
            activeTextModel = activeTextModel,
            recentAvgCharsPerClip = avgChars,
        )
    }

    companion object {
        const val COOLDOWN_DURATION_MS = 60_000L
        private const val PREFS_NAME = "vox_api_quota_prefs"
        private const val KEY_PACIFIC_DATE = "pacific_date"
        private const val KEY_CLIPS_COUNT = "clips_count"
        private const val KEY_CLIPS_CHARS = "clips_chars"
        private const val KEY_GROQ_ENABLED = "groq_enabled"
        private const val KEY_ACTIVE_TTS_MODEL = "active_tts_model"

        @Volatile
        private var INSTANCE: ApiQuotaAndKeyManager? = null

        fun getInstance(context: Context): ApiQuotaAndKeyManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: createFromBuildConfig(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun createFromBuildConfig(appContext: Context): ApiQuotaAndKeyManager {
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val geminiPool = SecretKeyParser.buildGeminiSlots(
                primaryKey = BuildConfig.GEMINI_API_KEY,
                commaBackupKeys = BuildConfig.GEMINI_BACKUP_API_KEYS,
                numberedKeys = listOf(
                    "GEMINI_API_KEY_2" to BuildConfig.GEMINI_API_KEY_2,
                    "GEMINI_API_KEY_3" to BuildConfig.GEMINI_API_KEY_3,
                    "GEMINI_API_KEY_4" to BuildConfig.GEMINI_API_KEY_4,
                ),
                includeFirebaseAppCheck = true,
            )
            val groqKey = SecretKeyParser.normalizeSecretOrNull(BuildConfig.GROQ_API_KEY).orEmpty()
            val hfToken = SecretKeyParser.normalizeSecretOrNull(BuildConfig.HF_TOKEN).orEmpty()

            return ApiQuotaAndKeyManager(
                storage = SharedPrefsQuotaPersistence(prefs),
                geminiSlots = geminiPool,
                groqSlotConfig = ConfiguredKeySlot(
                    id = "groq_primary",
                    provider = ApiProviderType.GROQ,
                    secretName = "GROQ_API_KEY",
                    apiKey = groqKey,
                    estimatedDailyLimit = SecretKeyParser.GROQ_DAILY_ESTIMATE,
                ),
                hfSlotConfig = ConfiguredKeySlot(
                    id = "hf_primary",
                    provider = ApiProviderType.HUGGING_FACE,
                    secretName = "HF_TOKEN",
                    apiKey = hfToken,
                    estimatedDailyLimit = SecretKeyParser.HF_DAILY_ESTIMATE,
                ),
            )
        }
    }
}
