package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.PlayerState
import com.example.data.local.ClonedVoiceEntity
import com.example.data.model.SpeechHistoryDoc
import com.example.ui.StudioAudioToolsUiState
import com.example.ui.strings.UiStrings
import java.io.File
import kotlin.math.roundToInt

@Composable
fun StudioAudioCleanerSection(
    strings: UiStrings,
    studioState: StudioAudioToolsUiState,
    historyItems: List<SpeechHistoryDoc>,
    clonedVoices: List<ClonedVoiceEntity>,
    playerState: PlayerState,
    onImportCleanerUri: (Uri) -> Unit,
    onSelectHistoryForCleaner: (SpeechHistoryDoc) -> Unit,
    onSelectClonedForCleaner: (ClonedVoiceEntity) -> Unit,
    onUpdateNoiseReduction: (Float) -> Unit,
    onUpdateBassDb: (Float) -> Unit,
    onUpdateClarityDb: (Float) -> Unit,
    onUpdateCompressor: (Float) -> Unit,
    onRunCleaner: () -> Unit,
    onPlayCompare: (Boolean) -> Unit,
    onDownloadFile: (File, String) -> Unit,
    onSendCleanedToMixer: () -> Unit,
) {
    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onImportCleanerUri(uri)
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
                Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(22.dp))
                Text(strings.audioCleanerTitle, style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = strings.audioCleanerSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Source Audio Selector
            OutlinedButton(
                onClick = { audioPicker.launch(arrayOf("audio/*")) },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("cleaner_upload_button"),
            ) {
                Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Upload Audio (WAV / MP3)", style = MaterialTheme.typography.labelMedium)
            }

            if (historyItems.isNotEmpty()) {
                Text("Or Pick From History", style = MaterialTheme.typography.labelSmall)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    historyItems.take(6).forEach { item ->
                        FilterChip(
                            selected = studioState.cleanerSourceLabel == "History: ${item.voiceName}",
                            onClick = { onSelectHistoryForCleaner(item) },
                            label = {
                                Text(
                                    text = "${item.voiceName} (${item.durationMs / 1000}s)",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
            }

            if (clonedVoices.isNotEmpty()) {
                Text("Or Pick Cloned Voice", style = MaterialTheme.typography.labelSmall)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    clonedVoices.forEach { cv ->
                        FilterChip(
                            selected = studioState.cleanerSourceLabel == "Cloned: ${cv.name}",
                            onClick = { onSelectClonedForCleaner(cv) },
                            label = { Text(cv.name, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }

            if (studioState.cleanerSourceLabel.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Selected Source: ${studioState.cleanerSourceLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            // DSP Sliders
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "${strings.noiseReductionLabel}: ${(studioState.cleanerNoiseReduction * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                )
                Slider(
                    value = studioState.cleanerNoiseReduction,
                    onValueChange = onUpdateNoiseReduction,
                    valueRange = 0f..1f,
                )

                Text(
                    text = "${strings.bassBoostLabel}: +${String.format(java.util.Locale.US, "%.1f", studioState.cleanerBassDb)} dB",
                    style = MaterialTheme.typography.labelMedium,
                )
                Slider(
                    value = studioState.cleanerBassDb,
                    onValueChange = onUpdateBassDb,
                    valueRange = 0f..6f,
                )

                Text(
                    text = "${strings.clarityBoostLabel}: +${String.format(java.util.Locale.US, "%.1f", studioState.cleanerClarityDb)} dB",
                    style = MaterialTheme.typography.labelMedium,
                )
                Slider(
                    value = studioState.cleanerClarityDb,
                    onValueChange = onUpdateClarityDb,
                    valueRange = 0f..6f,
                )

                Text(
                    text = "${strings.compressorLabel}: ${(studioState.cleanerCompressor * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                )
                Slider(
                    value = studioState.cleanerCompressor,
                    onValueChange = onUpdateCompressor,
                    valueRange = 0f..1f,
                )
            }

            Button(
                onClick = onRunCleaner,
                enabled = studioState.cleanerSourceFile != null && !studioState.isCleaningAudio,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("cleaner_run_button"),
            ) {
                if (studioState.isCleaningAudio) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(strings.cleanAudioButton, style = MaterialTheme.typography.labelLarge)
                }
            }

            // Before / After Comparison & Download
            val cleaned = studioState.cleanerCleanedFile
            if (cleaned != null && cleaned.exists()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cleaner_compare_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Outlined.CompareArrows, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text("Compare Before & After", style = MaterialTheme.typography.titleSmall)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val beforeSelected = !studioState.cleanerPlayingAfter
                            val afterSelected = studioState.cleanerPlayingAfter

                            OutlinedButton(
                                onClick = { onPlayCompare(false) },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    if (beforeSelected) 1.5.dp else 1.dp,
                                    if (beforeSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cleaner_compare_before_button"),
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(strings.compareOriginalLabel, style = MaterialTheme.typography.labelSmall)
                            }

                            Button(
                                onClick = { onPlayCompare(true) },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (afterSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    contentColor = if (afterSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cleaner_compare_after_button"),
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(strings.compareCleanedLabel, style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { onDownloadFile(cleaned, "Cleaned_${studioState.cleanerSourceLabel.take(20)}") },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cleaner_download_button"),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Download", style = MaterialTheme.typography.labelSmall)
                            }

                            OutlinedButton(
                                onClick = onSendCleanedToMixer,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Send to Mixer", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StudioMusicMixerSection(
    strings: UiStrings,
    studioState: StudioAudioToolsUiState,
    historyItems: List<SpeechHistoryDoc>,
    clonedVoices: List<ClonedVoiceEntity>,
    playerState: PlayerState,
    onImportVoiceUri: (Uri) -> Unit,
    onImportMusicUri: (Uri) -> Unit,
    onSelectHistoryVoice: (SpeechHistoryDoc) -> Unit,
    onSelectClonedVoice: (ClonedVoiceEntity) -> Unit,
    onUpdateMusicVolume: (Float) -> Unit,
    onToggleAutoDucking: (Boolean) -> Unit,
    onUpdateDuckDepth: (Float) -> Unit,
    onRunMix: () -> Unit,
    onPlayMixedOutput: (File) -> Unit,
    onDownloadFile: (File, String) -> Unit,
) {
    val voicePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onImportVoiceUri(uri)
    }

    val musicPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onImportMusicUri(uri)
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
                Icon(Icons.Outlined.LibraryMusic, contentDescription = null, modifier = Modifier.size(22.dp))
                Text(strings.musicMixerTitle, style = MaterialTheme.typography.titleLarge)
            }
            Text(
                text = strings.musicMixerSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // 1. Voice Track Selection
            Text("1. Voiceover Track", style = MaterialTheme.typography.titleSmall)
            OutlinedButton(
                onClick = { voicePicker.launch(arrayOf("audio/*")) },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("mixer_upload_voice_button"),
            ) {
                Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Upload Voice Track (WAV / MP3)", style = MaterialTheme.typography.labelMedium)
            }

            if (historyItems.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    historyItems.take(6).forEach { item ->
                        FilterChip(
                            selected = studioState.mixerVoiceLabel == "History: ${item.voiceName}",
                            onClick = { onSelectHistoryVoice(item) },
                            label = { Text(item.voiceName, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }

            if (clonedVoices.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    clonedVoices.forEach { cv ->
                        FilterChip(
                            selected = studioState.mixerVoiceLabel == "Cloned: ${cv.name}",
                            onClick = { onSelectClonedVoice(cv) },
                            label = { Text("Cloned: ${cv.name}", style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }

            if (studioState.mixerVoiceLabel.isNotBlank()) {
                Text(
                    text = "Voice: ${studioState.mixerVoiceLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // 2. Background Music Selection
            Text("2. Background Music Track", style = MaterialTheme.typography.titleSmall)
            OutlinedButton(
                onClick = { musicPicker.launch(arrayOf("audio/*")) },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("mixer_upload_music_button"),
            ) {
                Icon(Icons.Outlined.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(strings.uploadBgMusicButton, style = MaterialTheme.typography.labelMedium)
            }

            if (studioState.mixerMusicLabel.isNotBlank()) {
                Text(
                    text = "Music: ${studioState.mixerMusicLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // 3. Auto-Ducking & Mix Level Sliders
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.autoDuckingLabel,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = strings.autoDuckingSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = studioState.mixerAutoDucking,
                        onCheckedChange = onToggleAutoDucking,
                        modifier = Modifier.testTag("mixer_auto_duck_switch"),
                    )
                }
            }

            Text(
                text = "${strings.musicVolumeLabel}: ${(studioState.mixerMusicVolume * 100).roundToInt()}%",
                style = MaterialTheme.typography.labelMedium,
            )
            Slider(
                value = studioState.mixerMusicVolume,
                onValueChange = onUpdateMusicVolume,
                valueRange = 0.05f..0.85f,
            )

            if (studioState.mixerAutoDucking) {
                Text(
                    text = "${strings.duckDepthLabel}: ${(studioState.mixerDuckDepth * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                )
                Slider(
                    value = studioState.mixerDuckDepth,
                    onValueChange = onUpdateDuckDepth,
                    valueRange = 0.20f..0.90f,
                )
            }

            Button(
                onClick = onRunMix,
                enabled = studioState.mixerVoiceFile != null &&
                    studioState.mixerMusicFile != null &&
                    !studioState.isMixingAudio,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("mixer_run_button"),
            ) {
                if (studioState.isMixingAudio) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(strings.mixAudioButton, style = MaterialTheme.typography.labelLarge)
                }
            }

            val mixed = studioState.mixerOutputFile
            if (mixed != null && mixed.exists()) {
                val isPlayingMix = playerState.activeTrackId == "mix_${mixed.name}" && playerState.isPlaying
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onPlayMixedOutput(mixed) },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = if (isPlayingMix) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (isPlayingMix) "Pause Mix" else "Play Mix", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = { onDownloadFile(mixed, "VoxStudio_Mix") },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mixer_download_button"),
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Download Mix", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}
