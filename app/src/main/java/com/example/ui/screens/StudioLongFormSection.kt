package com.example.ui.screens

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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.PlayerState
import com.example.data.local.LongFormProjectEntity
import com.example.studio.LongFormEmotionStyle
import com.example.studio.LongFormUiState
import java.io.File
import java.util.Locale

@Composable
fun StudioLongFormSection(
    state: LongFormUiState,
    savedProjects: List<LongFormProjectEntity>,
    playerState: PlayerState,
    onTitleChange: (String) -> Unit,
    onRawScriptChange: (String) -> Unit,
    onSplitScript: () -> Unit,
    onNewProject: () -> Unit,
    onUpdateBlockText: (String, String) -> Unit,
    onOpenBlockVoicePicker: (String) -> Unit,
    onUpdateBlockEmotion: (String, LongFormEmotionStyle) -> Unit,
    onUpdateBlockPause: (String, Float) -> Unit,
    onGenerateBlock: (String) -> Unit,
    onPlayExistingBlock: (String, File, String) -> Unit,
    onDeleteBlock: (String) -> Unit,
    onAddBlock: () -> Unit,
    onMergeAndDownload: () -> Unit,
    onLoadProject: (LongFormProjectEntity) -> Unit,
    onDeleteProject: (LongFormProjectEntity) -> Unit,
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Outlined.MenuBook, contentDescription = null, modifier = Modifier.size(22.dp))
                    Text("Long-Form Projects", style = MaterialTheme.typography.titleLarge)
                }
                OutlinedButton(
                    onClick = onNewProject,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Text("New", style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(
                text = "Paste an audiobook chapter or long article, split into paragraph blocks, customize voices & pauses per block, auto-save, and export one continuous WAV/M4A.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = state.projectTitle,
                onValueChange = { if (it.length <= 80) onTitleChange(it) },
                label = { Text("Project Title") },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("longform_title_input"),
            )

            OutlinedTextField(
                value = state.rawScriptInput,
                onValueChange = onRawScriptChange,
                label = { Text("Paste Full Long Script") },
                placeholder = { Text("Paste multiple paragraphs separated by blank lines...") },
                minLines = 4,
                maxLines = 8,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("longform_script_input"),
            )

            Button(
                onClick = onSplitScript,
                enabled = state.rawScriptInput.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("longform_split_button"),
            ) {
                Text("Split into Paragraph Blocks", style = MaterialTheme.typography.labelLarge)
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Text(state.errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            if (state.paragraphs.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Text(
                    text = "Paragraph Blocks (${state.paragraphs.size}) • Auto-Saved",
                    style = MaterialTheme.typography.titleMedium,
                )

                state.paragraphs.forEachIndexed { idx, block ->
                    val existingFile = block.renderedWavPath?.let { File(it) }?.takeIf { it.exists() }
                    val isPlayingThis = playerState.activeTrackId == "lf_block_${block.id}" && playerState.isPlaying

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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    TagPill(text = "Block ${idx + 1}")
                                    if (existingFile != null && block.durationMs > 0L) {
                                        TagPill(text = String.format(Locale.US, "Ready %.1fs", block.durationMs / 1000f))
                                    }
                                }
                                IconButton(onClick = { onDeleteBlock(block.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove paragraph")
                                }
                            }

                            OutlinedTextField(
                                value = block.text,
                                onValueChange = { onUpdateBlockText(block.id, it) },
                                minLines = 2,
                                maxLines = 6,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            OutlinedButton(
                                onClick = { onOpenBlockVoicePicker(block.id) },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Outlined.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Voice: ${block.voiceName}", style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                LongFormEmotionStyle.entries.forEach { emotion ->
                                    FilterChip(
                                        selected = block.emotionStyle == emotion,
                                        onClick = { onUpdateBlockEmotion(block.id, emotion) },
                                        label = { Text(emotion.label, style = MaterialTheme.typography.labelSmall) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                        ),
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Pause After Paragraph", style = MaterialTheme.typography.labelSmall)
                                Text(String.format(Locale.US, "%.1fs", block.pauseAfterSec), style = MaterialTheme.typography.labelSmall)
                            }
                            Slider(
                                value = block.pauseAfterSec,
                                onValueChange = { onUpdateBlockPause(block.id, it) },
                                valueRange = 0f..3.5f,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { onGenerateBlock(block.id) },
                                    enabled = !block.isGenerating && block.text.isNotBlank(),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("longform_generate_block_$idx"),
                                ) {
                                    if (block.isGenerating) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Generating...", style = MaterialTheme.typography.labelMedium)
                                    } else {
                                        Text(if (existingFile != null) "Regenerate" else "Generate Audio", style = MaterialTheme.typography.labelMedium)
                                    }
                                }

                                if (existingFile != null) {
                                    OutlinedButton(
                                        onClick = { onPlayExistingBlock(block.id, existingFile, block.voiceName) },
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        modifier = Modifier.height(48.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isPlayingThis) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                            contentDescription = "Play paragraph",
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(if (isPlayingThis) "Pause" else "Play", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onAddBlock,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add Paragraph Block", style = MaterialTheme.typography.labelLarge)
                }

                Button(
                    onClick = onMergeAndDownload,
                    enabled = !state.isRenderingAll,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("longform_merge_download_button"),
                ) {
                    if (state.isRenderingAll) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(state.renderProgressText.ifBlank { "Rendering Project..." }, style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Merge & Download Full Project", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }

    if (savedProjects.isNotEmpty()) {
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
                Text("Saved Long-Form Projects (${savedProjects.size})", style = MaterialTheme.typography.titleMedium)
                savedProjects.forEach { proj ->
                    val isActive = proj.id == state.activeProjectId
                    Surface(
                        onClick = { onLoadProject(proj) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isActive) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            if (isActive) 1.5.dp else 1.dp,
                            if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(proj.title, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
                                Text(
                                    text = if (proj.mergedDurationMs > 0L) {
                                        "Merged ${String.format(Locale.US, "%.1fs", proj.mergedDurationMs / 1000f)}"
                                    } else {
                                        "Draft saved locally"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { onDeleteProject(proj) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete project")
                            }
                        }
                    }
                }
            }
        }
    }
}
