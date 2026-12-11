package com.example.ui.screens

import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.OndemandVideo
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.studio.DubLanguageOption
import com.example.studio.DubbingUiState
import com.example.studio.ScribeFormatter
import com.example.studio.ScribeLanguageOption
import com.example.studio.ScribeUiState
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun StudioScribeSection(
    state: ScribeUiState,
    onSelectLanguage: (ScribeLanguageOption) -> Unit,
    onTranscribeUri: (Uri, Boolean) -> Unit,
    onCopyTranscript: () -> Unit,
    onDownloadTxt: () -> Unit,
    onDownloadSrt: () -> Unit,
) {
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onTranscribeUri(uri, false)
    }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onTranscribeUri(uri, true)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Subtitles, contentDescription = null, modifier = Modifier.size(22.dp))
                Text("Speech-to-Text (Scribe)", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = "Upload any audio or video to generate speaker-diarized transcripts with exact timestamps and 1-click .TXT / .SRT subtitle export.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text("Language Mode", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ScribeLanguageOption.entries.forEach { opt ->
                    FilterChip(
                        selected = state.language == opt,
                        onClick = { onSelectLanguage(opt) },
                        label = { Text(opt.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { audioPicker.launch(arrayOf("audio/*")) },
                    enabled = !state.isTranscribing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("scribe_upload_audio_button"),
                ) {
                    Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Upload Audio", style = MaterialTheme.typography.labelLarge)
                }

                OutlinedButton(
                    onClick = { videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                    enabled = !state.isTranscribing,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("scribe_upload_video_button"),
                ) {
                    Icon(Icons.Outlined.OndemandVideo, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Upload Video", style = MaterialTheme.typography.labelLarge)
                }
            }

            if (state.isTranscribing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("Transcribing & identifying speakers (${state.sourceName})...", style = MaterialTheme.typography.bodySmall)
                }
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Text(state.errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            if (state.segments.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Transcript (${state.segments.size} segments)",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (!state.modelUsed.isNullOrBlank()) {
                        Text(
                            text = state.modelUsed,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onCopyTranscript,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("scribe_copy_button"),
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Copy", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onDownloadTxt,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("scribe_download_txt_button"),
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(".TXT", style = MaterialTheme.typography.labelMedium)
                    }
                    Button(
                        onClick = onDownloadSrt,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("scribe_download_srt_button"),
                    ) {
                        Icon(Icons.Outlined.ClosedCaption, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(".SRT", style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (!state.savedFileNotice.isNullOrBlank()) {
                    Text(
                        text = state.savedFileNotice,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                state.segments.forEach { seg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TagPill(text = seg.speaker)
                                Text(
                                    text = "${ScribeFormatter.formatClockTimestamp(seg.startMs)} – ${ScribeFormatter.formatClockTimestamp(seg.endMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(seg.text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StudioAutoDubbingSection(
    state: DubbingUiState,
    onLoadMedia: (Uri, Boolean) -> Unit,
    onSelectSourceLanguage: (DubLanguageOption) -> Unit,
    onSelectTargetLanguage: (DubLanguageOption) -> Unit,
    onExtractAndTranslate: () -> Unit,
    onUpdateSegmentTranslation: (String, String) -> Unit,
    onOpenSpeakerOnePicker: () -> Unit,
    onOpenSpeakerTwoPicker: () -> Unit,
    onGenerateDub: () -> Unit,
    onUpdateOriginalVolume: (Float) -> Unit,
    onTogglePreviewPlaying: (Boolean) -> Unit,
    onDownloadDubAudio: () -> Unit,
    onExportDubVideo: () -> Unit,
) {
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onLoadMedia(uri, true)
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onLoadMedia(uri, false)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.Translate, contentDescription = null, modifier = Modifier.size(22.dp))
                Text("Auto Dubbing Studio", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = "Dub videos or audio tracks across languages (English → Hindi, Hindi → Haryanvi, and more) with synced preview and MP4 export.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dub_upload_video_button"),
                ) {
                    Icon(Icons.Outlined.OndemandVideo, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Upload Video", style = MaterialTheme.typography.labelLarge)
                }
                OutlinedButton(
                    onClick = { audioPicker.launch(arrayOf("audio/*")) },
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dub_upload_audio_button"),
                ) {
                    Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Upload Audio", style = MaterialTheme.typography.labelLarge)
                }
            }

            if (state.sourceUri != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Loaded: ${state.sourceName}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            Text("Source Language", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DubLanguageOption.entries.forEach { lang ->
                    FilterChip(
                        selected = state.sourceLanguage == lang,
                        onClick = { onSelectSourceLanguage(lang) },
                        label = { Text(lang.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }

            Text("Dub Into Target Language", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DubLanguageOption.entries.forEach { lang ->
                    FilterChip(
                        selected = state.targetLanguage == lang,
                        onClick = { onSelectTargetLanguage(lang) },
                        label = { Text(lang.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }

            Button(
                onClick = onExtractAndTranslate,
                enabled = state.sourceUri != null && !state.isPreparingTranscript,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("dub_extract_translate_button"),
            ) {
                if (state.isPreparingTranscript) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Transcribing & Translating...", style = MaterialTheme.typography.labelLarge)
                } else {
                    Text("1. Extract & Translate Dialogue", style = MaterialTheme.typography.labelLarge)
                }
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Text(state.errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            if (state.segments.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Text("2. Review & Edit Translated Dialogue", style = MaterialTheme.typography.titleMedium)

                state.segments.forEachIndexed { idx, seg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                TagPill(text = seg.speaker)
                                Text(
                                    text = "${ScribeFormatter.formatClockTimestamp(seg.startMs)} – ${ScribeFormatter.formatClockTimestamp(seg.endMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "Original: ${seg.originalText}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = seg.translatedText,
                                onValueChange = { onUpdateSegmentTranslation(seg.id, it) },
                                label = { Text("${state.targetLanguage.label} Line ${idx + 1}") },
                                minLines = 1,
                                maxLines = 4,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                // Target Voice Selection
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onOpenSpeakerOnePicker,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("dub_speaker1_voice_button"),
                    ) {
                        Text(
                            text = "Voice 1: ${state.speakerOneVoice.nameEn}",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenSpeakerTwoPicker,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("dub_speaker2_voice_button"),
                    ) {
                        Text(
                            text = "Voice 2: ${state.speakerTwoVoice.nameEn}",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Button(
                    onClick = onGenerateDub,
                    enabled = !state.isSynthesizingDub,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("dub_generate_audio_button"),
                ) {
                    if (state.isSynthesizingDub) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Synthesizing Timed Dub...", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Text("2. Generate Dubbed Voice Track", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            if (state.dubbedAudioFile != null && state.dubbedAudioFile.exists()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Text("Synced Dubbing Preview & Export", style = MaterialTheme.typography.titleMedium)

                if (state.isVideoSource && state.sourceUri != null) {
                    SyncedDubVideoPreview(
                        videoUri = state.sourceUri,
                        dubbedWavFile = state.dubbedAudioFile,
                        originalVolume = state.originalVideoVolume,
                        isPlaying = state.isPreviewPlaying,
                        onTogglePlay = { onTogglePreviewPlaying(!state.isPreviewPlaying) },
                        onEnded = { onTogglePreviewPlaying(false) },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Original Audio Volume", style = MaterialTheme.typography.labelMedium)
                    Text("${(state.originalVideoVolume * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                }
                Slider(
                    value = state.originalVideoVolume,
                    onValueChange = onUpdateOriginalVolume,
                    valueRange = 0f..1f,
                )

                OutlinedButton(
                    onClick = onDownloadDubAudio,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("dub_download_audio_button"),
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Download Dubbed Audio (WAV / M4A)", style = MaterialTheme.typography.labelLarge)
                }

                if (state.isVideoSource) {
                    Button(
                        onClick = onExportDubVideo,
                        enabled = !state.isExportingVideo,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("dub_export_video_button"),
                    ) {
                        Icon(Icons.Outlined.MovieCreation, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (state.isExportingVideo) "Exporting MP4 (${(state.exportProgress * 100).roundToInt()}%)..." else "Export Dubbed Video (MP4)",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    if (state.isExportingVideo || state.exportStatusText.isNotBlank()) {
                        LinearProgressIndicator(
                            progress = { state.exportProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = state.exportStatusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncedDubVideoPreview(
    videoUri: Uri,
    dubbedWavFile: File,
    originalVolume: Float,
    isPlaying: Boolean,
    onTogglePlay: () -> Unit,
    onEnded: () -> Unit,
) {
    val context = LocalContext.current
    var videoPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var dubPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var surfaceReady by remember { mutableStateOf<Surface?>(null) }

    DisposableEffect(videoUri, dubbedWavFile) {
        val vp = MediaPlayer().apply {
            setDataSource(context, videoUri)
            prepare()
            setVolume(originalVolume, originalVolume)
            setOnCompletionListener { onEnded() }
        }
        val dp = MediaPlayer().apply {
            setDataSource(dubbedWavFile.absolutePath)
            prepare()
            setVolume(1f, 1f)
        }
        surfaceReady?.let { vp.setSurface(it) }
        videoPlayer = vp
        dubPlayer = dp
        onDispose {
            try { vp.stop(); vp.release() } catch (_: Exception) {}
            try { dp.stop(); dp.release() } catch (_: Exception) {}
            videoPlayer = null
            dubPlayer = null
        }
    }

    LaunchedEffect(originalVolume) {
        try {
            videoPlayer?.setVolume(originalVolume, originalVolume)
        } catch (_: Exception) {}
    }

    LaunchedEffect(isPlaying, videoPlayer, dubPlayer) {
        val vp = videoPlayer ?: return@LaunchedEffect
        val dp = dubPlayer ?: return@LaunchedEffect
        try {
            if (isPlaying) {
                if (vp.currentPosition >= vp.duration - 150) {
                    vp.seekTo(0)
                    dp.seekTo(0)
                } else {
                    dp.seekTo(vp.currentPosition.coerceAtMost(dp.duration))
                }
                vp.start()
                dp.start()
            } else {
                if (vp.isPlaying) vp.pause()
                if (dp.isPlaying) dp.pause()
            }
        } catch (_: Exception) {}
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                val s = Surface(st)
                                surfaceReady = s
                                try { videoPlayer?.setSurface(s) } catch (_: Exception) {}
                            }
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                surfaceReady?.release()
                                surfaceReady = null
                                return true
                            }
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        Button(
            onClick = onTogglePlay,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("dub_synced_preview_toggle"),
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (isPlaying) "Pause Synced Dub Preview" else "Play Synced Dub Preview", style = MaterialTheme.typography.labelLarge)
        }
    }
}
