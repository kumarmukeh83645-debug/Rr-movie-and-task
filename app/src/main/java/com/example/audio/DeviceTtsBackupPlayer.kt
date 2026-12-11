package com.example.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.model.ScriptTagParser
import com.example.data.model.VoiceCategory
import com.example.data.model.VoiceGender
import com.example.data.model.VoiceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.UUID

private const val TAG = "DeviceTtsBackupPlayer"

data class DeviceTtsState(
    val isInitialized: Boolean = false,
    val isSpeaking: Boolean = false,
    val statusNote: String? = null,
)

class DeviceTtsBackupPlayer(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var pendingSpeakRequest: Triple<String, VoiceProfile, Float>? = null

    private val _state = MutableStateFlow(DeviceTtsState())
    val state: StateFlow<DeviceTtsState> = _state.asStateFlow()

    private fun ensureInitialized() {
        if (tts != null) return
        tts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _state.update { it.copy(isSpeaking = true, statusNote = "Speaking via Device Voice (0 API)") }
                    }

                    override fun onDone(utteranceId: String?) {
                        _state.update { it.copy(isSpeaking = false, statusNote = "Device Voice finished") }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _state.update { it.copy(isSpeaking = false, statusNote = "Device Voice playback error") }
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        _state.update { it.copy(isSpeaking = false, statusNote = "Device Voice error ($errorCode)") }
                    }
                })
                _state.update { it.copy(isInitialized = true) }
                pendingSpeakRequest?.let { (text, voice, speed) ->
                    pendingSpeakRequest = null
                    performSpeak(text, voice, speed)
                }
            } else {
                Log.w(TAG, "Android TextToSpeech initialization failed with status=$status")
                _state.update {
                    it.copy(
                        isInitialized = false,
                        isSpeaking = false,
                        statusNote = "Android Device TTS engine unavailable on this device.",
                    )
                }
            }
        }
    }

    fun speak(rawText: String, voice: VoiceProfile, speed: Float) {
        val cleanText = ScriptTagParser.scrubAllTagsForPlainSpeech(rawText)
        if (cleanText.isBlank()) {
            _state.update { it.copy(statusNote = "Enter script text first to play with Free Device Voice.") }
            return
        }
        if (tts == null || !_state.value.isInitialized) {
            pendingSpeakRequest = Triple(cleanText, voice, speed)
            ensureInitialized()
            return
        }
        performSpeak(cleanText, voice, speed)
    }

    private fun performSpeak(cleanText: String, voice: VoiceProfile, speed: Float) {
        val engine = tts ?: return
        val hasDevanagari = cleanText.any { it in '\u0900'..'\u097F' }
        val preferHindi = hasDevanagari || voice.category in listOf(
            VoiceCategory.HARYANVI,
            VoiceCategory.HINDI,
            VoiceCategory.PUNJABI_HINGLISH,
        )

        val preferredLocale = if (preferHindi) {
            Locale.forLanguageTag("hi-IN")
        } else {
            Locale.forLanguageTag("en-IN")
        }

        val langStatus = engine.setLanguage(preferredLocale)
        if (langStatus == TextToSpeech.LANG_MISSING_DATA || langStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.ENGLISH)
        }

        engine.setSpeechRate(speed.coerceIn(0.6f, 1.6f))
        engine.setPitch(if (voice.gender == VoiceGender.FEMALE) 1.06f else 0.97f)

        val utteranceId = "vox_dev_${UUID.randomUUID()}"
        engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        _state.update { it.copy(isSpeaking = true, statusNote = "Playing Free Device Voice (0 API)") }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (_: Exception) {
        }
        _state.update { it.copy(isSpeaking = false) }
    }

    fun release() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        _state.value = DeviceTtsState()
    }
}
