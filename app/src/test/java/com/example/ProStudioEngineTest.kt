package com.example

import com.example.audio.StudioAudioProcessor
import com.example.data.local.DesignedVoiceEntity
import com.example.data.model.VoiceCatalog
import com.example.data.model.VoiceCategory
import com.example.data.model.VoiceGender
import com.example.studio.DesignerAccentOption
import com.example.studio.DesignerAgeGroup
import com.example.studio.DesignerGenderOption
import com.example.studio.DesignerStyleOption
import com.example.studio.DubSegment
import com.example.studio.DubTimelineMath
import com.example.studio.LongFormEmotionStyle
import com.example.studio.LongFormParagraphBlock
import com.example.studio.LongFormParagraphSplitter
import com.example.studio.ScribeFormatter
import com.example.studio.ScribeSegment
import com.example.studio.TimedWavClip
import com.example.studio.VoiceDesignerCatalog
import com.example.studio.VoiceDesignerParser
import com.example.studio.resolveVoiceById
import com.example.studio.toVoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class ProStudioEngineTest {

    @Test
    fun scribeFormatterFormatsTimestampsPlainTextAndSrtCorrectly() {
        assertEquals("01:05", ScribeFormatter.formatClockTimestamp(65_000L))
        assertEquals("00:01:05,250", ScribeFormatter.formatSrtTimestamp(65_250L))

        val segments = listOf(
            ScribeSegment(speaker = "Speaker 1", startMs = 0L, endMs = 2_400L, text = "Hello bhai, kya haal hai?"),
            ScribeSegment(speaker = "Speaker 2", startMs = 2_500L, endMs = 5_100L, text = "Sab badhiya!"),
        )

        val plain = ScribeFormatter.toPlainText(segments)
        assertTrue(plain.contains("[00:00 - 00:02] Speaker 1:"))
        assertTrue(plain.contains("Sab badhiya!"))

        val srt = ScribeFormatter.toSrtText(segments)
        assertTrue(srt.contains("1\n00:00:00,000 --> 00:00:02,400\n[Speaker 1] Hello bhai, kya haal hai?"))
        assertTrue(srt.contains("2\n00:00:02,500 --> 00:00:05,100\n[Speaker 2] Sab badhiya!"))
    }

    @Test
    fun scribeParseDiarizedJsonHandlesMarkdownAndFallbacks() {
        val raw = """
            ```json
            {
              "fullText": "Speaker 1: Ram Ram. Speaker 2: Badhiya!",
              "segments": [
                {"speaker": "Speaker 1", "startMs": 0, "endMs": 1400, "text": "Ram Ram"},
                {"speaker": "Speaker 2", "startMs": 1500, "endMs": 3100, "text": "Badhiya!"}
              ]
            }
            ```
        """.trimIndent()
        val parsed = ScribeFormatter.parseDiarizedJson(raw, 4000L)
        assertEquals(2, parsed.size)
        assertEquals("Speaker 1", parsed[0].speaker)
        assertEquals("Speaker 2", parsed[1].speaker)
        assertEquals("Badhiya!", parsed[1].text)
    }

    @Test
    fun voiceDesignerParserReturnsThreeDistinctValidCandidatesAndMapsCustomVoice() {
        val invalidJsonCandidates = VoiceDesignerParser.parseThreeCandidates(
            rawJson = "not json",
            promptText = "Deep warm Hindi narrator for late-night stories",
            age = DesignerAgeGroup.MATURE,
            gender = DesignerGenderOption.MALE,
            accent = DesignerAccentOption.HINDI,
            style = DesignerStyleOption.DEEP_NARRATOR,
        )
        assertEquals(3, invalidJsonCandidates.size)
        assertEquals(3, invalidJsonCandidates.map { it.prebuiltVoiceName }.toSet().size)
        assertTrue(invalidJsonCandidates.all { it.prebuiltVoiceName in VoiceDesignerCatalog.MALE_PREBUILT_VOICES })

        val validJson = """
            {
              "samples": [
                {"title": "Radio Host", "prebuiltVoiceName": "Kore", "styleInstruction": "Warm Hindi studio host", "sampleText": "Namaste!", "bassGainDb": 2.4, "clarityGainDb": 3.0},
                {"title": "Soft Story", "prebuiltVoiceName": "Aoede", "styleInstruction": "Soft intimate narration", "sampleText": "Suniye...", "bassGainDb": 3.1, "clarityGainDb": 2.2},
                {"title": "Bright Intro", "prebuiltVoiceName": "Zephyr", "styleInstruction": "Upbeat podcast intro", "sampleText": "Welcome!", "bassGainDb": 1.5, "clarityGainDb": 3.8}
              ]
            }
        """.trimIndent()
        val parsed = VoiceDesignerParser.parseThreeCandidates(
            rawJson = validJson,
            promptText = "Friendly female Hindi podcaster",
            age = DesignerAgeGroup.YOUNG,
            gender = DesignerGenderOption.FEMALE,
            accent = DesignerAccentOption.HINDI,
            style = DesignerStyleOption.WARM,
        )
        assertEquals(3, parsed.size)
        assertEquals("Kore", parsed[0].prebuiltVoiceName)
        assertEquals("Aoede", parsed[1].prebuiltVoiceName)
        assertEquals("Zephyr", parsed[2].prebuiltVoiceName)

        val savedEntity = DesignedVoiceEntity(
            id = "dv_test_1",
            userId = "u1",
            name = "My Custom Haryanvi Buddy",
            ageGroup = "Young (18–25)",
            genderLabel = "Male",
            accentTag = "Haryanvi",
            styleTag = "Casual Friend",
            promptDescription = "Friendly Haryanvi brother",
            prebuiltVoiceName = "Puck",
            languageCode = null,
            styleInstruction = "Warm Haryanvi brotherly tone",
            sampleText = "Ram Ram bhai!",
            bassGainDb = 2.0f,
            clarityGainDb = 2.5f,
            sampleWavPath = "/tmp/fake.wav",
            createdAtMs = 100L,
        )
        val profile = savedEntity.toVoiceProfile()
        assertEquals(VoiceGender.MALE, profile.gender)
        assertEquals(VoiceCategory.HARYANVI, profile.category)
        assertEquals("My Custom Haryanvi Buddy", resolveVoiceById("dv_test_1", listOf(savedEntity)).nameEn)
        assertEquals(VoiceCatalog.defaultVoice.id, resolveVoiceById("non_existent_id", listOf(savedEntity)).id)
    }

    @Test
    fun dubTimelineMathAlignsClipsAndParsesTranslationsWithoutOverlap() {
        // Build two 0.5-second 24kHz sine WAV clips
        val sr = 24_000
        val halfSec = FloatArray(sr / 2) { i -> kotlin.math.sin(2.0 * Math.PI * 440.0 * i / sr).toFloat() * 0.4f }
        val wavClip = StudioAudioProcessor.floatsToWavBytes(halfSec, sr)

        // Clip 1 starts at 0ms (500ms long -> ends at 500ms); Clip 2 asks for 200ms -> should shift past 500ms + 80ms gap
        val (mergedBytes, durationMs) = DubTimelineMath.alignDubbedClipsToWav(
            clips = listOf(
                TimedWavClip(startMs = 0L, wavBytes = wavClip),
                TimedWavClip(startMs = 200L, wavBytes = wavClip),
            ),
            sampleRate = sr,
            minTotalDurationMs = 900L,
        )
        assertEquals("RIFF", String(mergedBytes.copyOfRange(0, 4), Charsets.US_ASCII))
        assertTrue("Expected aligned duration >= 1000ms, got $durationMs", durationMs >= 1000L)

        val baseSegs = listOf(
            DubSegment(speaker = "Speaker 1", startMs = 0L, endMs = 1200L, originalText = "Hello there", translatedText = ""),
            DubSegment(speaker = "Speaker 2", startMs = 1300L, endMs = 2600L, originalText = "How are you?", translatedText = ""),
        )
        val translated = DubTimelineMath.parseTranslationsJson(
            rawText = """{"translations":[{"index":0,"translatedText":"नमस्ते दोस्त"},{"index":1,"translatedText":"कैसे हो आप?"}]}""",
            baseSegments = baseSegs,
        )
        assertEquals("नमस्ते दोस्त", translated[0].translatedText)
        assertEquals("कैसे हो आप?", translated[1].translatedText)
    }

    @Test
    fun longFormParagraphSplitterChunksLongTextAndRoundTripsJson() {
        val longPara = buildString {
            repeat(10) { idx ->
                append("यह वाक्य नंबर ${idx + 1} है जो ऑडियोबुक टेस्टिंग के लिए लिखा गया है। ")
            }
        }
        val script = "पहला पैराग्राफ छोटा है।\n\n$longPara"
        val blocks = LongFormParagraphSplitter.splitScriptIntoBlocks(script, VoiceCatalog.defaultVoice)
        assertTrue("Expected >= 3 blocks when splitting long paragraph, got ${blocks.size}", blocks.size >= 3)

        val customized = blocks.mapIndexed { idx, block ->
            if (idx == 0) {
                block.copy(
                    emotionStyle = LongFormEmotionStyle.DRAMATIC,
                    pauseAfterSec = 1.8f,
                    renderedWavPath = "/tmp/b0.wav",
                    durationMs = 2400L,
                )
            } else block
        }
        val json = LongFormParagraphSplitter.toJson(customized)
        val restored: List<LongFormParagraphBlock> = LongFormParagraphSplitter.fromJson(json)
        assertEquals(customized.size, restored.size)
        assertEquals(LongFormEmotionStyle.DRAMATIC, restored[0].emotionStyle)
        assertEquals(1.8f, restored[0].pauseAfterSec, 0.01f)
        assertEquals("/tmp/b0.wav", restored[0].renderedWavPath)
        assertEquals(2400L, restored[0].durationMs)
    }
}
