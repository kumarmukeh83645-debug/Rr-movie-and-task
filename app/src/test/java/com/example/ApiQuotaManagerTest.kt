package com.example

import com.example.data.remote.ApiProviderType
import com.example.data.remote.ApiQuotaAndKeyManager
import com.example.data.remote.ConfiguredKeySlot
import com.example.data.remote.KeySlotStatus
import com.example.data.remote.QuotaPersistence
import com.example.data.remote.QuotaResetMath
import com.example.data.remote.SecretKeyParser
import com.example.studio.toVoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class InMemoryQuotaPersistence : QuotaPersistence {
    private val map = mutableMapOf<String, Any>()
    override fun getString(key: String, def: String?): String? = (map[key] as? String) ?: def
    override fun putString(key: String, value: String) { map[key] = value }
    override fun getInt(key: String, def: Int): Int = (map[key] as? Int) ?: def
    override fun putInt(key: String, value: Int) { map[key] = value }
    override fun getLong(key: String, def: Long): Long = (map[key] as? Long) ?: def
    override fun putLong(key: String, value: Long) { map[key] = value }
    override fun getBoolean(key: String, def: Boolean): Boolean = (map[key] as? Boolean) ?: def
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
}

class ApiQuotaManagerTest {

    @Test
    fun secretKeyParserFiltersPlaceholdersAndDeduplicatesPool() {
        val pool = SecretKeyParser.buildGeminiSlots(
            primaryKey = "AIzaSyPrimaryTestKey123456",
            commaBackupKeys = "AIzaSyBackupKeyOne987654, MY_GEMINI_API_KEY, AIzaSyPrimaryTestKey123456; AIzaSyBackupKeyTwo555444",
            numberedKeys = listOf(
                "GEMINI_API_KEY_2" to "AIzaSyNumberedTwo111222",
                "GEMINI_API_KEY_3" to "",
                "GEMINI_API_KEY_4" to "<REPLACE_ME>",
            ),
            includeFirebaseAppCheck = true,
        )

        assertEquals(5, pool.size)
        assertEquals("GEMINI_API_KEY", pool[0].secretName)
        assertEquals("GEMINI_BACKUP_API_KEYS #1", pool[1].secretName)
        assertEquals("GEMINI_BACKUP_API_KEYS #2", pool[2].secretName)
        assertEquals("GEMINI_API_KEY_2", pool[3].secretName)
        assertTrue(pool[4].isFirebaseAppCheck)
        assertEquals("••••3456", SecretKeyParser.maskKey(pool[0].apiKey))
    }

    @Test
    fun rateLimit429Triggers60SecondCooldownAndFailover() {
        var nowMs = 1_760_000_000_000L
        val manager = ApiQuotaAndKeyManager(
            storage = InMemoryQuotaPersistence(),
            geminiSlots = listOf(
                ConfiguredKeySlot("g1", ApiProviderType.GEMINI, "GEMINI_API_KEY", "AIzaSyKeyOne1234567890", false, 250),
                ConfiguredKeySlot("g2", ApiProviderType.GEMINI, "GEMINI_API_KEY_2", "AIzaSyKeyTwo1234567890", false, 250),
            ),
            groqSlotConfig = ConfiguredKeySlot("groq_primary", ApiProviderType.GROQ, "GROQ_API_KEY", "", false, 1000),
            clockMs = { nowMs },
            startTicker = false,
        )

        // Initially both keys ready
        assertEquals(listOf("g1", "g2"), manager.getOrderedReadyGeminiSlots().map { it.id })
        assertFalse(manager.snapshot.value.allGeminiInCooldownOrExhausted)

        // Hit 429 on g1 -> g1 enters 60s cooldown, failover leaves only g2 ready
        manager.markRateLimited429("g1", "429 Too Many Requests")
        assertEquals(listOf("g2"), manager.getOrderedReadyGeminiSlots().map { it.id })
        val g1Ui = manager.snapshot.value.geminiSlots.first { it.id == "g1" }
        assertEquals(KeySlotStatus.COOLDOWN, g1Ui.status)
        assertEquals(60, g1Ui.cooldownRemainingSec)

        // Record g2 rate limit too -> ALL keys in cooldown
        manager.markRateLimited429("g2", "429 Too Many Requests")
        assertTrue(manager.getOrderedReadyGeminiSlots().isEmpty())
        assertTrue(manager.snapshot.value.allGeminiInCooldownOrExhausted)

        // Advance clock by 61 seconds -> both keys automatically recover to READY
        nowMs += 61_000L
        assertEquals(listOf("g1", "g2"), manager.getOrderedReadyGeminiSlots().map { it.id })
    }

    @Test
    fun dailyRolloverInPacificTimeResetsUsageCounters() {
        // 2026-12-10 23:59:00 PST approx
        var nowMs = 1_796_975_940_000L
        val storage = InMemoryQuotaPersistence()
        val manager = ApiQuotaAndKeyManager(
            storage = storage,
            geminiSlots = listOf(
                ConfiguredKeySlot("g1", ApiProviderType.GEMINI, "GEMINI_API_KEY", "AIzaSyKeyOne1234567890", false, 250),
            ),
            groqSlotConfig = ConfiguredKeySlot("groq_primary", ApiProviderType.GROQ, "GROQ_API_KEY", "gsk_test_key_123456789", false, 1000),
            clockMs = { nowMs },
            startTicker = false,
        )

        manager.recordSuccess("g1", charsProcessed = 200, isAudioClipGeneration = true, modelUsed = "gemini-3.8-flash-lite-tts")
        assertEquals(1, manager.snapshot.value.combinedGeminiUsedRequests)
        assertEquals(200, manager.snapshot.value.combinedGeminiUsedChars)

        // Advance 25 hours so Pacific Date is definitely next day
        nowMs += 25L * 3600L * 1000L
        manager.getOrderedReadyGeminiSlots() // triggers rollover check
        assertEquals(0, manager.snapshot.value.combinedGeminiUsedRequests)
        assertEquals(0, manager.snapshot.value.combinedGeminiUsedChars)
    }

    @Test
    fun quotaResetCountdownFormatsValidHmsAndClipEstimates() {
        val msRemaining = QuotaResetMath.millisUntilPacificMidnight()
        assertTrue(msRemaining in 0L..(24L * 3600L * 1000L))
        val hms = QuotaResetMath.formatCountdownHms(3_665_000L)
        assertEquals("01:01:05", hms)
        assertTrue(QuotaResetMath.estimateRemainingClips(250, 180) >= 200)
        assertEquals(0, QuotaResetMath.estimateRemainingClips(0, 180))
    }

    @Test
    fun groqIsPrioritizedBeforeGeminiForTextEnhanceRouting() {
        val manager = ApiQuotaAndKeyManager(
            storage = InMemoryQuotaPersistence(),
            geminiSlots = listOf(
                ConfiguredKeySlot("g1", ApiProviderType.GEMINI, "GEMINI_API_KEY", "AIzaSyKeyOne1234567890", false, 250),
            ),
            groqSlotConfig = ConfiguredKeySlot("groq_primary", ApiProviderType.GROQ, "GROQ_API_KEY", "gsk_valid_key_1234567890", false, 1000),
            startTicker = false,
        )

        // Groq must be PRIMARY for Smart Enhance and text tasks
        assertEquals("Groq Llama-3.3-70B", manager.snapshot.value.activeTextModel)
        assertEquals("Groq", manager.snapshot.value.shortEnhanceEngineLabel)

        // Disabling Groq falls back directly to Gemini Flash-Lite
        manager.setGroqEnabled(false)
        assertEquals("gemini-3.5-flash-lite", manager.snapshot.value.activeTextModel)
        assertEquals("Gemini", manager.snapshot.value.shortEnhanceEngineLabel)
    }

    @Test
    fun clonedVoiceEntityConvertsToVoiceProfileAndResolvesById() {
        val cloned = com.example.data.local.ClonedVoiceEntity(
            id = "cv_12345",
            userId = "demo_local_user",
            name = "My Real Voice",
            spacePresetId = "chatterbox",
            customSpaceUrl = "",
            languageCode = "hi",
            sampleFilePath = "/tmp/cloned_sample.wav",
            sampleDurationSec = 16.5f,
            sampleRmsDb = -18.2f,
            sampleQualityStatus = "GOOD",
            lastOutputFilePath = null,
            lastSynthesizedText = "नमस्ते भाई",
            createdAtMs = 1_760_000_000_000L,
        )
        val profile = cloned.toVoiceProfile()
        assertEquals("cv_12345", profile.id)
        assertEquals("My Real Voice", profile.nameEn)
        assertEquals("My Real Voice", profile.nameHi)
        assertTrue(profile.styleTagEn.contains("My Cloned Voice"))
        assertEquals("hi", profile.languageCode)

        val resolved = com.example.studio.resolveVoiceById(
            id = "cv_12345",
            designedVoices = emptyList(),
            clonedVoices = listOf(cloned),
        )
        assertEquals("cv_12345", resolved.id)
        assertEquals("My Real Voice", resolved.nameEn)
    }

    @Test
    fun all18HaryanviMaleAnd2FemaleVoicesHaveAuthenticDirectionAndDistinctBaseVoices() {
        val haryanviVoices = com.example.data.model.VoiceCatalog.voices.filter {
            it.category == com.example.data.model.VoiceCategory.HARYANVI
        }
        val haryanviMale = haryanviVoices.filter { it.gender == com.example.data.model.VoiceGender.MALE }
        val haryanviFemale = haryanviVoices.filter { it.gender == com.example.data.model.VoiceGender.FEMALE }

        assertEquals(20, haryanviVoices.size)
        assertEquals(18, haryanviMale.size)
        assertEquals(2, haryanviFemale.size)
        // All 16 official Gemini male voices are utilized across the 18 Haryanvi male voices
        assertEquals(16, haryanviMale.map { it.prebuiltVoiceName }.toSet().size)
        assertEquals(2, haryanviFemale.map { it.prebuiltVoiceName }.toSet().size)
        assertEquals(20, haryanviVoices.map { it.id }.toSet().size)
        assertTrue(haryanviVoices.all { it.styleInstruction.contains("Haryanvi", ignoreCase = true) })
        assertTrue(haryanviVoices.all { it.sampleText.isNotBlank() })
        assertTrue(com.example.data.repository.VoxRepository.VOICE_SAMPLE_CACHE_VERSION >= 2)
    }

    @Test
    fun gemini24kPcmToWavDecodingHandlesMimeRateOddBytesAndBigEndian() {
        val rawPcm = ByteArray(4801) // intentionally odd byte count
        val wav = com.example.data.remote.GroqApiClient.decodeGeminiAudioChunksToWav(
            listOf(rawPcm to "audio/L16;codec=pcm;rate=24000")
        )
        val parsed = com.example.audio.StudioAudioProcessor.parseWav(wav)
        assertEquals(24000, parsed.sampleRate)
        assertEquals(1, parsed.channels)
        assertEquals(16, parsed.bitsPerSample)
        assertEquals(4800, parsed.pcmBytes.size)

        // Verify big-endian L16 byte swap produces exact expected little-endian sample (0x0102 -> 0x02, 0x01)
        val beWav = com.example.data.remote.GroqApiClient.decodeGeminiAudioChunksToWav(
            listOf(byteArrayOf(0x01, 0x02, 0x03, 0x04) to "audio/L16;rate=24000;endianness=big")
        )
        val parsedBe = com.example.audio.StudioAudioProcessor.parseWav(beWav)
        assertEquals(0x02.toByte(), parsedBe.pcmBytes[0])
        assertEquals(0x01.toByte(), parsedBe.pcmBytes[1])
    }

    @Test
    fun studioMasteringRemovesDcOffsetAndPreventsClipping() {
        val sampleRate = 24000
        val count = sampleRate / 2
        val floats = FloatArray(count) { i ->
            // 180 Hz vocal fundamental + 3.2 kHz presence harmonic + DC offset
            val t = i.toDouble() / sampleRate
            (0.25 * kotlin.math.sin(2.0 * Math.PI * 180.0 * t) +
                0.15 * kotlin.math.sin(2.0 * Math.PI * 3200.0 * t) +
                0.12).toFloat()
        }
        val rawWav = com.example.audio.StudioAudioProcessor.floatsToWavBytes(floats, sampleRate)
        val (masteredWav, durMs) = com.example.audio.StudioAudioProcessor.masterWav(
            rawWavBytes = rawWav,
            bassGainDb = 4.5f,
            clarityGainDb = 3.5f,
            normalizeVolume = true,
        )
        assertTrue(durMs in 450L..550L)
        val parsed = com.example.audio.StudioAudioProcessor.parseWav(masteredWav)
        val outFloats = com.example.audio.StudioAudioProcessor.pcm16ToFloats(parsed.pcmBytes)
        val peak = outFloats.maxOf { kotlin.math.abs(it) }
        val mean = outFloats.average()
        assertTrue("Mastered peak should never clip (got $peak)", peak <= 0.985f)
        assertTrue("DC offset should be removed (got $mean)", kotlin.math.abs(mean) < 0.02)
    }

    @Test
    fun identicalScriptAudioCacheKeyIsDeterministicAndSensitiveToParameters() {
        val k1 = com.example.data.repository.VoxRepository.computeSpeechCacheKey(
            rawInput = "राम राम भाई, के हाल सै?",
            voiceId = "hr_theth_bhai",
            prebuiltVoiceName = "Algenib",
            customStyle = "",
            speed = 1.0f,
            preferredModel = "gemini-3.8-flash-lite-tts",
            quotaSaverSingleCall = true,
            masteringPreset = "STUDIO_WARMTH",
            bassGainDb = 2.2f,
            clarityGainDb = 2.6f,
            normalizeVolume = true,
        )
        val k2 = com.example.data.repository.VoxRepository.computeSpeechCacheKey(
            rawInput = "  राम राम भाई, के हाल सै?  ",
            voiceId = "hr_theth_bhai",
            prebuiltVoiceName = "Algenib",
            customStyle = "",
            speed = 1.0f,
            preferredModel = "gemini-3.8-flash-lite-tts",
            quotaSaverSingleCall = true,
            masteringPreset = "STUDIO_WARMTH",
            bassGainDb = 2.2f,
            clarityGainDb = 2.6f,
            normalizeVolume = true,
        )
        val kDifferentVoice = com.example.data.repository.VoxRepository.computeSpeechCacheKey(
            rawInput = "राम राम भाई, के हाल सै?",
            voiceId = "hr_tau",
            prebuiltVoiceName = "Rasalgethi",
            customStyle = "",
            speed = 1.0f,
            preferredModel = "gemini-3.8-flash-lite-tts",
            quotaSaverSingleCall = true,
            masteringPreset = "STUDIO_WARMTH",
            bassGainDb = 2.2f,
            clarityGainDb = 2.6f,
            normalizeVolume = true,
        )

        assertEquals(k1, k2)
        assertFalse(k1 == kDifferentVoice)
        assertEquals(32, k1.length)
    }
}
