package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material.icons.outlined.AutoAwesomeMotion
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Stop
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.audio.LiveRecordingState
import com.example.audio.PlayerState
import com.example.studio.AgentChatMessage
import com.example.studio.AgentOrbPhase
import com.example.studio.AgentRolePreset
import com.example.studio.ConversationalAgentUiState
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun StudioConversationalAgentSection(
    state: ConversationalAgentUiState,
    recordingState: LiveRecordingState,
    playerState: PlayerState,
    savedSamplesCount: Int,
    historyCount: Int,
    onSelectRole: (AgentRolePreset) -> Unit,
    onCustomRolePromptChange: (String) -> Unit,
    onOpenAgentVoicePicker: () -> Unit,
    onStartVoiceCapture: () -> Unit,
    onStopVoiceCapture: () -> Unit,
    onTypedInputChange: (String) -> Unit,
    onSendTypedMessage: () -> Unit,
    onPlayAgentReply: (AgentChatMessage) -> Unit,
    onClearCall: () -> Unit,
    onOpenDialogue: () -> Unit,
) {
    val context = LocalContext.current
    var permissionDeniedNote by remember { mutableStateOf(false) }

    val micLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            permissionDeniedNote = false
            onStartVoiceCapture()
        } else {
            permissionDeniedNote = true
        }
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
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Outlined.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(22.dp))
                    Text("Live AI Voice Agent", style = MaterialTheme.typography.titleLarge)
                }
                if (state.messages.isNotEmpty()) {
                    IconButton(onClick = onClearCall) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear conversation")
                    }
                }
            }

            // Role Selector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AgentRolePreset.entries.forEach { role ->
                    FilterChip(
                        selected = state.selectedRole == role,
                        onClick = { onSelectRole(role) },
                        label = { Text(role.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }

            if (state.selectedRole == AgentRolePreset.CUSTOM) {
                OutlinedTextField(
                    value = state.customRolePrompt,
                    onValueChange = { if (it.length <= 500) onCustomRolePromptChange(it) },
                    label = { Text("Custom Agent Personality") },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            OutlinedButton(
                onClick = onOpenAgentVoicePicker,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("agent_pick_voice_button"),
            ) {
                Text(
                    text = "Agent Voice: ${state.agentVoice.nameEn} (${state.agentVoice.languageTag})",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Circular Animated Voice Orb Stage
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AnimatedVoiceOrb(
                    phase = state.orbPhase,
                    micLevel = state.micLevel,
                )

                Text(
                    text = when (state.orbPhase) {
                        AgentOrbPhase.IDLE -> state.selectedRole.greetingHint
                        AgentOrbPhase.LISTENING -> "Listening... Tap Stop to Send"
                        AgentOrbPhase.THINKING -> "Thinking & Preparing Reply..."
                        AgentOrbPhase.SPEAKING -> "${state.agentVoice.nameEn} Speaking..."
                    },
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (state.orbPhase == AgentOrbPhase.LISTENING) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )

                val isRecordingAgent = recordingState.isRecording && state.orbPhase == AgentOrbPhase.LISTENING
                Button(
                    onClick = {
                        if (isRecordingAgent) {
                            onStopVoiceCapture()
                        } else {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) onStartVoiceCapture()
                            else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    enabled = !state.isProcessingTurn,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRecordingAgent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("agent_mic_talk_button"),
                ) {
                    if (state.isProcessingTurn) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Processing...", style = MaterialTheme.typography.labelLarge)
                    } else {
                        Icon(
                            imageVector = if (isRecordingAgent) Icons.Outlined.Stop else Icons.Outlined.Mic,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isRecordingAgent) "Send Voice" else "Tap to Speak (Hindi / English)",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            if (permissionDeniedNote) {
                Text(
                    text = "Microphone permission is required for live voice conversation.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            // Optional Quick Typed Input alongside Voice Orb
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.typedInput,
                    onValueChange = onTypedInputChange,
                    placeholder = { Text("Or type a message to talk...") },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("agent_typed_input"),
                )
                Button(
                    onClick = onSendTypedMessage,
                    enabled = state.typedInput.isNotBlank() && !state.isProcessingTurn,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("agent_send_typed_button"),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send text message")
                }
            }

            if (!state.errorMessage.isNullOrBlank()) {
                Text(state.errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            // Live Conversation Transcript
            if (state.messages.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Text("Live Transcript", style = MaterialTheme.typography.titleMedium)

                state.messages.forEach { msg ->
                    val isPlayingMsg = playerState.activeTrackId == "agent_reply_${msg.id}" && playerState.isPlaying
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (msg.isUser) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (msg.isUser) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                        ),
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
                                TagPill(text = if (msg.isUser) "You" else state.agentVoice.nameEn)
                                if (!msg.isUser && !msg.audioFilePath.isNullOrBlank()) {
                                    OutlinedButton(
                                        onClick = { onPlayAgentReply(msg) },
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    ) {
                                        Icon(
                                            imageVector = if (isPlayingMsg) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                            contentDescription = "Play reply",
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(if (isPlayingMsg) "Pause" else "Replay", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            Text(msg.text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }

    // Preserved Studio Workspace Quick Summary Card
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Outlined.AutoAwesomeMotion, contentDescription = null, modifier = Modifier.size(22.dp))
                Text("Multi-Speaker Workspace", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                text = "Active Workspace: $savedSamplesCount locked samples • $historyCount generated tracks.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onOpenDialogue,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text("Open Multi-Speaker Dialogue Mode", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun AnimatedVoiceOrb(
    phase: AgentOrbPhase,
    micLevel: Float,
) {
    val transition = rememberInfiniteTransition(label = "voice_orb_spin")
    val spinDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    AgentOrbPhase.THINKING -> 1400
                    AgentOrbPhase.SPEAKING -> 2200
                    AgentOrbPhase.LISTENING -> 2600
                    AgentOrbPhase.IDLE -> 7000
                },
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_spin",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orb_breathe",
    )

    val liveBoost by animateFloatAsState(
        targetValue = when (phase) {
            AgentOrbPhase.LISTENING -> 1f + micLevel * 0.45f
            AgentOrbPhase.SPEAKING -> 1.15f
            AgentOrbPhase.THINKING -> 1.05f
            AgentOrbPhase.IDLE -> 0.95f
        },
        label = "orb_scale",
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val accentColor = when (phase) {
        AgentOrbPhase.LISTENING -> MaterialTheme.colorScheme.error
        AgentOrbPhase.THINKING -> MaterialTheme.colorScheme.tertiary
        AgentOrbPhase.SPEAKING -> MaterialTheme.colorScheme.primary
        AgentOrbPhase.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier.size(164.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseR = size.minDimension * 0.28f * liveBoost * breathe

            // Outer ambient halo ring
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accentColor.copy(alpha = 0.24f), Color.Transparent),
                    center = center,
                    radius = baseR * 1.7f,
                ),
                radius = baseR * 1.7f,
                center = center,
            )

            // Orbiting harmonic wave rings
            val rad = Math.toRadians(spinDeg.toDouble())
            for (ring in 0 until 3) {
                val angle = rad + (ring * 2.094)
                val offset = Offset(
                    x = center.x + (cos(angle) * 6.dp.toPx()).toFloat(),
                    y = center.y + (sin(angle) * 6.dp.toPx()).toFloat(),
                )
                drawCircle(
                    color = accentColor.copy(alpha = 0.42f - ring * 0.10f),
                    radius = baseR + (ring * 7.dp.toPx()),
                    center = offset,
                    style = Stroke(width = 2.2.dp.toPx()),
                )
            }

            // Core glowing orb
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryColor.copy(alpha = 0.95f), accentColor.copy(alpha = 0.78f)),
                    center = center,
                    radius = baseR,
                ),
                radius = baseR,
                center = center,
            )
        }
    }
}
