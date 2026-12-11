package com.example.ui.screens

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.OndemandVideo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.video.CaptionAnimationStyle
import com.example.video.CaptionLayoutEngine
import com.example.video.CaptionLine
import com.example.video.CaptionStyleConfig
import com.example.video.CaptionVerticalPosition
import com.example.video.VideoAspectRatio
import com.example.video.VideoEditorUiState
import com.example.video.VideoGlPreviewRenderer
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

@Composable
fun VideoPreviewStageCard(
    editorState: VideoEditorUiState,
    onPickVideo: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onUpdatePlayheadMs: (Long) -> Unit,
    onSetPlaying: (Boolean) -> Unit,
) {
    val context = LocalContext.current

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (editorState.videoUri == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OndemandVideo,
                        contentDescription = null,
                        modifier = Modifier.size(38.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Pro Video & Caption Studio",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Upload an MP4 or WebM video to trim, split, color-grade, mix AI voice, and add animated captions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = onPickVideo,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("video_upload_primary_button"),
                    ) {
                        Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Upload MP4 / WebM", style = MaterialTheme.typography.labelLarge)
                    }
                }
            } else {
                // Live Video Preview Player + OpenGL Filter + Live Animated Caption Overlay
                val aspectHeight = when (editorState.aspectRatio) {
                    VideoAspectRatio.REELS_9_16 -> 320.dp
                    VideoAspectRatio.SQUARE_1_1 -> 280.dp
                    VideoAspectRatio.YOUTUBE_16_9 -> 220.dp
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(aspectHeight)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    var glRenderer by remember { mutableStateOf<VideoGlPreviewRenderer?>(null) }
                    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
                    var voicePlayer by remember { mutableStateOf<MediaPlayer?>(null) }
                    var decoderSurface by remember { mutableStateOf<Surface?>(null) }

                    // Video MediaPlayer lifecycle
                    DisposableEffect(editorState.videoUri, decoderSurface) {
                        val surf = decoderSurface
                        val uri = editorState.videoUri
                        var mp: MediaPlayer? = null
                        if (surf != null && uri != null) {
                            mp = MediaPlayer().apply {
                                try {
                                    setDataSource(context, uri)
                                    setSurface(surf)
                                    setOnPreparedListener { player ->
                                        val origGain = if (editorState.audioMix.originalMuted) 0f else editorState.audioMix.originalVolume.coerceIn(0f, 1f)
                                        player.setVolume(origGain, origGain)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                            runCatching {
                                                player.playbackParams = PlaybackParams().setSpeed(editorState.timeline.speed)
                                                if (!editorState.isPlaying) player.pause()
                                            }
                                        }
                                        val targetSrc = editorState.timeline.timelineMsToSourceMs(editorState.playheadMs).toInt()
                                        player.seekTo(targetSrc)
                                        if (editorState.isPlaying) player.start()
                                    }
                                    setOnCompletionListener {
                                        onSetPlaying(false)
                                    }
                                    prepareAsync()
                                } catch (_: Exception) {
                                }
                            }
                            mediaPlayer = mp
                        }
                        onDispose {
                            try { mp?.stop() } catch (_: Exception) {}
                            try { mp?.release() } catch (_: Exception) {}
                            if (mediaPlayer === mp) mediaPlayer = null
                        }
                    }

                    // Attached AI / Cloned Voice MediaPlayer lifecycle
                    DisposableEffect(editorState.attachedVoice?.file?.absolutePath) {
                        val voiceFile = editorState.attachedVoice?.file
                        var vp: MediaPlayer? = null
                        if (voiceFile != null && voiceFile.exists()) {
                            vp = MediaPlayer().apply {
                                try {
                                    setDataSource(voiceFile.absolutePath)
                                    setOnPreparedListener { player ->
                                        val vGain = if (editorState.audioMix.voiceMuted) 0f else editorState.audioMix.voiceVolume.coerceIn(0f, 1f)
                                        player.setVolume(vGain, vGain)
                                        if (editorState.isPlaying) {
                                            player.seekTo(editorState.playheadMs.toInt())
                                            player.start()
                                        }
                                    }
                                    prepareAsync()
                                } catch (_: Exception) {}
                            }
                            voicePlayer = vp
                        }
                        onDispose {
                            try { vp?.stop() } catch (_: Exception) {}
                            try { vp?.release() } catch (_: Exception) {}
                            if (voicePlayer === vp) voicePlayer = null
                        }
                    }

                    // Sync live filter shader + dimensions
                    LaunchedEffect(editorState.colorAdjustment, editorState.sourceMeta, glRenderer) {
                        glRenderer?.updateColorAdjustment(editorState.colorAdjustment)
                        editorState.sourceMeta?.let { meta ->
                            glRenderer?.updateVideoDimensions(meta.width, meta.height, meta.rotationDegrees)
                        }
                    }

                    // Sync audio mix volume + mute + playback speed
                    LaunchedEffect(editorState.audioMix, editorState.timeline.speed, mediaPlayer, voicePlayer) {
                        val origGain = if (editorState.audioMix.originalMuted) 0f else editorState.audioMix.originalVolume.coerceIn(0f, 1f)
                        val voiceGain = if (editorState.audioMix.voiceMuted) 0f else editorState.audioMix.voiceVolume.coerceIn(0f, 1f)
                        runCatching { mediaPlayer?.setVolume(origGain, origGain) }
                        runCatching { voicePlayer?.setVolume(voiceGain, voiceGain) }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            runCatching {
                                mediaPlayer?.let { p ->
                                    val wasPlaying = p.isPlaying
                                    p.playbackParams = PlaybackParams().setSpeed(editorState.timeline.speed)
                                    if (!wasPlaying && p.isPlaying) p.pause()
                                }
                            }
                        }
                    }

                    // Sync play / pause / seek jumps across segments
                    LaunchedEffect(editorState.isPlaying, mediaPlayer, voicePlayer) {
                        val mp = mediaPlayer
                        val vp = voicePlayer
                        if (mp != null) {
                            runCatching {
                                if (editorState.isPlaying) {
                                    val targetSrc = editorState.timeline.timelineMsToSourceMs(editorState.playheadMs).toInt()
                                    if (abs(mp.currentPosition - targetSrc) > 180) {
                                        mp.seekTo(targetSrc)
                                    }
                                    if (!mp.isPlaying) mp.start()
                                } else {
                                    if (mp.isPlaying) mp.pause()
                                }
                            }
                        }
                        if (vp != null) {
                            runCatching {
                                if (editorState.isPlaying) {
                                    if (editorState.playheadMs < (editorState.attachedVoice?.durationMs ?: 0L)) {
                                        if (abs(vp.currentPosition - editorState.playheadMs.toInt()) > 180) {
                                            vp.seekTo(editorState.playheadMs.toInt())
                                        }
                                        if (!vp.isPlaying) vp.start()
                                    }
                                } else {
                                    if (vp.isPlaying) vp.pause()
                                }
                            }
                        }
                    }

                    // Playback loop ticker (~30fps) for playhead, segment cuts, and live captions
                    LaunchedEffect(editorState.isPlaying, editorState.timeline, mediaPlayer) {
                        while (editorState.isPlaying) {
                            val mp = mediaPlayer
                            if (mp != null && runCatching { mp.isPlaying }.getOrDefault(false)) {
                                val srcPos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                                val segs = editorState.timeline.segments
                                val curTimelineMs = editorState.timeline.sourceMsToTimelineMs(srcPos)
                                val totalDur = editorState.timeline.totalTimelineDurationMs

                                // Detect if source crossed out of any cut/deleted segment gap
                                val activeSeg = segs.firstOrNull { srcPos in it.sourceStartMs..it.sourceEndMs }
                                if (activeSeg == null) {
                                    val nextSeg = segs.firstOrNull { it.sourceStartMs > srcPos }
                                    if (nextSeg != null) {
                                        runCatching { mp.seekTo(nextSeg.sourceStartMs.toInt()) }
                                    } else {
                                        runCatching { mp.pause() }
                                        runCatching { voicePlayer?.pause() }
                                        onUpdatePlayheadMs(totalDur)
                                        onSetPlaying(false)
                                        break
                                    }
                                } else {
                                    onUpdatePlayheadMs(curTimelineMs)
                                    if (curTimelineMs >= (totalDur - 40L).coerceAtLeast(0L)) {
                                        runCatching { mp.pause() }
                                        runCatching { voicePlayer?.pause() }
                                        onUpdatePlayheadMs(totalDur)
                                        onSetPlaying(false)
                                        break
                                    }
                                }
                            }
                            delay(33L)
                        }
                    }

                    // When paused & user scrubs timeline manually, seek MediaPlayer frame immediately
                    LaunchedEffect(editorState.playheadMs, editorState.isPlaying, mediaPlayer, voicePlayer) {
                        if (!editorState.isPlaying) {
                            val mp = mediaPlayer
                            val targetSrc = editorState.timeline.timelineMsToSourceMs(editorState.playheadMs).toInt()
                            if (mp != null && abs(runCatching { mp.currentPosition }.getOrDefault(0) - targetSrc) > 90) {
                                runCatching { mp.seekTo(targetSrc) }
                            }
                            voicePlayer?.let { vp ->
                                if (abs(runCatching { vp.currentPosition }.getOrDefault(0) - editorState.playheadMs.toInt()) > 90) {
                                    runCatching { vp.seekTo(editorState.playheadMs.toInt()) }
                                }
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(editorState.aspectRatio.aspectFloat, matchHeightConstraintsFirst = true)
                            .background(Color.Black),
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                                            val renderer = VideoGlPreviewRenderer(
                                                outputSurfaceTexture = surface,
                                                viewWidth = width,
                                                viewHeight = height,
                                                onDecoderSurfaceReady = { decSurf -> decoderSurface = decSurf },
                                            )
                                            renderer.updateColorAdjustment(editorState.colorAdjustment)
                                            editorState.sourceMeta?.let { m ->
                                                renderer.updateVideoDimensions(m.width, m.height, m.rotationDegrees)
                                            }
                                            glRenderer = renderer
                                        }

                                        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                                            glRenderer?.updateViewportSize(width, height)
                                        }

                                        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                            glRenderer?.release()
                                            glRenderer = null
                                            decoderSurface = null
                                            return true
                                        }

                                        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        // Live Word-by-Word Animated Caption Overlay
                        LiveComposeCaptionOverlay(
                            captions = editorState.captions,
                            playheadMs = editorState.playheadMs,
                            style = editorState.captionStyle,
                            modifier = Modifier.fillMaxSize(),
                        )

                        if (editorState.isLoadingVideo) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }

                // Transport Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .testTag("video_play_pause_button"),
                        ) {
                            Icon(
                                imageVector = if (editorState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (editorState.isPlaying) "Pause video" else "Play video",
                                tint = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                        Column {
                            Text(
                                text = "${formatMsCompact(editorState.playheadMs)} / ${formatMsCompact(editorState.timeline.totalTimelineDurationMs)}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = "${editorState.aspectRatio.ratioLabel} • ${String.format(Locale.US, "%.1fx", editorState.timeline.speed)} • ${editorState.colorAdjustment.preset.label}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onPickVideo,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(38.dp),
                    ) {
                        Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Change Video", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveComposeCaptionOverlay(
    captions: List<CaptionLine>,
    playheadMs: Long,
    style: CaptionStyleConfig,
    modifier: Modifier = Modifier,
) {
    val activeFrame = CaptionLayoutEngine.findActiveCaptionFrame(captions, playheadMs) ?: return
    val fontFamily = remember(style.font) {
        FontFamily(Font(style.font.fontResId))
    }

    val slideShiftDp = if (style.animation == CaptionAnimationStyle.SLIDE_UP) {
        ((1f - activeFrame.chunkEnterProgress) * 14f).dp
    } else 0.dp
    val chunkAlpha = if (style.animation == CaptionAnimationStyle.SLIDE_UP) {
        activeFrame.chunkEnterProgress.coerceIn(0.15f, 1f)
    } else 1f

    val alignment = when (style.verticalPosition) {
        CaptionVerticalPosition.TOP -> Alignment.TopCenter
        CaptionVerticalPosition.CENTER -> Alignment.Center
        CaptionVerticalPosition.BOTTOM -> Alignment.BottomCenter
    }
    val edgePad = when (style.verticalPosition) {
        CaptionVerticalPosition.TOP -> PaddingValues(top = 18.dp, start = 10.dp, end = 10.dp)
        CaptionVerticalPosition.CENTER -> PaddingValues(horizontal = 10.dp)
        CaptionVerticalPosition.BOTTOM -> PaddingValues(bottom = 18.dp, start = 10.dp, end = 10.dp)
    }

    Box(
        modifier = modifier.padding(edgePad),
        contentAlignment = alignment,
    ) {
        val pillModifier = if (style.usePillBackground) {
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Color(style.pillBackgroundArgb))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        } else {
            Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
        }

        FlowRow(
            modifier = pillModifier
                .offset(y = slideShiftDp)
                .alpha(chunkAlpha),
            horizontalArrangement = Arrangement.Center,
            verticalArrangement = Arrangement.Center,
        ) {
            val previewFontSp = (style.fontSizeSp * 0.72f).coerceIn(14f, 28f).sp
            activeFrame.chunk.words.forEachIndexed { idx, wordTiming ->
                val isVisible = if (style.animation == CaptionAnimationStyle.TYPEWRITER) {
                    idx <= activeFrame.activeWordIndex
                } else true

                if (isVisible) {
                    val isActive = idx == activeFrame.activeWordIndex
                    val wave = sin(activeFrame.activeWordProgress * Math.PI).toFloat()
                    val wordScale = when {
                        !isActive -> 1f
                        style.animation == CaptionAnimationStyle.POP_UP -> 1f + 0.16f * wave.coerceAtLeast(0.55f)
                        style.animation == CaptionAnimationStyle.BOUNCE -> 1f + 0.20f * wave.coerceAtLeast(0.45f)
                        else -> 1f
                    }
                    val bounceOffsetY = if (isActive && style.animation == CaptionAnimationStyle.BOUNCE) {
                        -4f * wave
                    } else 0f

                    val wordColor = if (isActive) Color(style.activeWordColorArgb) else Color(style.textColorArgb)
                    val boxColor = if (isActive && style.useActiveHighlightBox && Color(style.activeHighlightBoxArgb).alpha > 0f) {
                        Color(style.activeHighlightBoxArgb)
                    } else Color.Transparent

                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp, vertical = 2.dp)
                            .graphicsLayer {
                                scaleX = wordScale
                                scaleY = wordScale
                                translationY = bounceOffsetY
                            }
                            .clip(RoundedCornerShape(6.dp))
                            .background(boxColor)
                            .padding(horizontal = if (boxColor != Color.Transparent) 4.dp else 1.dp, vertical = 1.dp),
                    ) {
                        val outlineColor = Color(style.outlineColorArgb)
                        val shadow = if (isActive && style.animation == CaptionAnimationStyle.GLOW) {
                            Shadow(color = wordColor, offset = Offset.Zero, blurRadius = 18f)
                        } else {
                            Shadow(
                                color = outlineColor,
                                offset = Offset(1.5f, 1.5f),
                                blurRadius = style.outlineWidthSp.coerceAtLeast(1f) * 1.4f,
                            )
                        }
                        Text(
                            text = wordTiming.word,
                            fontFamily = fontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = previewFontSp,
                            color = wordColor,
                            style = MaterialTheme.typography.titleLarge.copy(shadow = shadow),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun VisualTimelineCard(
    editorState: VideoEditorUiState,
    onSeekTimelineMs: (Long) -> Unit,
    onSelectSegment: (String) -> Unit,
    onTrimHeadToSourceMs: (Long) -> Unit,
    onTrimTailToSourceMs: (Long) -> Unit,
    onSplitAtPlayhead: () -> Unit,
    onDeleteSelectedSegment: () -> Unit,
    onUndo: () -> Unit,
    onSetAspectRatio: (VideoAspectRatio) -> Unit,
    onSetSpeed: (Float) -> Unit,
) {
    if (editorState.videoUri == null) return

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Timeline & Cuts (${editorState.timeline.segments.size} clip${if (editorState.timeline.segments.size == 1) "" else "s"})",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Kept: ${formatMsCompact(editorState.timeline.totalTimelineDurationMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Smooth Scrollable Visual Thumbnail Strip + Moving Playhead + Trim Handles
            val timeline = editorState.timeline
            val totalTimelineMs = timeline.totalTimelineDurationMs.coerceAtLeast(500L)
            val stripWidthDp = (editorState.thumbnails.size.coerceAtLeast(8) * 52).dp.coerceAtLeast(320.dp)
            val density = LocalDensity.current
            val stripWidthPx = with(density) { stripWidthDp.toPx() }
            val scrollState = rememberScrollState()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState),
            ) {
                Box(
                    modifier = Modifier
                        .width(stripWidthDp)
                        .height(78.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .pointerInput(totalTimelineMs, stripWidthPx) {
                            detectTapGestures { offset ->
                                val frac = (offset.x / stripWidthPx).coerceIn(0f, 1f)
                                onSeekTimelineMs((frac * totalTimelineMs).roundToLong())
                            }
                        }
                        .pointerInput(totalTimelineMs, stripWidthPx) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                val frac = (change.position.x / stripWidthPx).coerceIn(0f, 1f)
                                onSeekTimelineMs((frac * totalTimelineMs).roundToLong())
                            }
                        },
                ) {
                    // Underlying frame thumbnails strip
                    Row(modifier = Modifier.fillMaxSize()) {
                        if (editorState.thumbnails.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Loading timeline frames...", style = MaterialTheme.typography.labelSmall)
                            }
                        } else {
                            editorState.thumbnails.forEach { bmp ->
                                androidx.compose.foundation.Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = "Video frame thumbnail",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .alpha(0.75f),
                                )
                            }
                        }
                    }

                    // Active Clip Segment Blocks overlay
                    Row(modifier = Modifier.fillMaxSize()) {
                        val totalKeptSrc = timeline.totalKeptSourceMs.coerceAtLeast(1L).toFloat()
                        timeline.segments.forEach { seg ->
                            val isSelected = seg.id == timeline.selectedSegmentId
                            val weight = (seg.sourceDurationMs / totalKeptSrc).coerceAtLeast(0.06f)
                            Box(
                                modifier = Modifier
                                    .weight(weight)
                                    .fillMaxHeight()
                                    .border(
                                        width = if (isSelected) 2.5.dp else 1.dp,
                                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f),
                                        shape = RoundedCornerShape(6.dp),
                                    )
                                    .clickable { onSelectSegment(seg.id) },
                            )
                        }
                    }

                    // Draggable Left Head Trim Handle & Right Tail Trim Handle
                    val firstSeg = timeline.segments.firstOrNull()
                    val lastSeg = timeline.segments.lastOrNull()
                    val totalSrcMs = timeline.sourceDurationMs.coerceAtLeast(500L)

                    if (firstSeg != null && lastSeg != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .width(18.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp))
                                .pointerInput(firstSeg.sourceStartMs, totalSrcMs, stripWidthPx) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val deltaMs = ((dragAmount.x / stripWidthPx) * totalSrcMs).roundToLong()
                                        onTrimHeadToSourceMs(firstSeg.sourceStartMs + deltaMs)
                                    }
                                }
                                .testTag("timeline_head_trim_handle"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(26.dp)
                                    .background(MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(2.dp)),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .width(18.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp))
                                .pointerInput(lastSeg.sourceEndMs, totalSrcMs, stripWidthPx) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val deltaMs = ((dragAmount.x / stripWidthPx) * totalSrcMs).roundToLong()
                                        onTrimTailToSourceMs(lastSeg.sourceEndMs + deltaMs)
                                    }
                                }
                                .testTag("timeline_tail_trim_handle"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(26.dp)
                                    .background(MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(2.dp)),
                            )
                        }
                    }

                    // Moving Playhead Scrubber Line
                    val playheadFrac = (editorState.playheadMs.toFloat() / totalTimelineMs.toFloat()).coerceIn(0f, 1f)
                    val playheadOffsetPx = (playheadFrac * (stripWidthPx - with(density) { 4.dp.toPx() })).roundToInt()
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(playheadOffsetPx, 0) }
                            .width(3.dp)
                            .fillMaxHeight()
                            .background(Color(0xFFFF3B30)),
                    )
                }
            }

            // Cut / Split / Delete / Undo Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onSplitAtPlayhead,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .testTag("timeline_split_button"),
                ) {
                    Icon(Icons.Outlined.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Split", style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = onDeleteSelectedSegment,
                    enabled = timeline.segments.size > 1,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .testTag("timeline_delete_button"),
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Delete", style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = onUndo,
                    enabled = timeline.canUndo,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .testTag("timeline_undo_button"),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Undo", style = MaterialTheme.typography.labelMedium)
                }
            }

            // Aspect Ratio Presets + Speed Control
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Frame Aspect Ratio", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VideoAspectRatio.entries.forEach { ratio ->
                        FilterChip(
                            selected = editorState.aspectRatio == ratio,
                            onClick = { onSetAspectRatio(ratio) },
                            label = { Text("${ratio.label} (${ratio.ratioLabel})", style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Video Speed", style = MaterialTheme.typography.labelMedium)
                    Text(
                        text = "${String.format(Locale.US, "%.2fx", editorState.timeline.speed)}",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
                Slider(
                    value = editorState.timeline.speed,
                    onValueChange = { raw ->
                        val snapped = (raw * 20f).roundToInt() / 20f
                        onSetSpeed(snapped)
                    },
                    valueRange = 0.5f..2.0f,
                )
            }
        }
    }
}

fun formatMsCompact(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val tenths = (safe % 1000L) / 100L
    return String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths)
}
