package com.example

import com.example.audio.StudioAudioProcessor
import com.example.data.model.EnhanceIntensity
import com.example.data.model.ScriptTagParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sin

class ScriptAndAudioEngineTest {

    @Test
    fun sanitizeBlocksLaughOnSeriousScriptAndStripsSfxWhenDisabled() {
        val raw = "[serious] आज की मुख्य रिपोर्ट देखें। [laugh] मौसम विभाग ने अलर्ट जारी किया है। [sfx: whoosh]"
        val sanitized = ScriptTagParser.sanitizeAiEnhancedScript(
            aiScript = raw,
            detectedMood = "serious",
            allowSoundEffects = false,
            intensity = EnhanceIntensity.BALANCED,
        )
        assertTrue(sanitized.contains("[serious]"))
        assertFalse(sanitized.contains("[laugh]"))
        assertFalse(sanitized.contains("[sfx: whoosh]"))
    }

    @Test
    fun sanitizeCapsSfxAtThreeAndPreservesWords() {
        val raw = "[sfx: whoosh] भाई [excited] जीत गए! [sfx: pop] [pause 1.5s] अगली बात सुनो [sfx: bass drop] कमाल हो गया [sfx: applause]"
        val sanitized = ScriptTagParser.sanitizeAiEnhancedScript(
            aiScript = raw,
            detectedMood = "motivational",
            allowSoundEffects = true,
            intensity = EnhanceIntensity.DRAMATIC,
        )
        val tags = ScriptTagParser.extractTags(sanitized)
        val sfxCount = tags.count { it.item.sfxType != null }
        assertTrue(sfxCount in 1..3)
        assertTrue(sanitized.contains("भाई"))
        assertTrue(sanitized.contains("जीत गए"))
    }

    @Test
    fun parseForSynthesisNeverLeavesBracketTagsInCleanSpokenSegments() {
        val tagged = "[excited] राम-राम भाई! [pause 1.5s] [sfx: bass drop] आज कमाल होगा।"
        val plan = ScriptTagParser.parseForSynthesis(
            script = tagged,
            baseVoiceStyle = "Haryanvi male",
            customStyle = "",
            speed = 1.0f,
        )
        assertEquals(2, plan.segments.size)
        assertFalse(plan.fullCleanText.contains("["))
        assertFalse(plan.fullCleanText.contains("]"))
        assertEquals(1, plan.pauseCues.size)
        assertEquals(1.5f, plan.pauseCues.first().durationSeconds, 0.01f)
        assertEquals(1, plan.sfxCues.size)
    }

    @Test
    fun removeAndReplaceTagWorkPrecisely() {
        val script = "[excited] Hello [pause 0.7s] world [sfx: pop]"
        val removed = ScriptTagParser.removeTagAt(script, 1)
        assertEquals("[excited] Hello world [sfx: pop]", removed)

        val replaced = ScriptTagParser.replaceTagAt(removed, 1, "[sfx: whoosh]")
        assertEquals("[excited] Hello world [sfx: whoosh]", replaced)
    }

    @Test
    fun masterWavPreservesValidHeaderAndDuration() {
        val sr = 24000
        val samples = sr // 1.0 second
        val pcm = ByteArray(samples * 2)
        val buf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) {
            val s = (sin(2.0 * Math.PI * 220.0 * i / sr) * 10000).toInt().toShort()
            buf.putShort(i * 2, s)
        }
        val wav = StudioAudioProcessor.buildWavBytes(pcm, sampleRate = sr)
        val (mastered, durationMs) = StudioAudioProcessor.masterWav(
            rawWavBytes = wav,
            bassGainDb = 3.5f,
            clarityGainDb = 2.5f,
            normalizeVolume = true,
        )
        assertTrue(mastered.size > 44)
        assertEquals(1000L, durationMs)
    }
}
