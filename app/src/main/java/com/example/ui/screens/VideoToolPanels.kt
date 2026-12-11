package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.ClonedVoiceEntity
import com.example.data.model.SpeechHistoryDoc
import com.example.video.CaptionAnimationStyle
import com.example.video.CaptionFontOption
import com.example.video.CaptionLanguageMode
import com.example.video.CaptionStyleConfig
import com.example.video.CaptionTemplatePreset
import com.example.video.CaptionVerticalPosition
import com.example.video.VideoEditorUiState
import com.example.video.VideoExportStatus
import com.example.video.VideoFilterPreset
import java.util.Locale
import kotlin.math.roundToLong

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoFiltersPanel(
    editorState: VideoEditorUiState,
    onSelectFilter: (VideoFilterPreset) -> Unit,
    onUpdateAdjustments: (brightness: Float?, contrast: Float?, saturation: Float?) -> Unit,
    onResetAdjustments: () -> Unit,
) {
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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Live Color Filters (8 Presets)", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(
                    onClick = onResetAdjustments,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("Reset", style = MaterialTheme.typography.labelSmall)
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VideoFilterPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = editorState.colorAdjustment.preset == preset,
                        onClick = { onSelectFilter(preset) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("video_filter_${preset.name.lowercase()}"),
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

            AdjustmentSliderRow(
                label = "Brightness",
                valueText = String.format(Locale.US, "%+.2f", editorState.colorAdjustment.brightness),
                value = editorState.colorAdjustment.brightness,
                range = -0.45f..0.45f,
                onValueChange = { onUpdateAdjustments(it, null, null) },
            )
            AdjustmentSliderRow(
                label = "Contrast",
                valueText = String.format(Locale.US, "%.2fx", editorState.colorAdjustment.contrast),
                value = editorState.colorAdjustment.contrast,
                range = 0.55f..1.75f,
                onValueChange = { onUpdateAdjustments(null, it, null) },
            )
            AdjustmentSliderRow(
                label = "Saturation",
                valueText = String.format(Locale.US, "%.2fx", editorState.colorAdjustment.saturation),
                value = editorState.colorAdjustment.saturation,
                range = 0f..2.0f,
                onValueChange = { onUpdateAdjustments(null, null, it) },
            )
        }
    }
}

@Composable
private fun AdjustmentSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}

@Composable
fun VideoAudioMixerPanel(
    editorState: VideoEditorUiState,
    historyItems: List<SpeechHistoryDoc>,
    clonedVoices: List<ClonedVoiceEntity>,
    onAttachHistory: (SpeechHistoryDoc) -> Unit,
    onAttachClonedVoice: (ClonedVoiceEntity) -> Unit,
    onImportExternalAudio: () -> Unit,
    onDetachVoice: () -> Unit,
    onUpdateAudioMix: (origVol: Float?, origMute: Boolean?, voiceVol: Float?, voiceMute: Boolean?) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Dual-Track Audio Mixer", style = MaterialTheme.typography.titleMedium)

            // Track 1: Original Video Audio
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Original Video Audio (${(editorState.audioMix.originalVolume * 100).toInt()}%)",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        IconButton(
                            onClick = { onUpdateAudioMix(null, !editorState.audioMix.originalMuted, null, null) },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (editorState.audioMix.originalMuted) {
                                    Icons.AutoMirrored.Outlined.VolumeOff
                                } else {
                                    Icons.AutoMirrored.Outlined.VolumeUp
                                },
                                contentDescription = "Mute original video audio",
                            )
                        }
                    }
                    Slider(
                        value = editorState.audioMix.originalVolume,
                        onValueChange = { onUpdateAudioMix(it, null, null, null) },
                        enabled = !editorState.audioMix.originalMuted,
                        valueRange = 0f..1.5f,
                    )
                }
            }

            // Track 2: Attached AI Speech / Cloned Voice
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = editorState.attachedVoice?.label ?: "No AI / Cloned Voice Attached",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = editorState.attachedVoice?.let {
                                    "${it.sourceType} • ${formatMsCompact(it.durationMs)} • ${(editorState.audioMix.voiceVolume * 100).toInt()}%"
                                } ?: "Attach generated speech from History, Cloned Voice, or import WAV/MP3.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (editorState.attachedVoice != null) {
                            IconButton(
                                onClick = { onUpdateAudioMix(null, null, null, !editorState.audioMix.voiceMuted) },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = if (editorState.audioMix.voiceMuted) {
                                        Icons.AutoMirrored.Outlined.VolumeOff
                                    } else {
                                        Icons.AutoMirrored.Outlined.VolumeUp
                                    },
                                    contentDescription = "Mute AI voice track",
                                )
                            }
                            IconButton(onClick = onDetachVoice, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Outlined.Close, contentDescription = "Remove attached voice")
                            }
                        }
                    }

                    if (editorState.attachedVoice != null) {
                        Slider(
                            value = editorState.audioMix.voiceVolume,
                            onValueChange = { onUpdateAudioMix(null, null, it, null) },
                            enabled = !editorState.audioMix.voiceMuted,
                            valueRange = 0f..1.5f,
                        )
                    }
                }
            }

            // 1-Click Attach AI Speech (History)
            if (historyItems.isNotEmpty()) {
                Text("1-Click Attach AI Speech (History)", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    historyItems.take(8).forEach { item ->
                        OutlinedButton(
                            onClick = { onAttachHistory(item) },
                            enabled = !editorState.isAttachingAudio,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Text("${item.voiceName} • ${formatMsCompact(item.durationMs)}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            // 1-Click Attach Cloned Voice
            if (clonedVoices.isNotEmpty()) {
                Text("1-Click Attach Cloned Voice", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    clonedVoices.forEach { clone ->
                        OutlinedButton(
                            onClick = { onAttachClonedVoice(clone) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.height(38.dp),
                        ) {
                            Text(clone.name, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onImportExternalAudio,
                enabled = !editorState.isAttachingAudio,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (editorState.isAttachingAudio) "Importing Audio..." else "Import WAV / MP3 Track")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoCaptionsPanel(
    editorState: VideoEditorUiState,
    groqConfigured: Boolean,
    onSelectLanguageMode: (CaptionLanguageMode) -> Unit,
    onGenerateCaptions: () -> Unit,
    onSendToVoices: () -> Unit,
    onAddManualLine: () -> Unit,
    onUpdateLineText: (String, String) -> Unit,
    onUpdateLineTimes: (String, Long, Long) -> Unit,
    onSplitLine: (String) -> Unit,
    onDeleteLine: (String) -> Unit,
) {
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
            Text("Auto-Captions & Line Timing Editor", style = MaterialTheme.typography.titleMedium)

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (groqConfigured) {
                        "Engine: Groq Whisper (whisper-large-v3-turbo) word timestamps • Auto-fallback to Gemini Flash Audio"
                    } else {
                        "Engine: Gemini Flash Audio (gemini-3.5-flash-lite) • Add GROQ_API_KEY in Secrets for ultra-fast Whisper word timestamps"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp),
                )
            }

            Text("Caption Script Language", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CaptionLanguageMode.entries.forEach { mode ->
                    FilterChip(
                        selected = editorState.captionLanguageMode == mode,
                        onClick = { onSelectLanguageMode(mode) },
                        label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            Button(
                onClick = onGenerateCaptions,
                enabled = editorState.videoUri != null && !editorState.isGeneratingCaptions,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("video_generate_captions_button"),
            ) {
                if (editorState.isGeneratingCaptions) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Generating Timed Captions...")
                } else {
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Generate Auto-Captions")
                }
            }

            if (!editorState.captionError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = editorState.captionError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onAddManualLine,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add Line", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = onSendToVoices,
                    enabled = editorState.captions.isNotEmpty() || editorState.rawTranscriptText.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1.2f),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Send to Voices", style = MaterialTheme.typography.labelSmall)
                }
            }

            if (editorState.captions.isEmpty()) {
                Text(
                    text = "No caption lines yet. Tap 'Generate Auto-Captions' or '+ Add Line' to create synchronized subtitles.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                editorState.captions.forEachIndexed { idx, line ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "#${idx + 1} • ${formatMsCompact(line.startMs)} → ${formatMsCompact(line.endMs)}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedButton(
                                        onClick = { onSplitLine(line.id) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                        modifier = Modifier.height(30.dp),
                                    ) {
                                        Icon(Icons.Outlined.ContentCut, contentDescription = "Split line", modifier = Modifier.size(14.dp))
                                    }
                                    IconButton(
                                        onClick = { onDeleteLine(line.id) },
                                        modifier = Modifier.size(30.dp),
                                    ) {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete line", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = line.text,
                                onValueChange = { onUpdateLineText(line.id, it) },
                                label = { Text("Caption Text (Hindi / Hinglish / English)") },
                                singleLine = false,
                                maxLines = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { onUpdateLineTimes(line.id, (line.startMs - 200L).coerceAtLeast(0L), line.endMs) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.weight(1f).height(32.dp),
                                ) {
                                    Text("Start -0.2s", style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = { onUpdateLineTimes(line.id, line.startMs + 200L, (line.endMs + 200L).coerceAtLeast(line.startMs + 400L)) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.weight(1f).height(32.dp),
                                ) {
                                    Text("Start +0.2s", style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = { onUpdateLineTimes(line.id, line.startMs, line.endMs + 250L) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.weight(1f).height(32.dp),
                                ) {
                                    Text("End +0.25s", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoStyleFontsPanel(
    style: CaptionStyleConfig,
    onApplyTemplate: (CaptionTemplatePreset) -> Unit,
    onUpdateStyle: ((CaptionStyleConfig) -> CaptionStyleConfig) -> Unit,
) {
    val textSwatches = listOf(0xFFFFFFFFL, 0xFFFFE600L, 0xFF000000L, 0xFF4CC9F0L, 0xFFFF4D6DL, 0xFFB8F2E6L)
    val activeSwatches = listOf(0xFFFFE600L, 0xFF39FF14L, 0xFFFF5400L, 0xFF4CC9F0L, 0xFFFF4D6DL, 0xFFFFFFFFL)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Viral Templates & Animated Styles", style = MaterialTheme.typography.titleMedium)

            Text("1-Click Viral Style Templates (6)", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CaptionTemplatePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = style.template == preset,
                        onClick = { onApplyTemplate(preset) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            Text("Caption Animation (6)", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CaptionAnimationStyle.entries.forEach { anim ->
                    FilterChip(
                        selected = style.animation == anim,
                        onClick = { onUpdateStyle { it.copy(animation = anim) } },
                        label = { Text(anim.label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            Text("Fonts (English + Hindi / Haryanvi Devanagari)", style = MaterialTheme.typography.labelMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CaptionFontOption.entries.forEach { fontOpt ->
                    val family = remember(fontOpt) { FontFamily(Font(fontOpt.fontResId)) }
                    FilterChip(
                        selected = style.font == fontOpt,
                        onClick = { onUpdateStyle { it.copy(font = fontOpt) } },
                        label = {
                            Text(
                                text = fontOpt.displayName,
                                fontFamily = family,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                }
            }

            AdjustmentSliderRow(
                label = "Font Size",
                valueText = "${style.fontSizeSp.toInt()} sp",
                value = style.fontSizeSp,
                range = 16f..42f,
                onValueChange = { sz -> onUpdateStyle { it.copy(fontSizeSp = sz) } },
            )

            AdjustmentSliderRow(
                label = "Outline Thickness",
                valueText = "${style.outlineWidthSp.toInt()} px",
                value = style.outlineWidthSp,
                range = 0f..12f,
                onValueChange = { ow -> onUpdateStyle { it.copy(outlineWidthSp = ow) } },
            )

            Text("Text Color", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                textSwatches.forEach { argb ->
                    ColorSwatchCircle(
                        colorArgb = argb,
                        selected = style.textColorArgb == argb,
                        onClick = { onUpdateStyle { it.copy(textColorArgb = argb) } },
                    )
                }
            }

            Text("Active Word Color", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                activeSwatches.forEach { argb ->
                    ColorSwatchCircle(
                        colorArgb = argb,
                        selected = style.activeWordColorArgb == argb,
                        onClick = { onUpdateStyle { it.copy(activeWordColorArgb = argb) } },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Active Word Highlight Box", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = style.useActiveHighlightBox,
                    onCheckedChange = { on ->
                        onUpdateStyle {
                            val boxArgb = if (on && Color(it.activeHighlightBoxArgb).alpha == 0f) 0xFF39FF14L else it.activeHighlightBoxArgb
                            it.copy(useActiveHighlightBox = on, activeHighlightBoxArgb = boxArgb)
                        }
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Background Pill Backdrop", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = style.usePillBackground,
                    onCheckedChange = { on -> onUpdateStyle { it.copy(usePillBackground = on) } },
                )
            }

            Text("Caption Screen Position", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CaptionVerticalPosition.entries.forEach { pos ->
                    FilterChip(
                        selected = style.verticalPosition == pos,
                        onClick = { onUpdateStyle { it.copy(verticalPosition = pos) } },
                        label = { Text(pos.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorSwatchCircle(
    colorArgb: Long,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(colorArgb))
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            )
            .clickable(onClick = onClick),
    )
}

@Composable
fun VideoExportPanel(
    editorState: VideoEditorUiState,
    onExportVideo: () -> Unit,
    onCancelExport: () -> Unit,
) {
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
            Text("Export Final MP4 Video", style = MaterialTheme.typography.titleMedium)

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("• Resolution & Aspect: ${editorState.aspectRatio.exportWidth}x${editorState.aspectRatio.exportHeight} (${editorState.aspectRatio.ratioLabel})", style = MaterialTheme.typography.bodySmall)
                    Text("• Edited Duration: ${formatMsCompact(editorState.timeline.totalTimelineDurationMs)} (${editorState.timeline.segments.size} segment(s), ${String.format(Locale.US, "%.2fx", editorState.timeline.speed)})", style = MaterialTheme.typography.bodySmall)
                    Text("• Color Grade: ${editorState.colorAdjustment.preset.label}", style = MaterialTheme.typography.bodySmall)
                    Text("• Audio Mix: Original ${if (editorState.audioMix.originalMuted) "Muted" else "${(editorState.audioMix.originalVolume * 100).toInt()}%"} + ${editorState.attachedVoice?.label ?: "No Extra Voice"}", style = MaterialTheme.typography.bodySmall)
                    Text("• Burned Captions: ${editorState.captions.size} lines (${editorState.captionStyle.template.label} / ${editorState.captionStyle.font.displayName})", style = MaterialTheme.typography.bodySmall)
                }
            }

            when (val status = editorState.exportStatus) {
                is VideoExportStatus.Exporting -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { status.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(status.stageLabel, style = MaterialTheme.typography.labelSmall)
                            Text("${(status.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                        }
                        OutlinedButton(
                            onClick = onCancelExport,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Cancel Export")
                        }
                    }
                }
                is VideoExportStatus.Success -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column {
                                Text("Saved to Gallery!", style = MaterialTheme.typography.titleSmall)
                                Text(status.savedDisplayName, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                is VideoExportStatus.Error -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = status.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                VideoExportStatus.Idle -> Unit
            }

            Button(
                onClick = onExportVideo,
                enabled = editorState.videoUri != null && editorState.exportStatus !is VideoExportStatus.Exporting,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("video_export_mp4_button"),
            ) {
                Icon(Icons.Outlined.MovieCreation, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Export Video (MP4)", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
