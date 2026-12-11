package com.example

import com.example.data.remote.GroqApiClient
import com.example.video.GeminiFlashCaptionService
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class VideoCaptionJsonRobolectricTest {

    @Test
    fun whisperVerboseJsonParsesWordAndSegmentTimestamps() {
        val sampleJson = """
            {
              "text": "Hello bhai kya haal hai",
              "segments": [
                {"start": 0.0, "end": 2.4, "text": "Hello bhai kya haal hai"}
              ],
              "words": [
                {"word": "Hello", "start": 0.0, "end": 0.4},
                {"word": "bhai", "start": 0.45, "end": 0.9},
                {"word": "kya", "start": 0.95, "end": 1.3},
                {"word": "haal", "start": 1.35, "end": 1.8},
                {"word": "hai", "start": 1.85, "end": 2.35}
              ]
            }
        """.trimIndent()

        val parsed = GroqApiClient.parseVerboseWhisperJson(sampleJson)
        assertEquals("Hello bhai kya haal hai", parsed.fullText)
        assertEquals(1, parsed.lines.size)
        assertEquals(5, parsed.lines.first().words.size)
        assertEquals("bhai", parsed.lines.first().words[1].word)
        assertEquals(450L, parsed.lines.first().words[1].startMs)
    }

    @Test
    fun geminiTimedCaptionJsonParsesCleanly() {
        val raw = """
            ```json
            {
              "fullText": "राम राम भाई सब बढ़िया",
              "lines": [
                {"startMs": 0, "endMs": 1800, "text": "राम राम भाई"},
                {"startMs": 1850, "endMs": 3600, "text": "सब बढ़िया"}
              ]
            }
            ```
        """.trimIndent()
        val parsed = GeminiFlashCaptionService.parseGeminiTimedJson(raw, 4000L)

        assertEquals(2, parsed.lines.size)
        assertEquals(3, parsed.lines[0].words.size)
        assertEquals("राम", parsed.lines[0].words[0].word)
    }

    @Test
    fun geminiTtsRestPayloadsNeverIncludeSystemInstructionAndUseSpeechMetadata() {
        val service = com.example.data.remote.GeminiTtsService(quotaManager = null)
        val voiceOne = com.example.data.model.VoiceCatalog.defaultVoice
        val voiceTwo = com.example.data.model.VoiceCatalog.defaultSecondSpeaker

        val singlePayload = service.buildSingleSpeakerRestPayload(
            styledParts = listOf("राम राम भाई" to "warm casual Haryanvi tone"),
            voice = voiceOne,
        )
        org.junit.Assert.assertFalse(singlePayload.has("systemInstruction"))
        val singlePart = singlePayload.getJSONArray("contents")
            .getJSONObject(0)
            .getJSONArray("parts")
            .getJSONObject(0)
        assertEquals("राम राम भाई", singlePart.getString("text"))
        assertEquals("warm casual Haryanvi tone", singlePart.getJSONObject("speechMetadata").getString("style"))

        val multiPayload = service.buildMultiSpeakerRestPayload(
            turns = listOf(1 to "Kya haal hai?", 2 to "Sab badhiya bhai!"),
            speakerOne = voiceOne,
            speakerTwo = voiceTwo,
            customStyle = "friendly",
            paceHint = null,
        )
        org.junit.Assert.assertFalse(multiPayload.has("systemInstruction"))
        val multiParts = multiPayload.getJSONArray("contents")
            .getJSONObject(0)
            .getJSONArray("parts")
        assertEquals(2, multiParts.length())
        assertEquals("Speaker 1", multiParts.getJSONObject(0).getJSONObject("speechMetadata").getString("speaker"))
        assertEquals("Speaker 2", multiParts.getJSONObject(1).getJSONObject("speechMetadata").getString("speaker"))
    }
}
