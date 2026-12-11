package com.example.video

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import com.example.audio.AudioDecoderHelper
import com.example.audio.StudioAudioProcessor
import com.example.data.local.ClonedVoiceEntity
import com.example.data.model.SpeechHistoryDoc
import com.example.data.repository.VoxRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class VideoToolTab(val label: String) {
    FILTERS("Filters"),
    AUDIO_MIX("Audio Mix"),
    CAPTIONS("Captions"),
    STYLES_FONTS("Style & Fonts"),
    EXPORT("Export"),
}

data class VideoEditorUiState(
    val videoUri: Uri? = null,
    val videoDisplayName: String = "",
    val sourceMeta: VideoSourceMetadata? = null,
    val isLoadingVideo: Boolean = false,
    val thumbnails: List<Bitmap> = emptyList(),
    val timeline: VideoTimelineState = VideoTimelineState(),
    val playheadMs: Long = 0L,
    val isPlaying: Boolean = false,
    val aspectRatio: VideoAspectRatio = VideoAspectRatio.REELS_9_16,
    val colorAdjustment: ColorAdjustmentParams = ColorAdjustmentParams(),
    val audioMix: AudioMixConfig = AudioMixConfig(),
    val attachedVoice: AttachedVoiceSource? = null,
    val isAttachingAudio: Boolean = false,
    val captionLanguageMode: CaptionLanguageMode = CaptionLanguageMode.HINGLISH,
    val captions: List<CaptionLine> = emptyList(),
    val rawTranscriptText: String = "",
    val captionModelUsed: String? = null,
    val isGeneratingCaptions: Boolean = false,
    val captionError: String? = null,
    val captionStyle: CaptionStyleConfig = CaptionStyleConfig(),
    val activeToolTab: VideoToolTab = VideoToolTab.FILTERS,
    val exportStatus: VideoExportStatus = VideoExportStatus.Idle,
)

class VideoEditorController(
    private val repository: VoxRepository,
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val currentUserId: String,
    private val showSnackbar: (String) -> Unit,
    private val sendTranscriptToVoices: (String) -> Unit,
) {
    private val _state = MutableStateFlow(VideoEditorUiState())
    val state: StateFlow<VideoEditorUiState> = _state.asStateFlow()

    private var loadThumbJob: Job? = null
    private var exportJob: Job? = null

    fun selectToolTab(tab: VideoToolTab) {
        _state.update { it.copy(activeToolTab = tab) }
    }

    fun loadVideoUri(uri: Uri) {
        loadThumbJob?.cancel()
        val displayName = resolveUriDisplayName(uri) ?: "Selected Video"
        scope.launch {
            _state.update {
                it.copy(
                    videoUri = uri,
                    videoDisplayName = displayName,
                    isLoadingVideo = true,
                    isPlaying = false,
                    playheadMs = 0L,
                    captionError = null,
                    exportStatus = VideoExportStatus.Idle,
                )
            }
            val metaRes = VideoAudioMixer.inspectVideo(appContext, uri)
            metaRes.fold(
                onSuccess = { meta ->
                    val defaultAspect = when {
                        meta.width > meta.height && meta.rotationDegrees % 180 == 0 -> VideoAspectRatio.YOUTUBE_16_9
                        meta.width == meta.height -> VideoAspectRatio.SQUARE_1_1
                        else -> VideoAspectRatio.REELS_9_16
                    }
                    _state.update {
                        it.copy(
                            sourceMeta = meta,
                            isLoadingVideo = false,
                            timeline = VideoTimelineState.initial(meta.durationMs),
                            aspectRatio = defaultAspect,
                            thumbnails = emptyList(),
                            playheadMs = 0L,
                        )
                    }
                    loadThumbJob = scope.launch {
                        val thumbs = VideoAudioMixer.extractThumbnailStrip(
                            context = appContext,
                            uri = uri,
                            durationMs = meta.durationMs,
                            count = 14,
                        )
                        _state.update { it.copy(thumbnails = thumbs) }
                    }
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            isLoadingVideo = false,
                            videoUri = null,
                            sourceMeta = null,
                        )
                    }
                    showSnackbar(err.localizedMessage ?: "Failed to load selected video.")
                },
            )
        }
    }

    fun setPlaying(playing: Boolean) {
        _state.update { it.copy(isPlaying = playing) }
    }

    fun togglePlayPause() {
        _state.update { cur ->
            if (cur.videoUri == null) return@update cur
            val atEnd = cur.playheadMs >= (cur.timeline.totalTimelineDurationMs - 80L).coerceAtLeast(0L)
            if (!cur.isPlaying && atEnd) {
                cur.copy(isPlaying = true, playheadMs = 0L)
            } else {
                cur.copy(isPlaying = !cur.isPlaying)
            }
        }
    }

    fun updatePlayheadMs(ms: Long) {
        _state.update { cur ->
            val maxMs = cur.timeline.totalTimelineDurationMs.coerceAtLeast(0L)
            cur.copy(playheadMs = ms.coerceIn(0L, maxMs))
        }
    }

    // ==================== TIMELINE CUTS, TRIM, SPLIT, DELETE, UNDO ====================

    fun trimHeadToSourceMs(sourceMs: Long) {
        _state.update { cur ->
            val next = cur.timeline.trimHeadToTimelineDelta(sourceMs)
            cur.copy(
                timeline = next,
                playheadMs = cur.playheadMs.coerceIn(0L, next.totalTimelineDurationMs),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun trimTailToSourceMs(sourceMs: Long) {
        _state.update { cur ->
            val next = cur.timeline.trimTailToSourceMs(sourceMs)
            cur.copy(
                timeline = next,
                playheadMs = cur.playheadMs.coerceIn(0L, next.totalTimelineDurationMs),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun splitAtPlayhead() {
        _state.update { cur ->
            val next = cur.timeline.splitAtTimelineMs(cur.playheadMs)
            if (next.segments.size == cur.timeline.segments.size) {
                showSnackbar("Move playhead inside a clip (at least 0.3s away from edges) to split.")
                cur
            } else {
                cur.copy(timeline = next, exportStatus = VideoExportStatus.Idle)
            }
        }
    }

    fun selectSegment(segmentId: String) {
        _state.update { it.copy(timeline = it.timeline.selectSegment(segmentId)) }
    }

    fun deleteSelectedSegment() {
        _state.update { cur ->
            if (cur.timeline.segments.size <= 1) {
                showSnackbar("At least one video segment must remain on the timeline.")
                return@update cur
            }
            val next = cur.timeline.deleteSelectedSegment()
            cur.copy(
                timeline = next,
                isPlaying = false,
                playheadMs = cur.playheadMs.coerceIn(0L, next.totalTimelineDurationMs),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun undoTimelineEdit() {
        _state.update { cur ->
            if (!cur.timeline.canUndo) return@update cur
            val next = cur.timeline.undo()
            cur.copy(
                timeline = next,
                playheadMs = cur.playheadMs.coerceIn(0L, next.totalTimelineDurationMs),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun setSpeed(speed: Float) {
        _state.update { cur ->
            val oldRatio = if (cur.timeline.totalTimelineDurationMs > 0L) {
                cur.playheadMs.toDouble() / cur.timeline.totalTimelineDurationMs.toDouble()
            } else 0.0
            val next = cur.timeline.withSpeed(speed)
            val newPlayhead = (oldRatio * next.totalTimelineDurationMs).toLong().coerceIn(0L, next.totalTimelineDurationMs)
            cur.copy(timeline = next, playheadMs = newPlayhead, exportStatus = VideoExportStatus.Idle)
        }
    }

    fun setAspectRatio(ratio: VideoAspectRatio) {
        _state.update { it.copy(aspectRatio = ratio, exportStatus = VideoExportStatus.Idle) }
    }

    // ==================== 8 LIVE FILTERS & ADJUSTMENTS ====================

    fun selectFilterPreset(preset: VideoFilterPreset) {
        _state.update { cur ->
            cur.copy(
                colorAdjustment = cur.colorAdjustment.copy(preset = preset),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun updateColorAdjustment(
        brightness: Float? = null,
        contrast: Float? = null,
        saturation: Float? = null,
    ) {
        _state.update { cur ->
            val adj = cur.colorAdjustment
            cur.copy(
                colorAdjustment = adj.copy(
                    brightness = brightness?.coerceIn(-0.45f, 0.45f) ?: adj.brightness,
                    contrast = contrast?.coerceIn(0.55f, 1.75f) ?: adj.contrast,
                    saturation = saturation?.coerceIn(0f, 2.0f) ?: adj.saturation,
                ),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun resetColorAdjustments() {
        _state.update {
            it.copy(
                colorAdjustment = ColorAdjustmentParams(),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    // ==================== DUAL AUDIO MIXER ====================

    fun attachHistorySpeech(item: SpeechHistoryDoc) {
        if (_state.value.isAttachingAudio) return
        scope.launch {
            _state.update { it.copy(isAttachingAudio = true) }
            val file = repository.resolveLocalHistoryFile(currentUserId, item)
            if (file != null && file.exists()) {
                val dur = StudioAudioProcessor.computeDurationMs(file)
                _state.update {
                    it.copy(
                        isAttachingAudio = false,
                        attachedVoice = AttachedVoiceSource(
                            id = "hist_${item.id}",
                            label = "${item.voiceName} (${item.languageLabel})",
                            sourceType = "AI Voiceover",
                            file = file,
                            durationMs = dur,
                        ),
                        exportStatus = VideoExportStatus.Idle,
                    )
                }
                showSnackbar("Attached AI voice: ${item.voiceName}")
            } else {
                _state.update { it.copy(isAttachingAudio = false) }
                showSnackbar("Audio file is not cached locally on this device.")
            }
        }
    }

    fun attachClonedVoice(voice: ClonedVoiceEntity) {
        val path = voice.lastOutputFilePath?.takeIf { File(it).exists() } ?: voice.sampleFilePath
        val file = File(path)
        if (!file.exists()) {
            showSnackbar("Cloned voice audio file was not found locally.")
            return
        }
        val dur = StudioAudioProcessor.computeDurationMs(file)
        _state.update {
            it.copy(
                attachedVoice = AttachedVoiceSource(
                    id = "clone_${voice.id}",
                    label = voice.name,
                    sourceType = "Cloned Voice",
                    file = file,
                    durationMs = dur,
                ),
                exportStatus = VideoExportStatus.Idle,
            )
        }
        showSnackbar("Attached cloned voice: ${voice.name}")
    }

    fun attachExternalAudioUri(uri: Uri) {
        if (_state.value.isAttachingAudio) return
        val name = resolveUriDisplayName(uri) ?: "Imported Audio"
        scope.launch {
            _state.update { it.copy(isAttachingAudio = true) }
            val dest = File(appContext.cacheDir, "video_attached_audio_${System.currentTimeMillis()}.wav")
            val res = AudioDecoderHelper.decodeAudioUriToNormalizedWav(appContext, uri, dest, targetSampleRate = 44100)
            res.fold(
                onSuccess = { wavFile ->
                    val dur = StudioAudioProcessor.computeDurationMs(wavFile)
                    _state.update {
                        it.copy(
                            isAttachingAudio = false,
                            attachedVoice = AttachedVoiceSource(
                                id = "ext_${UUID.randomUUID().toString().take(6)}",
                                label = name,
                                sourceType = "Imported Audio",
                                file = wavFile,
                                durationMs = dur,
                            ),
                            exportStatus = VideoExportStatus.Idle,
                        )
                    }
                    showSnackbar("Attached audio: $name")
                },
                onFailure = { err ->
                    _state.update { it.copy(isAttachingAudio = false) }
                    showSnackbar(err.localizedMessage ?: "Unable to decode selected audio file.")
                },
            )
        }
    }

    fun detachVoice() {
        _state.update { it.copy(attachedVoice = null, exportStatus = VideoExportStatus.Idle) }
    }

    fun updateAudioMix(
        originalVolume: Float? = null,
        originalMuted: Boolean? = null,
        voiceVolume: Float? = null,
        voiceMuted: Boolean? = null,
    ) {
        _state.update { cur ->
            val m = cur.audioMix
            cur.copy(
                audioMix = m.copy(
                    originalVolume = originalVolume?.coerceIn(0f, 1.5f) ?: m.originalVolume,
                    originalMuted = originalMuted ?: m.originalMuted,
                    voiceVolume = voiceVolume?.coerceIn(0f, 1.5f) ?: m.voiceVolume,
                    voiceMuted = voiceMuted ?: m.voiceMuted,
                ),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    // ==================== AUTO-CAPTIONS + LINE & STYLE EDITOR ====================

    fun setCaptionLanguageMode(mode: CaptionLanguageMode) {
        _state.update { it.copy(captionLanguageMode = mode) }
    }

    fun generateAutoCaptions() {
        val cur = _state.value
        val uri = cur.videoUri ?: run {
            showSnackbar("Upload an MP4 or WebM video first.")
            return
        }
        if (cur.isGeneratingCaptions) return

        scope.launch {
            _state.update { it.copy(isGeneratingCaptions = true, captionError = null) }
            val durationMs = cur.timeline.totalTimelineDurationMs
                .coerceAtLeast(cur.sourceMeta?.durationMs ?: 5000L)
            val res = repository.transcribeVideoTimedForCaptions(
                videoUri = uri,
                languageMode = cur.captionLanguageMode,
                durationMs = durationMs,
            )
            res.fold(
                onSuccess = { timed ->
                    _state.update {
                        it.copy(
                            isGeneratingCaptions = false,
                            captions = timed.lines,
                            rawTranscriptText = timed.fullText,
                            captionModelUsed = timed.modelUsed,
                            captionError = null,
                            exportStatus = VideoExportStatus.Idle,
                        )
                    }
                    showSnackbar("Generated ${timed.lines.size} caption lines • ${timed.modelUsed}")
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            isGeneratingCaptions = false,
                            captionError = err.localizedMessage ?: "Auto-caption generation failed.",
                        )
                    }
                },
            )
        }
    }

    fun sendCaptionsToVoicesTab() {
        val text = _state.value.captions.joinToString(" ") { it.text }.trim()
            .ifBlank { _state.value.rawTranscriptText.trim() }
        if (text.isEmpty()) return
        sendTranscriptToVoices(text.take(6000))
    }

    fun updateCaptionLineText(lineId: String, newText: String) {
        _state.update { cur ->
            val updated = cur.captions.map { line ->
                if (line.id != lineId) line
                else line.copy(
                    text = newText,
                    words = CaptionLayoutEngine.redistributeWordTimings(newText, line.startMs, line.endMs),
                )
            }
            cur.copy(
                captions = updated,
                rawTranscriptText = updated.joinToString(" ") { it.text },
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun updateCaptionLineTimes(lineId: String, newStartMs: Long, newEndMs: Long) {
        _state.update { cur ->
            val safeStart = newStartMs.coerceAtLeast(0L)
            val safeEnd = newEndMs.coerceAtLeast(safeStart + 200L)
            val updated = cur.captions.map { line ->
                if (line.id != lineId) line
                else line.copy(
                    startMs = safeStart,
                    endMs = safeEnd,
                    words = CaptionLayoutEngine.redistributeWordTimings(line.text, safeStart, safeEnd),
                )
            }.sortedBy { it.startMs }
            cur.copy(captions = updated, exportStatus = VideoExportStatus.Idle)
        }
    }

    fun splitCaptionLine(lineId: String) {
        _state.update { cur ->
            val idx = cur.captions.indexOfFirst { it.id == lineId }
            if (idx < 0) return@update cur
            val line = cur.captions[idx]
            val words = line.text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.size < 2) return@update cur
            val midWordIdx = words.size / 2
            val leftText = words.subList(0, midWordIdx).joinToString(" ")
            val rightText = words.subList(midWordIdx, words.size).joinToString(" ")
            val midMs = (line.startMs + line.endMs) / 2L
            val leftLine = CaptionLine(
                startMs = line.startMs,
                endMs = midMs,
                text = leftText,
                words = CaptionLayoutEngine.redistributeWordTimings(leftText, line.startMs, midMs),
            )
            val rightLine = CaptionLine(
                startMs = midMs,
                endMs = line.endMs,
                text = rightText,
                words = CaptionLayoutEngine.redistributeWordTimings(rightText, midMs, line.endMs),
            )
            val next = cur.captions.toMutableList().apply {
                removeAt(idx)
                add(idx, leftLine)
                add(idx + 1, rightLine)
            }
            cur.copy(captions = next, exportStatus = VideoExportStatus.Idle)
        }
    }

    fun deleteCaptionLine(lineId: String) {
        _state.update { cur ->
            val next = cur.captions.filterNot { it.id == lineId }
            cur.copy(
                captions = next,
                rawTranscriptText = next.joinToString(" ") { it.text },
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun addManualCaptionLine() {
        _state.update { cur ->
            val maxDur = cur.timeline.totalTimelineDurationMs.coerceAtLeast(3000L)
            val start = cur.playheadMs.coerceIn(0L, (maxDur - 500L).coerceAtLeast(0L))
            val end = (start + 2000L).coerceAtMost(maxDur).coerceAtLeast(start + 400L)
            val text = "New caption line"
            val newLine = CaptionLine(
                startMs = start,
                endMs = end,
                text = text,
                words = CaptionLayoutEngine.redistributeWordTimings(text, start, end),
            )
            cur.copy(
                captions = (cur.captions + newLine).sortedBy { it.startMs },
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun applyCaptionTemplate(preset: CaptionTemplatePreset) {
        _state.update { cur ->
            cur.copy(
                captionStyle = CaptionStyleConfig.fromTemplate(
                    preset = preset,
                    keepPosition = cur.captionStyle.verticalPosition,
                ),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    fun updateCaptionStyle(transform: (CaptionStyleConfig) -> CaptionStyleConfig) {
        _state.update { cur ->
            cur.copy(
                captionStyle = transform(cur.captionStyle),
                exportStatus = VideoExportStatus.Idle,
            )
        }
    }

    // ==================== REAL FINAL MP4 EXPORT ====================

    fun exportFinalVideo() {
        val cur = _state.value
        val uri = cur.videoUri ?: run {
            showSnackbar("Upload an MP4 or WebM video first.")
            return
        }
        val meta = cur.sourceMeta ?: run {
            showSnackbar("Video metadata is still loading.")
            return
        }
        if (cur.exportStatus is VideoExportStatus.Exporting) return

        exportJob?.cancel()
        exportJob = scope.launch {
            _state.update {
                it.copy(
                    isPlaying = false,
                    exportStatus = VideoExportStatus.Exporting(0.01f, "Starting video export..."),
                )
            }
            val res = VideoExporter.exportEditedVideo(
                context = appContext,
                sourceVideoUri = uri,
                sourceMeta = meta,
                timeline = cur.timeline,
                aspectRatio = cur.aspectRatio,
                colorAdjustment = cur.colorAdjustment,
                captions = cur.captions,
                captionStyle = cur.captionStyle,
                audioMix = cur.audioMix,
                attachedVoiceFile = cur.attachedVoice?.file,
                onProgress = { progress, stage ->
                    _state.update {
                        it.copy(exportStatus = VideoExportStatus.Exporting(progress, stage))
                    }
                },
            )
            res.fold(
                onSuccess = { (displayName, outFile) ->
                    _state.update {
                        it.copy(exportStatus = VideoExportStatus.Success(displayName, outFile))
                    }
                    showSnackbar("Exported & saved to $displayName")
                },
                onFailure = { err ->
                    _state.update {
                        it.copy(
                            exportStatus = VideoExportStatus.Error(
                                err.localizedMessage ?: "Video export failed."
                            )
                        )
                    }
                },
            )
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
        exportJob = null
        _state.update { it.copy(exportStatus = VideoExportStatus.Idle) }
    }

    private fun resolveUriDisplayName(uri: Uri): String? {
        return try {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun release() {
        loadThumbJob?.cancel()
        exportJob?.cancel()
    }
}
