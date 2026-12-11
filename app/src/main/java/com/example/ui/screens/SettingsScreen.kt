package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.DeviceTtsState
import com.example.data.model.TtsModels
import com.example.data.model.VoiceCatalog
import com.example.data.model.VoiceGender
import com.example.data.model.VoiceProfile
import com.example.data.remote.QuotaDashboardSnapshot
import com.example.ui.StudioUiState
import com.example.ui.components.ApiQuotaMonitorCard
import com.example.ui.strings.AppLanguage
import com.example.ui.strings.UiStrings

@Composable
fun SettingsScreen(
    uiState: StudioUiState,
    quotaSnapshot: QuotaDashboardSnapshot,
    deviceTtsState: DeviceTtsState,
    strings: UiStrings,
    uiLanguage: AppLanguage,
    isDarkMode: Boolean,
    isDemoMode: Boolean,
    userEmail: String?,
    onToggleTheme: (Boolean) -> Unit,
    onToggleLanguage: (AppLanguage) -> Unit,
    onToggleQuotaSaver: (Boolean) -> Unit,
    onTestKeySlot: (String) -> Unit,
    onToggleGroq: (Boolean) -> Unit,
    onUseFreeDeviceVoice: () -> Unit,
    onStopFreeDeviceVoice: () -> Unit,
    onDraftModelChange: (String) -> Unit,
    onDraftGenderFilterChange: (VoiceGender?) -> Unit,
    onDraftLanguageFilterChange: (String) -> Unit,
    onDraftVoiceChange: (VoiceProfile) -> Unit,
    onDraftSpeedChange: (Float) -> Unit,
    onDraftBassChange: (Float) -> Unit,
    onDraftClarityChange: (Float) -> Unit,
    onDraftNormalizeChange: (Boolean) -> Unit,
    onTestVoice: () -> Unit,
    onApplyVoice: () -> Unit,
    onSaveVoice: () -> Unit,
    onResetVoice: () -> Unit,
    onClearCache: () -> Unit,
    onSignOut: () -> Unit,
) {
    val activeVoiceName = if (uiLanguage == AppLanguage.ENGLISH) {
        uiState.selectedVoice.nameEn
    } else {
        uiState.selectedVoice.nameHi
    }

    val availableLanguages = remember {
        listOf("All") + VoiceCatalog.voices.map { it.languageTag }.distinct()
    }

    val filteredVoiceOptions = remember(uiState.settingsGenderFilter, uiState.settingsLanguageFilter) {
        VoiceCatalog.voices.filter { voice ->
            val genderOk = uiState.settingsGenderFilter == null || voice.gender == uiState.settingsGenderFilter
            val langOk = uiState.settingsLanguageFilter == "All" || voice.languageTag == uiState.settingsLanguageFilter
            genderOk && langOk
        }
    }

    val scrollState = rememberScrollState()
    LaunchedEffect(uiState.settingsScrollRequestNonce) {
        if (uiState.settingsScrollRequestNonce > 0) {
            scrollState.animateScrollTo(0)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 0. API QUOTA MONITOR, MULTI-KEY FAILOVER, GROQ OFFLOAD & FREE DEVICE VOICE
        ApiQuotaMonitorCard(
            snapshot = quotaSnapshot,
            deviceTtsState = deviceTtsState,
            strings = strings,
            isDarkMode = isDarkMode,
            onTestKeySlot = onTestKeySlot,
            onToggleGroq = onToggleGroq,
            onUseFreeDeviceVoice = onUseFreeDeviceVoice,
            onStopFreeDeviceVoice = onStopFreeDeviceVoice,
        )

        // 1. VOICE SETTINGS (Real supported controls only)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = strings.voiceSettingsTitle,
                    style = MaterialTheme.typography.titleLarge,
                )

                // Active Voice & Model summary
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
                        Text(
                            text = "${strings.currentVoicePrefix}: $activeVoiceName (${uiState.selectedVoice.prebuiltVoiceName})",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = "${strings.voiceModelPrefix}: ${uiState.selectedModel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Voice Model selector
                Text(strings.modelLabel, style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = uiState.draftModel == TtsModels.FLASH_LITE,
                        onClick = { onDraftModelChange(TtsModels.FLASH_LITE) },
                        label = { Text(TtsModels.FLASH_LITE, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                    FilterChip(
                        selected = uiState.draftModel == TtsModels.FLASH_HD,
                        onClick = { onDraftModelChange(TtsModels.FLASH_HD) },
                        label = { Text(TtsModels.FLASH_HD, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }

                // Quota Saver (Single-Call Mode) switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(strings.quotaSaverLabel, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = if (uiState.quotaSaverMode) strings.quotaSaverOnHint else strings.quotaSaverOffHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = uiState.quotaSaverMode,
                        onCheckedChange = onToggleQuotaSaver,
                        modifier = Modifier.testTag("settings_quota_saver_switch"),
                    )
                }

                // Male / Female filter
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = uiState.settingsGenderFilter == null,
                        onClick = { onDraftGenderFilterChange(null) },
                        label = { Text(strings.genderAll, style = MaterialTheme.typography.labelSmall) },
                    )
                    FilterChip(
                        selected = uiState.settingsGenderFilter == VoiceGender.MALE,
                        onClick = { onDraftGenderFilterChange(VoiceGender.MALE) },
                        label = { Text(strings.genderMale, style = MaterialTheme.typography.labelSmall) },
                    )
                    FilterChip(
                        selected = uiState.settingsGenderFilter == VoiceGender.FEMALE,
                        onClick = { onDraftGenderFilterChange(VoiceGender.FEMALE) },
                        label = { Text(strings.genderFemale, style = MaterialTheme.typography.labelSmall) },
                    )
                }

                // Language filter
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    availableLanguages.forEach { lang ->
                        FilterChip(
                            selected = uiState.settingsLanguageFilter == lang,
                            onClick = { onDraftLanguageFilterChange(lang) },
                            label = { Text(lang, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                // Voice Name / Voice ID horizontal selector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    filteredVoiceOptions.forEach { voice ->
                        val isDraftSelected = voice.id == uiState.draftVoice.id
                        val name = if (uiLanguage == AppLanguage.ENGLISH) voice.nameEn else voice.nameHi
                        FilterChip(
                            selected = isDraftSelected,
                            onClick = { onDraftVoiceChange(voice) },
                            label = {
                                Text(
                                    text = "$name (${voice.prebuiltVoiceName})",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                // Speaking Speed
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(strings.speedLabel, style = MaterialTheme.typography.titleSmall)
                        Text("${"%.2f".format(uiState.draftSpeed)}x", style = MaterialTheme.typography.labelSmall)
                    }
                    Slider(
                        value = uiState.draftSpeed,
                        onValueChange = onDraftSpeedChange,
                        valueRange = 0.6f..1.6f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }

                // Supported DSP Mastering Controls (Bass Warmth, Vocal Clarity, Volume Normalization)
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(strings.bassBoostLabel, style = MaterialTheme.typography.titleSmall)
                        Text("+${"%.1f".format(uiState.draftBassGainDb)} dB", style = MaterialTheme.typography.labelSmall)
                    }
                    Slider(
                        value = uiState.draftBassGainDb,
                        onValueChange = onDraftBassChange,
                        valueRange = 0f..8f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(strings.clarityBoostLabel, style = MaterialTheme.typography.titleSmall)
                        Text("+${"%.1f".format(uiState.draftClarityGainDb)} dB", style = MaterialTheme.typography.labelSmall)
                    }
                    Slider(
                        value = uiState.draftClarityGainDb,
                        onValueChange = onDraftClarityChange,
                        valueRange = 0f..8f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                        ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(strings.normalizeVolumeLabel, style = MaterialTheme.typography.titleSmall)
                    Switch(
                        checked = uiState.draftNormalizeVolume,
                        onCheckedChange = onDraftNormalizeChange,
                    )
                }

                // Action buttons: Test Voice, Apply Voice, Save Voice, Reset Voice
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val testingThis = uiState.previewLoadingVoiceId == uiState.draftVoice.id
                    OutlinedButton(
                        onClick = onTestVoice,
                        enabled = !testingThis,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_test_voice_button"),
                    ) {
                        if (testingThis) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(strings.testVoice, style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    OutlinedButton(
                        onClick = onApplyVoice,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_apply_voice_button"),
                    ) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.applyVoice, style = MaterialTheme.typography.labelMedium)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onSaveVoice,
                        enabled = !uiState.isSavingSettings,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_save_voice_button"),
                    ) {
                        if (uiState.isSavingSettings) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = strings.saveVoice,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onResetVoice,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_reset_voice_button"),
                    ) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(strings.resetVoice, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // 2. Appearance & Language
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(strings.appearanceLanguageTitle, style = MaterialTheme.typography.titleMedium)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(strings.darkModeLabel, style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = isDarkMode,
                        onCheckedChange = onToggleTheme,
                        modifier = Modifier.testTag("settings_dark_mode_switch"),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(strings.uiLanguageLabel, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = uiLanguage == AppLanguage.ENGLISH,
                            onClick = { onToggleLanguage(AppLanguage.ENGLISH) },
                            label = { Text("English") },
                        )
                        FilterChip(
                            selected = uiLanguage == AppLanguage.HINDI,
                            onClick = { onToggleLanguage(AppLanguage.HINDI) },
                            label = { Text("हिंदी") },
                        )
                    }
                }
            }
        }

        // 3. Local Audio Cache
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(strings.cacheSectionTitle, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = strings.localCacheInfo(
                        uiState.cacheStats.fileCount,
                        formatBytes(uiState.cacheStats.totalBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onClearCache,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clear_local_cache_button"),
                ) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(strings.clearLocalCache, style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // 4. Account
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(strings.accountSectionTitle, style = MaterialTheme.typography.titleMedium)
                if (isDemoMode) {
                    Text(
                        text = strings.demoModeAccountBadge,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (!userEmail.isNullOrBlank()) {
                    Text(
                        text = userEmail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = onSignOut,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sign_out_button"),
                ) {
                    Icon(Icons.Outlined.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isDemoMode) strings.exitDemoButton else strings.signOut,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${"%.1f".format(kb)} KB"
    return "${"%.2f".format(kb / 1024.0)} MB"
}
