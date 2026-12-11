package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.DeviceTtsState
import com.example.audio.PlayerState
import com.example.data.model.DialogueTurn
import com.example.data.model.EnhanceIntensity
import com.example.data.model.MasteringPreset
import com.example.data.model.ParsedScriptTag
import com.example.data.model.ScriptTagParser
import com.example.data.model.SpeechHistoryDoc
import com.example.data.model.TtsModels
import com.example.data.model.VoiceProfile
import com.example.data.remote.QuotaDashboardSnapshot
import com.example.ui.HistoryUiState
import com.example.ui.StudioUiState
import com.example.ui.SynthesisUiState
import com.example.ui.VoicesSubMode
import com.example.ui.components.ClickableTagChipsCard
import com.example.ui.components.EnhanceScriptActionRow
import com.example.ui.components.QuotaSaverRowCard
import com.example.ui.components.SmartEnhanceOptionsSection
import com.example.ui.components.TagEditorBottomSheet
import com.example.ui.components.formatDuration
import com.example.ui.strings.AppLanguage
import com.example.ui.strings.UiStrings
import com.example.ui.theme.SavedSampleContainerDark
import com.example.ui.theme.SavedSampleContainerLight
import com.example.ui.theme.SavedSampleGreenDark
import com.example.ui.theme.SavedSampleGreenLight
import java.util.Locale

@Composable
fun VoicesScreen(
    uiState: StudioUiState,
    quotaSnapshot: QuotaDashboardSnapshot,
    deviceTtsState: DeviceTtsState,
    historyState: HistoryUiState,
    savedSampleIds: Set<String>,
    playerState: PlayerState,
    strings: UiStrings,
    uiLanguage: AppLanguage,
    isDarkMode: Boolean,
    onSelectSubMode: (VoicesSubMode) -> Unit,
    onOpenVoicePicker: (Int) -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
    onScriptChange: (String) -> Unit,
    onInsertTag: (String) -> Unit,
    onSmartEnhance: () -> Unit,
    onUndoEnhance: () -> Unit,
    onSelectIntensity: (EnhanceIntensity) -> Unit,
    onToggleSoundEffects: (Boolean) -> Unit,
    onTogglePureHaryanviTouch: (Boolean) -> Unit,
    onSelectTranslateTarget: (String) -> Unit,
    onTranslateScript: () -> Unit,
    onUseFreeDeviceVoice: () -> Unit,
    onStopFreeDeviceVoice: () -> Unit,
    onOpenTagEditor: (ParsedScriptTag) -> Unit,
    onDismissTagEditor: () -> Unit,
    onRemoveEditingTag: () -> Unit,
    onSwapEditingTag: (String) -> Unit,
    onToggleQuotaSaver: (Boolean) -> Unit,
    onCustomStyleChange: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSelectMastering: (MasteringPreset) -> Unit,
    onSelectModel: (String) -> Unit,
    onGenerateSpeech: () -> Unit,
    onUpdateTurnText: (String, String) -> Unit,
    onToggleTurnSpeaker: (String) -> Unit,
    onAddTurn: () -> Unit,
    onRemoveTurn: (String) -> Unit,
    onGenerateDialogue: () -> Unit,
    onPlayHistoryItem: (SpeechHistoryDoc) -> Unit,
    onLoadHistoryItem: (SpeechHistoryDoc) -> Unit,
    onDownloadHistoryItem: (SpeechHistoryDoc) -> Unit,
    onDeleteHistoryItem: (SpeechHistoryDoc) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Sub-mode switcher: Speech | Dialogue | History
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SubModeTabButton(
                label = strings.modeSingleVoice,
                selected = uiState.voicesSubMode == VoicesSubMode.SPEECH,
                onClick = { onSelectSubMode(VoicesSubMode.SPEECH) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("submode_speech"),
            )
            SubModeTabButton(
                label = strings.modeDialogue,
                selected = uiState.voicesSubMode == VoicesSubMode.DIALOGUE,
                onClick = { onSelectSubMode(VoicesSubMode.DIALOGUE) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("submode_dialogue"),
            )
            SubModeTabButton(
                label = strings.modeHistory,
                selected = uiState.voicesSubMode == VoicesSubMode.HISTORY,
                onClick = { onSelectSubMode(VoicesSubMode.HISTORY) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("submode_history"),
            )
        }

        when (uiState.voicesSubMode) {
            VoicesSubMode.SPEECH -> {
                SingleSpeechEditor(
                    uiState = uiState,
                    quotaSnapshot = quotaSnapshot,
                    deviceTtsState = deviceTtsState,
                    savedSampleIds = savedSampleIds,
                    strings = strings,
                    uiLanguage = uiLanguage,
                    isDarkMode = isDarkMode,
                    onOpenVoicePicker = { onOpenVoicePicker(1) },
                    onPreviewSelectedVoice = { onPreviewVoice(uiState.selectedVoice) },
                    onScriptChange = onScriptChange,
                    onInsertTag = onInsertTag,
                    onSmartEnhance = onSmartEnhance,
                    onUndoEnhance = onUndoEnhance,
                    onSelectIntensity = onSelectIntensity,
                    onToggleSoundEffects = onToggleSoundEffects,
                    onTogglePureHaryanviTouch = onTogglePureHaryanviTouch,
                    onSelectTranslateTarget = onSelectTranslateTarget,
                    onTranslateScript = onTranslateScript,
                    onUseFreeDeviceVoice = onUseFreeDeviceVoice,
                    onStopFreeDeviceVoice = onStopFreeDeviceVoice,
                    onOpenTagEditor = onOpenTagEditor,
                    onToggleQuotaSaver = onToggleQuotaSaver,
                    onCustomStyleChange = onCustomStyleChange,
                    onSpeedChange = onSpeedChange,
                    onSelectMastering = onSelectMastering,
                    onSelectModel = onSelectModel,
                    onGenerateSpeech = onGenerateSpeech,
                )
            }

            VoicesSubMode.DIALOGUE -> {
                DialogueEditor(
                    uiState = uiState,
                    savedSampleIds = savedSampleIds,
                    strings = strings,
                    uiLanguage = uiLanguage,
                    isDarkMode = isDarkMode,
                    onOpenSpeakerPicker = onOpenVoicePicker,
                    onUpdateTurnText = onUpdateTurnText,
                    onToggleTurnSpeaker = onToggleTurnSpeaker,
                    onAddTurn = onAddTurn,
                    onRemoveTurn = onRemoveTurn,
                    onCustomStyleChange = onCustomStyleChange,
                    onSpeedChange = onSpeedChange,
                    onSelectMastering = onSelectMastering,
                    onSelectModel = onSelectModel,
                    onGenerateDialogue = onGenerateDialogue,
                )
            }

            VoicesSubMode.HISTORY -> {
                SpeechHistoryList(
                    historyState = historyState,
                    playerState = playerState,
                    strings = strings,
                    onPlay = onPlayHistoryItem,
                    onLoadIntoEditor = onLoadHistoryItem,
                    onDownload = onDownloadHistoryItem,
                    onDelete = onDeleteHistoryItem,
                )
            }
        }
    }

    val editingTag = uiState.editingTag
    if (editingTag != null) {
        TagEditorBottomSheet(
            editingTag = editingTag,
            isDarkMode = isDarkMode,
            strings = strings,
            onRemove = onRemoveEditingTag,
            onSwapTag = onSwapEditingTag,
            onDismiss = onDismissTagEditor,
        )
    }
}

@Composable
private fun SubModeTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.height(38.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SelectedVoiceCard(
    label: String,
    voice: VoiceProfile,
    isSavedSample: Boolean,
    isPreviewLoading: Boolean,
    strings: UiStrings,
    uiLanguage: AppLanguage,
    isDarkMode: Boolean,
    onChangeVoice: () -> Unit,
    onPreview: (() -> Unit)? = null,
    testTagPrefix: String = "primary",
) {
    val voiceName = if (uiLanguage == AppLanguage.ENGLISH) voice.nameEn else voice.nameHi
    val styleTag = if (uiLanguage == AppLanguage.ENGLISH) voice.styleTagEn else voice.styleTagHi

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_selected_voice_card"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val isClonedVoice = voice.id.startsWith("cv_")
                if (isSavedSample || isClonedVoice) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isDarkMode) SavedSampleContainerDark else SavedSampleContainerLight,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = if (isDarkMode) SavedSampleGreenDark else SavedSampleGreenLight,
                                modifier = Modifier.size(11.dp),
                            )
                            Text(
                                text = if (isClonedVoice) "My Cloned Voice • HF Engine" else strings.savedSampleBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isDarkMode) SavedSampleGreenDark else SavedSampleGreenLight,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = voiceName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TagPill(text = voice.languageTag)
                        TagPill(text = styleTag)
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onPreview != null) {
                        IconButton(
                            onClick = onPreview,
                            enabled = !isPreviewLoading,
                            modifier = Modifier.size(48.dp),
                        ) {
                            if (isPreviewLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = strings.preview,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onChangeVoice,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("${testTagPrefix}_change_voice_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = strings.changeVoice,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SingleSpeechEditor(
    uiState: StudioUiState,
    quotaSnapshot: QuotaDashboardSnapshot,
    deviceTtsState: DeviceTtsState,
    savedSampleIds: Set<String>,
    strings: UiStrings,
    uiLanguage: AppLanguage,
    isDarkMode: Boolean,
    onOpenVoicePicker: () -> Unit,
    onPreviewSelectedVoice: () -> Unit,
    onScriptChange: (String) -> Unit,
    onInsertTag: (String) -> Unit,
    onSmartEnhance: () -> Unit,
    onUndoEnhance: () -> Unit,
    onSelectIntensity: (EnhanceIntensity) -> Unit,
    onToggleSoundEffects: (Boolean) -> Unit,
    onTogglePureHaryanviTouch: (Boolean) -> Unit,
    onSelectTranslateTarget: (String) -> Unit,
    onTranslateScript: () -> Unit,
    onUseFreeDeviceVoice: () -> Unit,
    onStopFreeDeviceVoice: () -> Unit,
    onOpenTagEditor: (ParsedScriptTag) -> Unit,
    onToggleQuotaSaver: (Boolean) -> Unit,
    onCustomStyleChange: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSelectMastering: (MasteringPreset) -> Unit,
    onSelectModel: (String) -> Unit,
    onGenerateSpeech: () -> Unit,
) {
    val parsedTags = remember(uiState.scriptText) {
        ScriptTagParser.extractTags(uiState.scriptText)
    }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Scrollable workspace above sticky Create Voice dock
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ALWAYS VISIBLE "Select Voice" Box right above the script text box
            SelectedVoiceCard(
                label = strings.selectVoiceLabel,
                voice = uiState.selectedVoice,
                isSavedSample = uiState.selectedVoice.id in savedSampleIds,
                isPreviewLoading = uiState.previewLoadingVoiceId == uiState.selectedVoice.id,
                strings = strings,
                uiLanguage = uiLanguage,
                isDarkMode = isDarkMode,
                onChangeVoice = onOpenVoicePicker,
                onPreview = onPreviewSelectedVoice,
                testTagPrefix = "main",
            )

            // Script Text Box with cleanly separated Character Counter row & Quick Tags strip
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = uiState.scriptText,
                        onValueChange = { if (it.length <= 6000) onScriptChange(it) },
                        placeholder = {
                            Text(
                                text = strings.scriptHint,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        },
                        minLines = 5,
                        maxLines = 8,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("script_input_box"),
                    )

                    // Dedicated thin row for Character Counter + Clear (zero overlap with tags)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = strings.insertTagHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${uiState.scriptText.length} / 6000",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("script_char_counter"),
                            )
                            if (uiState.scriptText.isNotEmpty()) {
                                Surface(
                                    onClick = { onScriptChange("") },
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.testTag("script_clear_button"),
                                ) {
                                    Text(
                                        text = strings.clearText,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Dedicated horizontal scrollable Quick Emotion & Pause Tags strip
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        listOf(
                            "[pause 0.7s]",
                            "[pause 1.5s]",
                            "[excited]",
                            "[laugh]",
                            "[serious]",
                            "[whisper]",
                            "[sfx: whoosh]",
                        ).forEach { tag ->
                            Surface(
                                onClick = { onInsertTag(tag) },
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Secondary "Enhance Script" + "Undo" bar (Strictly text-only, never generates audio)
            EnhanceScriptActionRow(
                scriptNotBlank = uiState.scriptText.isNotBlank(),
                isEnhancing = uiState.isEnhancing,
                canUndo = uiState.enhanceUndoStack.isNotEmpty(),
                detectedMood = uiState.detectedMood,
                pureHaryanviTouch = uiState.pureHaryanviTouch,
                activeEnhanceEngine = quotaSnapshot.shortEnhanceEngineLabel,
                strings = strings,
                onEnhanceClick = onSmartEnhance,
                onUndoClick = onUndoEnhance,
            )

            // Clickable colored chips for all Emotion, Pause, and SFX tags currently in the script
            ClickableTagChipsCard(
                tags = parsedTags,
                isDarkMode = isDarkMode,
                strings = strings,
                onTagClick = onOpenTagEditor,
            )

            // Collapsible "Advanced Tools" card (collapsed by default for clean ElevenLabs minimalism)
            val summaryText = buildString {
                append(uiState.enhanceIntensity.label)
                append(" · SFX ")
                append(if (uiState.addSoundEffects) "On" else "Off")
                if (uiState.pureHaryanviTouch) append(" · Haryanvi Touch")
                append(" · ")
                append(String.format(Locale.US, "%.2fx", uiState.speakingSpeed))
                append(" · Saver ")
                append(if (uiState.quotaSaverMode) "On" else "Off")
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Surface(
                        onClick = { advancedExpanded = !advancedExpanded },
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("advanced_tools_toggle"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Tune,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column {
                                    Text(
                                        text = strings.advancedToolsTitle,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = summaryText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Icon(
                                imageVector = if (advancedExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = if (advancedExpanded) "Collapse Advanced Tools" else "Expand Advanced Tools",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = advancedExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))

                            SmartEnhanceOptionsSection(
                                intensity = uiState.enhanceIntensity,
                                addSoundEffects = uiState.addSoundEffects,
                                pureHaryanviTouch = uiState.pureHaryanviTouch,
                                strings = strings,
                                onSelectIntensity = onSelectIntensity,
                                onToggleSoundEffects = onToggleSoundEffects,
                                onTogglePureHaryanviTouch = onTogglePureHaryanviTouch,
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))

                            TranslateScriptBar(
                                scriptNotBlank = uiState.scriptText.isNotBlank(),
                                isTranslating = uiState.isTranslating,
                                selectedTarget = uiState.translateTargetLanguage,
                                strings = strings,
                                onSelectTarget = onSelectTranslateTarget,
                                onTranslateClick = onTranslateScript,
                            )

                            SharedSynthesisControls(
                                uiState = uiState,
                                strings = strings,
                                uiLanguage = uiLanguage,
                                onCustomStyleChange = onCustomStyleChange,
                                onSpeedChange = onSpeedChange,
                                onSelectMastering = onSelectMastering,
                                onSelectModel = onSelectModel,
                            )

                            QuotaSaverRowCard(
                                enabled = uiState.quotaSaverMode,
                                strings = strings,
                                onToggle = onToggleQuotaSaver,
                                testTag = "voices_quota_saver_switch",
                            )
                        }
                    }
                }
            }

            if (uiState.allKeysCooldownBanner || quotaSnapshot.allGeminiInCooldownOrExhausted) {
                AllKeysCooldownRecoveryCard(
                    quotaSnapshot = quotaSnapshot,
                    deviceTtsState = deviceTtsState,
                    strings = strings,
                    onUseFreeDeviceVoice = onUseFreeDeviceVoice,
                    onStopFreeDeviceVoice = onStopFreeDeviceVoice,
                )
            }

            SynthesisFeedbackBanner(uiState.synthesisState)

            // Generous bottom breathing room so the last item never feels cramped against the sticky CTA
            Spacer(modifier = Modifier.height(24.dp))
        }

        // ALWAYS STICKY primary "Create Voice" button directly above MiniPlayer & Bottom Navigation Bar
        StickyCreateVoiceDock(
            enabled = uiState.scriptText.isNotBlank() && uiState.synthesisState !is SynthesisUiState.Loading,
            isLoading = uiState.synthesisState is SynthesisUiState.Loading,
            label = strings.generateSpeech,
            loadingLabel = strings.generatingSpeech,
            testTag = "generate_speech_button",
            onClick = onGenerateSpeech,
        )
    }
}

@Composable
private fun StickyCreateVoiceDock(
    enabled: Boolean,
    isLoading: Boolean,
    label: String,
    loadingLabel: String,
    testTag: String,
    onClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline, thickness = 1.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Button(
                    onClick = onClick,
                    enabled = enabled,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag(testTag),
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(loadingLabel, style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(Icons.Outlined.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogueEditor(
    uiState: StudioUiState,
    savedSampleIds: Set<String>,
    strings: UiStrings,
    uiLanguage: AppLanguage,
    isDarkMode: Boolean,
    onOpenSpeakerPicker: (Int) -> Unit,
    onUpdateTurnText: (String, String) -> Unit,
    onToggleTurnSpeaker: (String) -> Unit,
    onAddTurn: () -> Unit,
    onRemoveTurn: (String) -> Unit,
    onCustomStyleChange: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSelectMastering: (MasteringPreset) -> Unit,
    onSelectModel: (String) -> Unit,
    onGenerateDialogue: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SelectedVoiceCard(
                label = strings.speaker1Label,
                voice = uiState.selectedVoice,
                isSavedSample = uiState.selectedVoice.id in savedSampleIds,
                isPreviewLoading = false,
                strings = strings,
                uiLanguage = uiLanguage,
                isDarkMode = isDarkMode,
                onChangeVoice = { onOpenSpeakerPicker(1) },
                testTagPrefix = "speaker1",
            )

            SelectedVoiceCard(
                label = strings.speaker2Label,
                voice = uiState.speakerTwoVoice,
                isSavedSample = uiState.speakerTwoVoice.id in savedSampleIds,
                isPreviewLoading = false,
                strings = strings,
                uiLanguage = uiLanguage,
                isDarkMode = isDarkMode,
                onChangeVoice = { onOpenSpeakerPicker(2) },
                testTagPrefix = "speaker2",
            )

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = strings.scriptHintDialogue,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    uiState.dialogueTurns.forEachIndexed { idx, turn ->
                        DialogueTurnRow(
                            index = idx + 1,
                            turn = turn,
                            speakerOneName = if (uiLanguage == AppLanguage.ENGLISH) uiState.selectedVoice.nameEn else uiState.selectedVoice.nameHi,
                            speakerTwoName = if (uiLanguage == AppLanguage.ENGLISH) uiState.speakerTwoVoice.nameEn else uiState.speakerTwoVoice.nameHi,
                            hint = strings.turnLineHint,
                            canRemove = uiState.dialogueTurns.size > 1,
                            onToggleSpeaker = { onToggleTurnSpeaker(turn.id) },
                            onTextChange = { onUpdateTurnText(turn.id, it) },
                            onRemove = { onRemoveTurn(turn.id) },
                        )
                    }

                    OutlinedButton(
                        onClick = onAddTurn,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_dialogue_turn_button"),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.addTurn, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            SharedSynthesisControls(
                uiState = uiState,
                strings = strings,
                uiLanguage = uiLanguage,
                onCustomStyleChange = onCustomStyleChange,
                onSpeedChange = onSpeedChange,
                onSelectMastering = onSelectMastering,
                onSelectModel = onSelectModel,
            )

            SynthesisFeedbackBanner(uiState.synthesisState)

            Spacer(modifier = Modifier.height(24.dp))
        }

        val hasDialogueText = uiState.dialogueTurns.any { it.text.isNotBlank() }
        StickyCreateVoiceDock(
            enabled = hasDialogueText && uiState.synthesisState !is SynthesisUiState.Loading,
            isLoading = uiState.synthesisState is SynthesisUiState.Loading,
            label = strings.generateSpeech,
            loadingLabel = strings.generatingSpeech,
            testTag = "generate_dialogue_button",
            onClick = onGenerateDialogue,
        )
    }
}

@Composable
private fun DialogueTurnRow(
    index: Int,
    turn: DialogueTurn,
    speakerOneName: String,
    speakerTwoName: String,
    hint: String,
    canRemove: Boolean,
    onToggleSpeaker: () -> Unit,
    onTextChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                onClick = onToggleSpeaker,
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Text(
                    text = "#$index • ${if (turn.speakerIndex == 1) speakerOneName else speakerTwoName} (Tap to switch)",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canRemove) {
                IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = "Remove turn",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        OutlinedTextField(
            value = turn.text,
            onValueChange = onTextChange,
            placeholder = { Text(hint, style = MaterialTheme.typography.bodyMedium) },
            maxLines = 3,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun SharedSynthesisControls(
    uiState: StudioUiState,
    strings: UiStrings,
    uiLanguage: AppLanguage,
    onCustomStyleChange: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSelectMastering: (MasteringPreset) -> Unit,
    onSelectModel: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = uiState.customStyle,
                onValueChange = { if (it.length <= 240) onCustomStyleChange(it) },
                label = { Text(strings.customStyleLabel) },
                placeholder = { Text(strings.customStyleHint) },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_style_input"),
            )

            // Speed Slider
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(strings.speedLabel, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = "${"%.2f".format(uiState.speakingSpeed)}x",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Slider(
                    value = uiState.speakingSpeed,
                    onValueChange = onSpeedChange,
                    valueRange = 0.6f..1.6f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier.testTag("speed_slider"),
                )
            }

            // Studio Mastering DSP Filter Presets
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(strings.masteringLabel, style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MasteringPreset.entries.forEach { preset ->
                        val label = if (uiLanguage == AppLanguage.ENGLISH) preset.labelEn else preset.labelHi
                        FilterChip(
                            selected = uiState.masteringPreset == preset,
                            onClick = { onSelectMastering(preset) },
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        )
                    }
                }
            }

            // Flash-only TTS Engine Selector (Never Pro TTS)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(strings.modelLabel, style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = uiState.selectedModel == TtsModels.FLASH_LITE,
                        onClick = { onSelectModel(TtsModels.FLASH_LITE) },
                        label = { Text("Flash-Lite (High Quota)", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                    FilterChip(
                        selected = uiState.selectedModel == TtsModels.FLASH_HD,
                        onClick = { onSelectModel(TtsModels.FLASH_HD) },
                        label = { Text("Flash 3.8 (Dialect HD)", style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun TranslateScriptBar(
    scriptNotBlank: Boolean,
    isTranslating: Boolean,
    selectedTarget: String,
    strings: UiStrings,
    onSelectTarget: (String) -> Unit,
    onTranslateClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf("Haryanvi", "Hindi", "Hinglish", "English").forEach { lang ->
                    FilterChip(
                        selected = selectedTarget == lang,
                        onClick = { onSelectTarget(lang) },
                        label = { Text(lang, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onTranslateClick,
                enabled = scriptNotBlank && !isTranslating,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("voices_translate_button"),
            ) {
                if (isTranslating) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.translatingButton, style = MaterialTheme.typography.labelSmall)
                } else {
                    Icon(Icons.Outlined.Translate, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(strings.translateButton, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun AllKeysCooldownRecoveryCard(
    quotaSnapshot: QuotaDashboardSnapshot,
    deviceTtsState: DeviceTtsState,
    strings: UiStrings,
    onUseFreeDeviceVoice: () -> Unit,
    onStopFreeDeviceVoice: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cooldown_recovery_card"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = strings.allKeysCooldownTitle,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            val cdNote = if (quotaSnapshot.shortestCooldownRemainingSec > 0) {
                "Next key ready in ${quotaSnapshot.shortestCooldownRemainingSec}s • ${strings.dailyResetLabel}: ${quotaSnapshot.resetCountdownHms}"
            } else {
                "${strings.dailyResetLabel}: ${quotaSnapshot.resetCountdownHms} (${quotaSnapshot.resetLocalHint})"
            }
            Text(
                text = cdNote,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            OutlinedButton(
                onClick = {
                    if (deviceTtsState.isSpeaking) onStopFreeDeviceVoice() else onUseFreeDeviceVoice()
                },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voices_free_device_voice_button"),
            ) {
                Icon(
                    imageVector = if (deviceTtsState.isSpeaking) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.VolumeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (deviceTtsState.isSpeaking) strings.stopDeviceVoice else strings.useFreeDeviceVoice,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun SynthesisFeedbackBanner(state: SynthesisUiState) {
    when (state) {
        is SynthesisUiState.Error -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        is SynthesisUiState.Success -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        else -> Unit
    }
}

@Composable
private fun SpeechHistoryList(
    historyState: HistoryUiState,
    playerState: PlayerState,
    strings: UiStrings,
    onPlay: (SpeechHistoryDoc) -> Unit,
    onLoadIntoEditor: (SpeechHistoryDoc) -> Unit,
    onDownload: (SpeechHistoryDoc) -> Unit,
    onDelete: (SpeechHistoryDoc) -> Unit,
) {
    when (historyState) {
        is HistoryUiState.Loading -> {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
            }
        }

        is HistoryUiState.Error -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = historyState.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        is HistoryUiState.Success -> {
            if (historyState.items.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(strings.historyEmptyTitle, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = strings.historyEmptySubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(historyState.items, key = { it.id }) { item ->
                        val isPlayingThis = playerState.activeTrackId == item.id && playerState.isPlaying
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("history_item_${item.id}"),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.voiceName,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${item.languageLabel} • ${formatDuration(item.durationMs)} • ${item.modelUsed}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(onClick = { onPlay(item) }) {
                                        Icon(
                                            imageVector = if (isPlayingThis) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                            contentDescription = "Play history item",
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = item.scriptText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(onClick = { onLoadIntoEditor(item) }) {
                                        Icon(Icons.Outlined.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(strings.loadIntoEditor, style = MaterialTheme.typography.labelMedium)
                                    }
                                    IconButton(onClick = { onDownload(item) }) {
                                        Icon(Icons.Outlined.Download, contentDescription = strings.downloadAudio, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { onDelete(item) }) {
                                        Icon(Icons.Filled.DeleteOutline, contentDescription = strings.deleteItem, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
