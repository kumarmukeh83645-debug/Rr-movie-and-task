package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.audio.LiveRecordingState
import com.example.audio.PlayerState
import com.example.audio.VoiceQualityStatus
import com.example.data.local.ClonedVoiceEntity
import com.example.data.remote.CloneLanguageOption
import com.example.data.remote.VoiceCloneSpacePreset
import com.example.ui.CloneTabUiState
import com.example.ui.strings.UiStrings
import com.example.ui.theme.SavedSampleContainerDark
import com.example.ui.theme.SavedSampleContainerLight
import com.example.ui.theme.SavedSampleGreenDark
import com.example.ui.theme.SavedSampleGreenLight
import com.example.ui.theme.TagEmotionBgDark
import com.example.ui.theme.TagEmotionBgLight
import com.example.ui.theme.TagEmotionTextDark
import com.example.ui.theme.TagEmotionTextLight
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CloneScreen(
    strings: UiStrings,
    cloneState: CloneTabUiState,
    recordingState: LiveRecordingState,
    clonedVoices: List<ClonedVoiceEntity>,
    playerState: PlayerState,
    hfConfigured: Boolean,
    isDarkMode: Boolean,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onImportAudioUri: (Uri) -> Unit,
    onTogglePlaySample: () -> Unit,
    onSelectSpacePreset: (VoiceCloneSpacePreset) -> Unit,
    onCustomSpaceUrlChange: (String) -> Unit,
    onSelectLanguage: (CloneLanguageOption) -> Unit,
    onRefTranscriptChange: (String) -> Unit,
    onTargetTextChange: (String) -> Unit,
    onCustomVoiceNameChange: (String) -> Unit,
    onSaveVoiceProfile: () -> Unit,
    onGenerateClonedSpeech: () -> Unit,
    onSelectSavedVoice: (ClonedVoiceEntity) -> Unit,
    onPlaySavedVoiceSample: (ClonedVoiceEntity) -> Unit,
    onUseSavedVoiceInMainTts: (ClonedVoiceEntity) -> Unit,
    onRenameSavedVoice: (ClonedVoiceEntity, String) -> Unit,
    onPlayOutputFile: (File, String) -> Unit,
    onDownloadOutputFile: (File, String) -> Unit,
    onSendOutputToMixer: (File, String) -> Unit,
    onDeleteSavedVoice: (ClonedVoiceEntity) -> Unit,
) {
    val context = LocalContext.current
    var micPermissionDeniedNote by remember { mutableStateOf(false) }
    var renamingVoice by remember { mutableStateOf<ClonedVoiceEntity?>(null) }
    var renameInput by remember { mutableStateOf("") }
    val dateFormatter = remember { SimpleDateFormat("dd MMM yyyy", Locale.US) }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            micPermissionDeniedNote = false
            onStartRecording()
        } else {
            micPermissionDeniedNote = true
        }
    }

    val audioFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onImportAudioUri(uri)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Voice Sample Capture & Quality Analysis Card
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
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = strings.cloneWorkspaceTitle,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = strings.cloneWorkspaceSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // HF_TOKEN live connection banner
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (hfConfigured) {
                            "HF_TOKEN Connected • Real Gradio Voice Cloning Ready"
                        } else {
                            "HF_TOKEN Not Set • Add HF_TOKEN in AI Studio Secrets to clone with Hugging Face Spaces."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp),
                    )
                }

                // Live Mic Waveform & Timer
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        1.dp,
                        if (recordingState.isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
                    ),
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
                            Text(
                                text = if (recordingState.isRecording) "Recording Live Mic..." else "Mic Recorder (10s–30s)",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (recordingState.isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                            val elapsedSec = (recordingState.elapsedMs / 1000L).toInt()
                            Text(
                                text = String.format(Locale.US, "00:%02d / 00:30", elapsedSec),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            )
                        }

                        // Real-time amplitude bars
                        val barColor = if (recordingState.isRecording) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                        }
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                        ) {
                            val bars = recordingState.waveformBars
                            val count = bars.size.coerceAtLeast(1)
                            val gap = 3.dp.toPx()
                            val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                            bars.forEachIndexed { idx, amp ->
                                val barH = (size.height * amp.coerceIn(0.06f, 1f))
                                val x = idx * (barWidth + gap)
                                val y = (size.height - barH) / 2f
                                drawRoundRect(
                                    color = barColor,
                                    topLeft = Offset(x, y),
                                    size = Size(barWidth, barH),
                                    cornerRadius = CornerRadius(4f, 4f),
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { (recordingState.elapsedMs.toFloat() / recordingState.maxDurationMs.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    if (recordingState.isRecording) {
                                        onStopRecording()
                                    } else {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO,
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            micPermissionDeniedNote = false
                                            onStartRecording()
                                        } else {
                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (recordingState.isRecording) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("clone_record_mic_button"),
                            ) {
                                Icon(
                                    imageVector = if (recordingState.isRecording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (recordingState.isRecording) strings.stopRecording else strings.recordVoiceSample,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            OutlinedButton(
                                onClick = { audioFilePicker.launch(arrayOf("audio/*")) },
                                enabled = !recordingState.isRecording && !cloneState.isImportingSample,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("clone_upload_audio_button"),
                            ) {
                                if (cloneState.isImportingSample) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = strings.uploadWavMp3,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        if (micPermissionDeniedNote) {
                            Text(
                                text = "Microphone permission denied. You can enable it in App Settings or upload a WAV / MP3 file instead.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                // Sample Playback + Real Audio Quality Analysis Indicator
                val sampleFile = cloneState.draftSampleFile
                val report = cloneState.draftQualityReport
                if (sampleFile != null && report != null) {
                    val isPlayingSample = playerState.activeTrackId == "clone_sample_preview_${sampleFile.name}" &&
                        playerState.isPlaying

                    val (qBg, qFg) = when (report.status) {
                        VoiceQualityStatus.GOOD -> {
                            (if (isDarkMode) SavedSampleContainerDark else SavedSampleContainerLight) to
                                (if (isDarkMode) SavedSampleGreenDark else SavedSampleGreenLight)
                        }
                        VoiceQualityStatus.TOO_SHORT,
                        VoiceQualityStatus.CLIPPING -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                        VoiceQualityStatus.TOO_QUIET -> {
                            (if (isDarkMode) TagEmotionBgDark else TagEmotionBgLight) to
                                (if (isDarkMode) TagEmotionTextDark else TagEmotionTextLight)
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = qBg,
                        border = BorderStroke(1.dp, qFg.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clone_quality_indicator_card"),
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
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = if (report.status == VoiceQualityStatus.GOOD) {
                                            Icons.Outlined.CheckCircle
                                        } else {
                                            Icons.Outlined.WarningAmber
                                        },
                                        contentDescription = null,
                                        tint = qFg,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Column {
                                        Text(
                                            text = "${strings.qualityCheckLabel}: ${report.summaryLabel}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = qFg,
                                        )
                                        Text(
                                            text = cloneState.draftSampleName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = qFg.copy(alpha = 0.85f),
                                        )
                                    }
                                }

                                OutlinedButton(
                                    onClick = onTogglePlaySample,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, qFg.copy(alpha = 0.45f)),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .height(36.dp)
                                        .testTag("clone_play_sample_button"),
                                ) {
                                    Icon(
                                        imageVector = if (isPlayingSample) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        tint = qFg,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (isPlayingSample) strings.stopSample else strings.playSample,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = qFg,
                                    )
                                }
                            }

                            Text(
                                text = report.detailMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = qFg,
                            )
                        }
                    }

                    // Prominent Permanent Save Voice to Library Box (right below captured sample)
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
                            Text(
                                text = "Save Permanently to Voice Library",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                            Text(
                                text = "Give this voice a name and save it so you can select it anytime on the main Voices screen without recording again.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = cloneState.customVoiceName,
                                onValueChange = { if (it.length <= 50) onCustomVoiceNameChange(it) },
                                label = { Text("Voice Name") },
                                placeholder = { Text(strings.customVoiceNameHint) },
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("clone_voice_name_input"),
                            )
                            Button(
                                onClick = onSaveVoiceProfile,
                                enabled = cloneState.draftSampleFile != null && !cloneState.isSavingProfile,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("clone_save_profile_button"),
                            ) {
                                if (cloneState.isSavingProfile) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Saving...", style = MaterialTheme.typography.labelLarge)
                                } else {
                                    Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(strings.saveVoiceProfile, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Hugging Face Gradio Space Configuration & Clone Synthesis Card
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
                Text(
                    text = strings.cloneSpaceLabel,
                    style = MaterialTheme.typography.titleSmall,
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VoiceCloneSpacePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = cloneState.selectedSpacePreset == preset,
                            onClick = { onSelectSpacePreset(preset) },
                            label = { Text(preset.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier.testTag("clone_preset_${preset.id}"),
                        )
                    }
                }

                Text(
                    text = cloneState.selectedSpacePreset.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (cloneState.selectedSpacePreset == VoiceCloneSpacePreset.CUSTOM) {
                    OutlinedTextField(
                        value = cloneState.customSpaceUrl,
                        onValueChange = onCustomSpaceUrlChange,
                        label = { Text("Custom Hugging Face Space Link") },
                        placeholder = { Text(strings.customSpaceUrlHint) },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clone_custom_space_input"),
                    )
                }

                Text(
                    text = strings.cloneLanguageLabel,
                    style = MaterialTheme.typography.titleSmall,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CloneLanguageOption.entries.forEach { lang ->
                        FilterChip(
                            selected = cloneState.selectedLanguage == lang,
                            onClick = { onSelectLanguage(lang) },
                            label = { Text(lang.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("clone_lang_${lang.code}"),
                        )
                    }
                }

                if (cloneState.selectedSpacePreset == VoiceCloneSpacePreset.E2_F5_TTS) {
                    OutlinedTextField(
                        value = cloneState.referenceTranscript,
                        onValueChange = onRefTranscriptChange,
                        label = { Text("Sample Spoken Text (Optional for F5-TTS)") },
                        placeholder = { Text("Leave blank for auto-transcription or type what you said in the sample...") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                OutlinedTextField(
                    value = cloneState.targetText,
                    onValueChange = { if (it.length <= 2000) onTargetTextChange(it) },
                    label = { Text("Target Script to Speak") },
                    placeholder = { Text(strings.cloneTargetTextHint) },
                    minLines = 3,
                    maxLines = 5,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clone_target_text_input"),
                )

                // Target Script input above -> directly generate test clone clip below

                Button(
                    onClick = onGenerateClonedSpeech,
                    enabled = cloneState.draftSampleFile != null && cloneState.targetText.isNotBlank() && !cloneState.isCloning,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("clone_generate_button"),
                ) {
                    if (cloneState.isCloning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.cloningInProgress, style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(Icons.Outlined.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.generateClonedSpeech, style = MaterialTheme.typography.labelLarge)
                    }
                }

                if (!cloneState.cloneErrorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = cloneState.cloneErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                // Latest Cloned Audio Output Bar
                val latestOut = cloneState.latestClonedOutputFile
                if (latestOut != null && latestOut.exists()) {
                    val outTitle = cloneState.customVoiceName.trim().ifBlank { "Cloned Voice" }
                    val isPlayingLatest = playerState.activeTrackId == "cloned_${latestOut.name}" && playerState.isPlaying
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
                            Text(
                                text = "Latest Cloned Audio Ready",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { onPlayOutputFile(latestOut, outTitle) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = if (isPlayingLatest) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (isPlayingLatest) "Pause" else "Play", style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { onDownloadOutputFile(latestOut, outTitle) },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Download", style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { onSendOutputToMixer(latestOut, outTitle) },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Mix", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. My Cloned Voices Persistent Library
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${strings.myClonedVoicesTitle} (${clonedVoices.size})",
                    style = MaterialTheme.typography.titleLarge,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                if (clonedVoices.isEmpty()) {
                    Text(
                        text = strings.noClonedVoicesYet,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    clonedVoices.forEach { voice ->
                        val isSelected = cloneState.selectedSavedVoiceId == voice.id
                        val isPlayingThisSample = playerState.activeTrackId == "cloned_sample_${voice.id}" && playerState.isPlaying
                        val savedDateLabel = dateFormatter.format(Date(voice.createdAtMs))

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.background,
                            border = BorderStroke(
                                if (isSelected) 1.5.dp else 1.dp,
                                if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cloned_voice_card_${voice.id}"),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = voice.name,
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "Saved $savedDateLabel • ${String.format(Locale.US, "%.1fs", voice.sampleDurationSec)} sample • ${voice.languageCode.uppercase(Locale.US)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        IconButton(
                                            onClick = {
                                                renamingVoice = voice
                                                renameInput = voice.name
                                            },
                                            modifier = Modifier
                                                .size(40.dp)
                                                .testTag("rename_cloned_voice_${voice.id}"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Edit,
                                                contentDescription = "Rename voice",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        IconButton(
                                            onClick = { onDeleteSavedVoice(voice) },
                                            modifier = Modifier
                                                .size(40.dp)
                                                .testTag("delete_cloned_voice_${voice.id}"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete cloned voice",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { onPlaySavedVoiceSample(voice) },
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("play_sample_cloned_${voice.id}"),
                                    ) {
                                        Icon(
                                            imageVector = if (isPlayingThisSample) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isPlayingThisSample) "Pause" else "Play Sample",
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                        )
                                    }

                                    Button(
                                        onClick = { onUseSavedVoiceInMainTts(voice) },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("use_now_cloned_${voice.id}"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.RecordVoiceOver,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Use Now",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            maxLines = 1,
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { onSelectSavedVoice(voice) },
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Text(
                                            text = if (isSelected) "Loaded in Studio" else "Load in Clone Tab",
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            renamingVoice = voice
                                            renameInput = voice.name
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        modifier = Modifier.weight(0.75f),
                                    ) {
                                        Text("Rename", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val voiceToRename = renamingVoice
    if (voiceToRename != null) {
        AlertDialog(
            onDismissRequest = { renamingVoice = null },
            title = { Text("Rename Cloned Voice") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { if (it.length <= 50) renameInput = it },
                    label = { Text("New Voice Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_cloned_voice_input"),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameSavedVoice(voiceToRename, renameInput)
                        renamingVoice = null
                    },
                    enabled = renameInput.trim().isNotEmpty(),
                    modifier = Modifier.testTag("rename_cloned_voice_confirm"),
                ) {
                    Text("Save Name")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingVoice = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}
