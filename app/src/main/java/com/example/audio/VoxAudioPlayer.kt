package com.example.audio

import android.media.MediaPlayer
import android.media.PlaybackParams
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

private const val TAG = "VoxAudioPlayer"

data class PlayerState(
    val activeTrackId: String? = null,
    val activeVoiceName: String = "",
    val activeSubtitle: String = "",
    val activeFile: File? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isSampleTrack: Boolean = false,
    val engineBadge: String = "Gemini Flash TTS",
)

class VoxAudioPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var tickerJob: Job? = null

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    fun playFile(
        trackId: String,
        file: File,
        voiceName: String,
        subtitle: String,
        speed: Float,
        isSample: Boolean = false,
        engineBadge: String = "Gemini Flash TTS",
    ) {
        if (!file.exists()) {
            Log.e(TAG, "Audio file missing: ${file.absolutePath}")
            return
        }
        releasePlayerOnly()

        try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                applySpeedSafely(this, speed)
                setOnCompletionListener {
                    stopTicker()
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            positionMs = it.durationMs,
                        )
                    }
                }
                start()
            }
            mediaPlayer = mp
            val dur = mp.duration.toLong().coerceAtLeast(0L)
            _state.value = PlayerState(
                activeTrackId = trackId,
                activeVoiceName = voiceName,
                activeSubtitle = subtitle,
                activeFile = file,
                isPlaying = true,
                positionMs = 0L,
                durationMs = dur,
                playbackSpeed = speed,
                isSampleTrack = isSample,
                engineBadge = engineBadge,
            )
            startTicker()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to play audio file", e)
            releasePlayerOnly()
        }
    }

    fun togglePlayPause() {
        val mp = mediaPlayer ?: run {
            val file = _state.value.activeFile ?: return
            playFile(
                trackId = _state.value.activeTrackId ?: "replay",
                file = file,
                voiceName = _state.value.activeVoiceName,
                subtitle = _state.value.activeSubtitle,
                speed = _state.value.playbackSpeed,
                isSample = _state.value.isSampleTrack,
                engineBadge = _state.value.engineBadge,
            )
            return
        }

        try {
            if (mp.isPlaying) {
                mp.pause()
                stopTicker()
                _state.update { it.copy(isPlaying = false, positionMs = mp.currentPosition.toLong()) }
            } else {
                if (mp.currentPosition >= mp.duration - 100) {
                    mp.seekTo(0)
                }
                applySpeedSafely(mp, _state.value.playbackSpeed)
                mp.start()
                _state.update { it.copy(isPlaying = true) }
                startTicker()
            }
        } catch (e: Exception) {
            Log.e(TAG, "togglePlayPause failed", e)
        }
    }

    fun seekBy(deltaMs: Long) {
        val mp = mediaPlayer ?: return
        try {
            val dur = mp.duration.coerceAtLeast(0)
            val target = (mp.currentPosition + deltaMs.toInt()).coerceIn(0, dur)
            mp.seekTo(target)
            _state.update { it.copy(positionMs = target.toLong()) }
        } catch (e: Exception) {
            Log.e(TAG, "seekBy failed", e)
        }
    }

    fun seekTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        try {
            val dur = mp.duration.coerceAtLeast(0)
            val target = positionMs.toInt().coerceIn(0, dur)
            mp.seekTo(target)
            _state.update { it.copy(positionMs = target.toLong()) }
        } catch (e: Exception) {
            Log.e(TAG, "seekTo failed", e)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.6f, 1.6f)
        _state.update { it.copy(playbackSpeed = clamped) }
        val mp = mediaPlayer ?: return
        if (mp.isPlaying) {
            applySpeedSafely(mp, clamped)
        }
    }

    fun stopAndClear() {
        releasePlayerOnly()
        _state.value = PlayerState()
    }

    private fun applySpeedSafely(mp: MediaPlayer, speed: Float) {
        try {
            val clamped = speed.coerceIn(0.6f, 1.6f)
            mp.playbackParams = PlaybackParams().setSpeed(clamped)
        } catch (e: Exception) {
            Log.w(TAG, "PlaybackParams speed adjustment unsupported", e)
        }
    }

    private fun startTicker() {
        stopTicker()
        tickerJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer ?: break
                if (mp.isPlaying) {
                    _state.update {
                        it.copy(
                            positionMs = mp.currentPosition.toLong().coerceAtLeast(0L),
                            durationMs = mp.duration.toLong().coerceAtLeast(it.durationMs),
                        )
                    }
                }
                delay(100L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun releasePlayerOnly() {
        stopTicker()
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }

    fun release() {
        stopAndClear()
    }
}
