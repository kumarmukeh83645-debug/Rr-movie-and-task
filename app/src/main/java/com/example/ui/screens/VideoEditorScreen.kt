package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.ClonedVoiceEntity
import com.example.data.model.SpeechHistoryDoc
import com.example.video.VideoEditorController
import com.example.video.VideoEditorUiState
import com.example.video.VideoToolTab

@Composable
fun VideoEditorScreen(
    editorState: VideoEditorUiState,
    controller: VideoEditorController,
    historyItems: List<SpeechHistoryDoc>,
    clonedVoices: List<ClonedVoiceEntity>,
    groqConfigured: Boolean,
) {
    val videoPhotoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri != null) {
            controller.loadVideoUri(uri)
        }
    }

    val audioDocPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            controller.attachExternalAudioUri(uri)
        }
    }

    val launchVideoPicker = {
        videoPhotoPicker.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        VideoPreviewStageCard(
            editorState = editorState,
            onPickVideo = launchVideoPicker,
            onTogglePlayPause = controller::togglePlayPause,
            onUpdatePlayheadMs = controller::updatePlayheadMs,
            onSetPlaying = controller::setPlaying,
        )

        VisualTimelineCard(
            editorState = editorState,
            onSeekTimelineMs = controller::updatePlayheadMs,
            onSelectSegment = controller::selectSegment,
            onTrimHeadToSourceMs = controller::trimHeadToSourceMs,
            onTrimTailToSourceMs = controller::trimTailToSourceMs,
            onSplitAtPlayhead = controller::splitAtPlayhead,
            onDeleteSelectedSegment = controller::deleteSelectedSegment,
            onUndo = controller::undoTimelineEdit,
            onSetAspectRatio = controller::setAspectRatio,
            onSetSpeed = controller::setSpeed,
        )

        // Studio Tool Sub-Tabs Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            VideoToolTab.entries.forEach { tab ->
                FilterChip(
                    selected = editorState.activeToolTab == tab,
                    onClick = { controller.selectToolTab(tab) },
                    label = {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                    modifier = Modifier.testTag("video_tool_tab_${tab.name.lowercase()}"),
                )
            }
        }

        when (editorState.activeToolTab) {
            VideoToolTab.FILTERS -> {
                VideoFiltersPanel(
                    editorState = editorState,
                    onSelectFilter = controller::selectFilterPreset,
                    onUpdateAdjustments = controller::updateColorAdjustment,
                    onResetAdjustments = controller::resetColorAdjustments,
                )
            }
            VideoToolTab.AUDIO_MIX -> {
                VideoAudioMixerPanel(
                    editorState = editorState,
                    historyItems = historyItems,
                    clonedVoices = clonedVoices,
                    onAttachHistory = controller::attachHistorySpeech,
                    onAttachClonedVoice = controller::attachClonedVoice,
                    onImportExternalAudio = {
                        audioDocPicker.launch(arrayOf("audio/*"))
                    },
                    onDetachVoice = controller::detachVoice,
                    onUpdateAudioMix = controller::updateAudioMix,
                )
            }
            VideoToolTab.CAPTIONS -> {
                VideoCaptionsPanel(
                    editorState = editorState,
                    groqConfigured = groqConfigured,
                    onSelectLanguageMode = controller::setCaptionLanguageMode,
                    onGenerateCaptions = controller::generateAutoCaptions,
                    onSendToVoices = controller::sendCaptionsToVoicesTab,
                    onAddManualLine = controller::addManualCaptionLine,
                    onUpdateLineText = controller::updateCaptionLineText,
                    onUpdateLineTimes = controller::updateCaptionLineTimes,
                    onSplitLine = controller::splitCaptionLine,
                    onDeleteLine = controller::deleteCaptionLine,
                )
            }
            VideoToolTab.STYLES_FONTS -> {
                VideoStyleFontsPanel(
                    style = editorState.captionStyle,
                    onApplyTemplate = controller::applyCaptionTemplate,
                    onUpdateStyle = controller::updateCaptionStyle,
                )
            }
            VideoToolTab.EXPORT -> {
                VideoExportPanel(
                    editorState = editorState,
                    onExportVideo = controller::exportFinalVideo,
                    onCancelExport = controller::cancelExport,
                )
            }
        }
    }
}
