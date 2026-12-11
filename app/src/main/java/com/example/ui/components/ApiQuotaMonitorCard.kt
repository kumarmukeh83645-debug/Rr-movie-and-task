package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.DeviceTtsState
import com.example.data.remote.ApiKeySlotUi
import com.example.data.remote.KeySlotStatus
import com.example.data.remote.QuotaDashboardSnapshot
import com.example.ui.strings.UiStrings
import com.example.ui.theme.SavedSampleContainerDark
import com.example.ui.theme.SavedSampleContainerLight
import com.example.ui.theme.SavedSampleGreenDark
import com.example.ui.theme.SavedSampleGreenLight
import com.example.ui.theme.TagEmotionBgDark
import com.example.ui.theme.TagEmotionBgLight
import com.example.ui.theme.TagEmotionTextDark
import com.example.ui.theme.TagEmotionTextLight

@Composable
fun ApiQuotaMonitorCard(
    snapshot: QuotaDashboardSnapshot,
    deviceTtsState: DeviceTtsState,
    strings: UiStrings,
    isDarkMode: Boolean,
    onTestKeySlot: (String) -> Unit,
    onToggleGroq: (Boolean) -> Unit,
    onUseFreeDeviceVoice: () -> Unit,
    onStopFreeDeviceVoice: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_api_quota_monitor_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = strings.apiQuotaMonitorTitle,
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = strings.apiQuotaSubtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Combined Quota Progress & Reset Summary
            Surface(
                shape = RoundedCornerShape(10.dp),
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
                        Text(
                            text = "${snapshot.combinedRemainingPercent}% Remaining",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        )
                        Text(
                            text = "${snapshot.combinedGeminiUsedRequests} / ${snapshot.combinedGeminiDailyQuota} req • ${snapshot.combinedGeminiUsedChars} chars",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    LinearProgressIndicator(
                        progress = { (snapshot.combinedRemainingPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp),
                        color = if (snapshot.allGeminiInCooldownOrExhausted) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "${strings.dailyResetLabel}: ${snapshot.resetCountdownHms}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            )
                        }
                        Text(
                            text = "${strings.estClipsLeftLabel}: ~${snapshot.estimatedRemainingClips}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        )
                    }

                    Text(
                        text = snapshot.resetLocalHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))

                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "Enhance / Text / Captions: ${snapshot.activeTextModel}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Voice TTS Only: ${snapshot.activeTtsModel} (0-API Cache + 1-Call Saver)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Clone & AI SFX: Hugging Face (${if (snapshot.hfSlot.isConfigured) "Ready" else "Not Set"})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Free Device Voice Backup Action (Always real offline Android TextToSpeech)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (snapshot.allGeminiInCooldownOrExhausted) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = if (snapshot.allGeminiInCooldownOrExhausted) {
                                strings.allKeysCooldownTitle
                            } else {
                                strings.useFreeDeviceVoice
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = if (snapshot.allGeminiInCooldownOrExhausted) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = deviceTtsState.statusNote ?: strings.deviceVoiceSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (snapshot.allGeminiInCooldownOrExhausted) {
                                MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            if (deviceTtsState.isSpeaking) onStopFreeDeviceVoice() else onUseFreeDeviceVoice()
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("settings_free_device_voice_button"),
                    ) {
                        Icon(
                            imageVector = if (deviceTtsState.isSpeaking) Icons.Outlined.Stop else Icons.AutoMirrored.Outlined.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (deviceTtsState.isSpeaking) strings.stopDeviceVoice else strings.useFreeDeviceVoice,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            // Gemini Keys Pool (Primary + Backup + Numbered + App Check)
            Text(
                text = strings.geminiKeysPoolTitle,
                style = MaterialTheme.typography.titleSmall,
            )

            snapshot.geminiSlots.forEach { slot ->
                KeySlotRowCard(
                    slot = slot,
                    strings = strings,
                    isDarkMode = isDarkMode,
                    onTest = { onTestKeySlot(slot.id) },
                )
            }

            Text(
                text = "Optional Secrets: GEMINI_API_KEY, GEMINI_BACKUP_API_KEYS, GEMINI_API_KEY_2, GEMINI_API_KEY_3, GEMINI_API_KEY_4",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Groq Smart Offload (Text, Enhance, Translate & Whisper Captions)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = strings.optionalOffloadTitle,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Text(
                    text = strings.optionalOffloadSubtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OffloadProviderCard(
                title = strings.groqSectionLabel,
                secretHint = strings.groqWhisperNote,
                slot = snapshot.groqSlot,
                enabled = snapshot.groqEnabled,
                strings = strings,
                isDarkMode = isDarkMode,
                onToggleEnabled = onToggleGroq,
                onTest = { onTestKeySlot(snapshot.groqSlot.id) },
                switchTestTag = "settings_groq_switch",
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Hugging Face Spaces (Voice Cloning & AI SFX)",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "Secret: HF_TOKEN • Connects to Gradio Voice Cloning & Text-to-Audio Spaces",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            KeySlotRowCard(
                slot = snapshot.hfSlot,
                strings = strings,
                isDarkMode = isDarkMode,
                onTest = { onTestKeySlot(snapshot.hfSlot.id) },
            )
        }
    }
}

@Composable
private fun KeySlotRowCard(
    slot: ApiKeySlotUi,
    strings: UiStrings,
    isDarkMode: Boolean,
    onTest: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                        imageVector = if (slot.isFirebaseAppCheck) Icons.Outlined.GraphicEq else Icons.Outlined.Key,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Column {
                        Text(
                            text = slot.secretName,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${slot.maskedKey} • ${slot.requestsToday}/${slot.estimatedDailyLimit} req (${slot.charsToday} ch)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SlotStatusBadge(slot = slot, strings = strings, isDarkMode = isDarkMode)
                    OutlinedButton(
                        onClick = onTest,
                        enabled = slot.isConfigured && !slot.isTesting,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("test_key_${slot.id}"),
                    ) {
                        if (slot.isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text(strings.testButton, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            LinearProgressIndicator(
                progress = { slot.usageFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )

            val note = slot.lastTestedSummary ?: slot.lastError
            if (!note.isNullOrBlank()) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (slot.status == KeySlotStatus.INVALID) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun OffloadProviderCard(
    title: String,
    secretHint: String,
    slot: ApiKeySlotUi,
    enabled: Boolean,
    strings: UiStrings,
    isDarkMode: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onTest: () -> Unit,
    switchTestTag: String,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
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
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = secretHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier.testTag(switchTestTag),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${slot.maskedKey} • ${slot.requestsToday}/${slot.estimatedDailyLimit} req",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SlotStatusBadge(slot = slot, strings = strings, isDarkMode = isDarkMode)
                    OutlinedButton(
                        onClick = onTest,
                        enabled = slot.isConfigured && !slot.isTesting,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("test_key_${slot.id}"),
                    ) {
                        if (slot.isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Text(strings.testButton, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            val note = slot.lastTestedSummary ?: slot.lastError
            if (!note.isNullOrBlank()) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (slot.status == KeySlotStatus.INVALID) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SlotStatusBadge(
    slot: ApiKeySlotUi,
    strings: UiStrings,
    isDarkMode: Boolean,
) {
    val (bg: Color, fg: Color, label: String) = when (slot.status) {
        KeySlotStatus.READY -> Triple(
            if (isDarkMode) SavedSampleContainerDark else SavedSampleContainerLight,
            if (isDarkMode) SavedSampleGreenDark else SavedSampleGreenLight,
            strings.statusReady,
        )
        KeySlotStatus.COOLDOWN -> Triple(
            if (isDarkMode) TagEmotionBgDark else TagEmotionBgLight,
            if (isDarkMode) TagEmotionTextDark else TagEmotionTextLight,
            "Cooldown ${slot.cooldownRemainingSec}s",
        )
        KeySlotStatus.INVALID -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            strings.statusInvalid,
        )
        KeySlotStatus.NOT_SET -> Triple(
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.onSurfaceVariant,
            strings.statusNotSet,
        )
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.3f)),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = fg,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}
