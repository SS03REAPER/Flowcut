package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.audio.PlaybackState
import com.example.model.ExportFormat
import com.example.model.FreestyleSession
import com.example.model.SessionStatus
import com.example.model.VocalTelemetry
import com.example.ui.components.SessionWaveformScrubber
import com.example.ui.components.StudioParameterSlider
import com.example.ui.components.formatDurationMs
import com.example.ui.theme.AnalogAmber
import com.example.ui.theme.MeterSafeGreen
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.SignalCyan
import com.example.viewmodel.AiTaskState
import com.example.viewmodel.ExportTaskState
import com.example.viewmodel.UiState
import java.io.FileInputStream
import kotlin.math.roundToInt

@Composable
fun SessionsMixScreen(
    sessionsState: UiState<List<FreestyleSession>>,
    selectedSession: FreestyleSession?,
    selectedTelemetry: VocalTelemetry?,
    playbackState: PlaybackState,
    bypassDsp: Boolean,
    aiTaskState: AiTaskState,
    exportTaskState: ExportTaskState,
    hasLocalAudio: (String) -> Boolean,
    onSelectSession: (FreestyleSession) -> Unit,
    onUpdateSession: ((FreestyleSession) -> FreestyleSession) -> Unit,
    onTogglePlayback: (FreestyleSession) -> Unit,
    onSeekPlayback: (Long) -> Unit,
    onToggleBypassDsp: () -> Unit,
    onSaveMix: () -> Unit,
    onRunAiCleanup: () -> Unit,
    onExportMaster: (ExportFormat) -> Unit,
    onDeleteSession: (FreestyleSession) -> Unit,
    onGoToRecord: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var rackTabIndex by remember { mutableIntStateOf(0) }
    var pendingSaveFile by remember { mutableStateOf<java.io.File?>(null) }

    val saveToDeviceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/*")
    ) { destUri ->
        val srcFile = pendingSaveFile
        if (destUri != null && srcFile != null && srcFile.exists()) {
            try {
                context.contentResolver.openOutputStream(destUri)?.use { out ->
                    FileInputStream(srcFile).use { input -> input.copyTo(out) }
                }
            } catch (_: Exception) {
            }
        }
        pendingSaveFile = null
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        when (sessionsState) {
            is UiState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = SignalCyan)
                }
            }

            is UiState.Error -> {
                Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = sessionsState.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            is UiState.Success -> {
                val sessions = sessionsState.data
                LaunchedEffect(sessions, selectedSession?.id) {
                    if (selectedSession == null && sessions.isNotEmpty()) {
                        onSelectSession(sessions.first())
                    }
                }

                if (sessions.isEmpty()) {
                    EmptySessionsView(onGoToRecord = onGoToRecord)
                } else {
                    val active = selectedSession ?: sessions.first()
                    val isPlayingThis = playbackState.isPlaying && playbackState.sessionId == active.id
                    val totalDur = (if (playbackState.durationMs > 0 && playbackState.sessionId == active.id) {
                        playbackState.durationMs
                    } else {
                        active.durationMs
                    }).coerceAtLeast(1L)
                    val progress = if (playbackState.sessionId == active.id) {
                        playbackState.positionMs.toFloat() / totalDur.toFloat()
                    } else 0f

                    Column(
                        modifier = Modifier
                            .widthIn(max = 760.dp)
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // 1. Synced Sessions Selector Strip
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "SYNCED STUDIO SESSIONS (${sessions.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudDone,
                                        contentDescription = "Cloud synced",
                                        tint = MeterSafeGreen,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "Cloud Synced",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MeterSafeGreen
                                    )
                                }
                            }

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(sessions, key = { it.id }) { item ->
                                    val isSelected = item.id == active.id
                                    val status = SessionStatus.fromName(item.status)
                                    Surface(
                                        color = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(
                                            width = if (isSelected) 2.dp else 1.dp,
                                            color = if (isSelected) SignalCyan else MaterialTheme.colorScheme.outlineVariant
                                        ),
                                        modifier = Modifier
                                            .width(190.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable { onSelectSession(item) }
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Surface(
                                                    color = when (status) {
                                                        SessionStatus.MASTERED -> MeterSafeGreen.copy(alpha = 0.16f)
                                                        SessionStatus.MIXED -> SignalCyan.copy(alpha = 0.16f)
                                                        SessionStatus.RAW -> AnalogAmber.copy(alpha = 0.16f)
                                                    },
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        text = status.label,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = when (status) {
                                                            SessionStatus.MASTERED -> MeterSafeGreen
                                                            SessionStatus.MIXED -> SignalCyan
                                                            SessionStatus.RAW -> AnalogAmber
                                                        },
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                                Text(
                                                    text = formatDurationMs(item.durationMs),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = item.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${item.beatName} • ${item.beatBpm} BPM",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 2. Active Session Transport & Waveform Scrubber
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = active.title,
                                        onValueChange = { newTitle ->
                                            onUpdateSession { it.copy(title = newTitle.take(100)) }
                                        },
                                        label = { Text("Session Title") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = { onDeleteSession(active) },
                                        modifier = Modifier.size(48.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete session",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }

                                SessionWaveformScrubber(
                                    bars = selectedTelemetry?.waveformBars ?: List(48) { 0.2f },
                                    progressFraction = progress,
                                    onSeekFraction = { frac ->
                                        onSeekPlayback((frac * totalDur).toLong())
                                    }
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Button(
                                            onClick = { onTogglePlayback(active) },
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (isPlayingThis) RecordCoral else SignalCyan,
                                                contentColor = Color.Black
                                            ),
                                            modifier = Modifier
                                                .size(52.dp)
                                                .testTag("play_mix_button"),
                                            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isPlayingThis) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                                contentDescription = if (isPlayingThis) "Pause playback" else "Play mix"
                                            )
                                        }

                                        Column {
                                            Text(
                                                text = if (isPlayingThis) {
                                                    "${formatDurationMs(playbackState.positionMs)} / ${formatDurationMs(totalDur)}"
                                                } else {
                                                    "Length: ${formatDurationMs(totalDur)}"
                                                },
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                            Text(
                                                text = if (hasLocalAudio(active.id)) {
                                                    "Floor: ${active.noiseFloorDb.roundToInt()} dB • Peak: ${active.peakDb.roundToInt()} dB"
                                                } else {
                                                    "Metadata synced (raw stem stored on recording device)"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    // A/B DSP Bypass Chip
                                    FilterChip(
                                        selected = bypassDsp,
                                        onClick = onToggleBypassDsp,
                                        label = { Text(if (bypassDsp) "A: RAW CUT" else "B: MASTERED") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = AnalogAmber.copy(alpha = 0.2f),
                                            selectedLabelColor = AnalogAmber
                                        ),
                                        modifier = Modifier.testTag("ab_bypass_chip")
                                    )
                                }
                            }
                        }

                        // 3. AI Audio Cleanup & Mastering Engineer (Firebase AI Logic)
                        Surface(
                            color = SignalCyan.copy(alpha = 0.08f),
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, SignalCyan.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = "AI audio engineer",
                                            tint = SignalCyan
                                        )
                                        Column {
                                            Text(
                                                text = "AI Noise Cleanup & Mastering",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = SignalCyan
                                            )
                                            Text(
                                                text = "Analyzes vocal floor, crest factor & sets optimal DSP chain",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                Button(
                                    onClick = onRunAiCleanup,
                                    enabled = aiTaskState !is AiTaskState.Analyzing,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SignalCyan,
                                        contentColor = Color.Black
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("ai_clean_master_button")
                                ) {
                                    if (aiTaskState is AiTaskState.Analyzing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            color = Color.Black,
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Analyzing Acoustics & Tuning DSP...")
                                    } else {
                                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            if (active.aiCleanedApplied) "Re-Analyze & Tune with AI" else "Clean & Master with AI"
                                        )
                                    }
                                }

                                when (aiTaskState) {
                                    is AiTaskState.Error -> {
                                        Text(
                                            text = aiTaskState.message,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    is AiTaskState.Ready -> {
                                        Surface(
                                            color = MaterialTheme.colorScheme.surface,
                                            shape = RoundedCornerShape(12.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = "AI Engineer Notes: ${aiTaskState.suggestion.cleanupSummary}",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MeterSafeGreen
                                                )
                                                Text(
                                                    text = aiTaskState.suggestion.mixCritique,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    else -> {
                                        if (!active.aiSummary.isNullOrBlank()) {
                                            Text(
                                                text = active.aiSummary,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 4. Mixing & Mastering Console Rack
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Equalizer,
                                            contentDescription = "Mixing & Mastering rack",
                                            tint = RecordCoral
                                        )
                                        Text(
                                            text = "Mixing & Mastering Suite",
                                            style = MaterialTheme.typography.titleMedium
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = onSaveMix,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("save_mix_button")
                                    ) {
                                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Save Mix")
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                TabRow(
                                    selectedTabIndex = rackTabIndex,
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = SignalCyan,
                                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                                ) {
                                    Tab(
                                        selected = rackTabIndex == 0,
                                        onClick = { rackTabIndex = 0 },
                                        text = { Text("Balance & Sync") }
                                    )
                                    Tab(
                                        selected = rackTabIndex == 1,
                                        onClick = { rackTabIndex = 1 },
                                        text = { Text("Clean & EQ") }
                                    )
                                    Tab(
                                        selected = rackTabIndex == 2,
                                        onClick = { rackTabIndex = 2 },
                                        text = { Text("Master") }
                                    )
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                when (rackTabIndex) {
                                    0 -> {
                                        StudioParameterSlider(
                                            label = "Vocal Level",
                                            valueText = "${"%+.1f".format(active.vocalGainDb)} dB",
                                            value = active.vocalGainDb.toFloat(),
                                            valueRange = -18f..18f,
                                            accentColor = RecordCoral,
                                            onValueChange = { v -> onUpdateSession { it.copy(vocalGainDb = v.toDouble()) } }
                                        )
                                        StudioParameterSlider(
                                            label = "Beat Stem Level",
                                            valueText = "${"%+.1f".format(active.beatGainDb)} dB",
                                            value = active.beatGainDb.toFloat(),
                                            valueRange = -24f..12f,
                                            accentColor = SignalCyan,
                                            onValueChange = { v -> onUpdateSession { it.copy(beatGainDb = v.toDouble()) } }
                                        )
                                        StudioParameterSlider(
                                            label = "Vocal-to-Beat Latency Alignment",
                                            valueText = "${active.latencyOffsetMs} ms",
                                            value = active.latencyOffsetMs.toFloat(),
                                            valueRange = -200f..200f,
                                            accentColor = AnalogAmber,
                                            onValueChange = { v -> onUpdateSession { it.copy(latencyOffsetMs = v.roundToInt().toLong()) } }
                                        )
                                    }

                                    1 -> {
                                        StudioParameterSlider(
                                            label = "Noise Gate Threshold",
                                            valueText = "${active.noiseGateDb.roundToInt()} dBFS",
                                            value = active.noiseGateDb.toFloat(),
                                            valueRange = -75f..-15f,
                                            accentColor = SignalCyan,
                                            onValueChange = { v -> onUpdateSession { it.copy(noiseGateDb = v.toDouble()) } }
                                        )
                                        StudioParameterSlider(
                                            label = "High-Pass Rumble Filter",
                                            valueText = "${active.highPassHz} Hz",
                                            value = active.highPassHz.toFloat(),
                                            valueRange = 20f..250f,
                                            accentColor = SignalCyan,
                                            onValueChange = { v -> onUpdateSession { it.copy(highPassHz = v.roundToInt().toLong()) } }
                                        )
                                        StudioParameterSlider(
                                            label = "EQ Low Warmth (110 Hz)",
                                            valueText = "${"%+.1f".format(active.eqLowDb)} dB",
                                            value = active.eqLowDb.toFloat(),
                                            valueRange = -10f..10f,
                                            accentColor = AnalogAmber,
                                            onValueChange = { v -> onUpdateSession { it.copy(eqLowDb = v.toDouble()) } }
                                        )
                                        StudioParameterSlider(
                                            label = "EQ Vocal Presence (2.5 kHz)",
                                            valueText = "${"%+.1f".format(active.eqMidDb)} dB",
                                            value = active.eqMidDb.toFloat(),
                                            valueRange = -10f..10f,
                                            accentColor = RecordCoral,
                                            onValueChange = { v -> onUpdateSession { it.copy(eqMidDb = v.toDouble()) } }
                                        )
                                        StudioParameterSlider(
                                            label = "EQ Studio Air (8 kHz)",
                                            valueText = "${"%+.1f".format(active.eqHighDb)} dB",
                                            value = active.eqHighDb.toFloat(),
                                            valueRange = -10f..10f,
                                            accentColor = SignalCyan,
                                            onValueChange = { v -> onUpdateSession { it.copy(eqHighDb = v.toDouble()) } }
                                        )
                                    }

                                    else -> {
                                        StudioParameterSlider(
                                            label = "Compressor Threshold",
                                            valueText = "${active.compThresholdDb.roundToInt()} dBFS",
                                            value = active.compThresholdDb.toFloat(),
                                            valueRange = -36f..-4f,
                                            accentColor = RecordCoral,
                                            onValueChange = { v -> onUpdateSession { it.copy(compThresholdDb = v.toDouble()) } }
                                        )
                                        StudioParameterSlider(
                                            label = "Compressor Ratio",
                                            valueText = "${"%.1f".format(active.compRatio)}:1",
                                            value = active.compRatio.toFloat(),
                                            valueRange = 1.0f..8.0f,
                                            accentColor = RecordCoral,
                                            onValueChange = { v -> onUpdateSession { it.copy(compRatio = v.toDouble()) } }
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "Auto-Normalize & -1 dB True-Peak Limiter",
                                                    style = MaterialTheme.typography.titleMedium
                                                )
                                                Text(
                                                    text = "Preserves dynamic range while hitting streaming target",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Switch(
                                                checked = active.autoNormalizeEnabled,
                                                onCheckedChange = { enabled ->
                                                    onUpdateSession { it.copy(autoNormalizeEnabled = enabled) }
                                                }
                                            )
                                        }
                                        if (active.autoNormalizeEnabled) {
                                            Spacer(modifier = Modifier.height(6.dp))
                                            StudioParameterSlider(
                                                label = "Target Integrated Loudness",
                                                valueText = "${active.targetLufs.roundToInt()} LUFS",
                                                value = active.targetLufs.toFloat(),
                                                valueRange = -20f..-8f,
                                                accentColor = MeterSafeGreen,
                                                onValueChange = { v -> onUpdateSession { it.copy(targetLufs = v.toDouble()) } }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 5. High-Quality Full-Length Production Export
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "EXPORT PRODUCTION MASTER & STEMS",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ExportFormat.entries.forEach { fmt ->
                                        OutlinedButton(
                                            onClick = { onExportMaster(fmt) },
                                            enabled = exportTaskState !is ExportTaskState.Rendering && hasLocalAudio(active.id),
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("export_${fmt.name.lowercase()}_button")
                                        ) {
                                            if (exportTaskState is ExportTaskState.Rendering && exportTaskState.format == fmt) {
                                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                                Spacer(modifier = Modifier.width(6.dp))
                                            }
                                            Text(fmt.label)
                                        }
                                    }
                                }

                                when (exportTaskState) {
                                    is ExportTaskState.Error -> {
                                        Text(
                                            text = exportTaskState.message,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    is ExportTaskState.Done -> {
                                        val res = exportTaskState.result
                                        Surface(
                                            color = MeterSafeGreen.copy(alpha = 0.12f),
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(1.dp, MeterSafeGreen.copy(alpha = 0.45f))
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = MeterSafeGreen)
                                                    Text(
                                                        text = "Ready: ${res.file.name} (${res.sizeBytes / 1024} KB)",
                                                        style = MaterialTheme.typography.titleMedium,
                                                        color = MeterSafeGreen
                                                    )
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    Button(
                                                        onClick = {
                                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                                type = res.format.mimeType
                                                                putExtra(Intent.EXTRA_STREAM, res.shareUri)
                                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                            }
                                                            context.startActivity(
                                                                Intent.createChooser(shareIntent, "Share ${res.file.name}")
                                                            )
                                                        },
                                                        modifier = Modifier.height(48.dp)
                                                    ) {
                                                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text("Share")
                                                    }
                                                    OutlinedButton(
                                                        onClick = {
                                                            pendingSaveFile = res.file
                                                            saveToDeviceLauncher.launch(res.file.name)
                                                        },
                                                        modifier = Modifier.height(48.dp)
                                                    ) {
                                                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text("Save File")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    else -> {}
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySessionsView(onGoToRecord: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            color = SignalCyan.copy(alpha = 0.14f),
            shape = CircleShape,
            modifier = Modifier.size(72.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = "No sessions yet",
                    tint = SignalCyan,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "No Freestyle Cuts Yet",
            style = MaterialTheme.typography.headlineSmall
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Hit REC CUT in the Studio tab to capture your first vocal freestyle over a beat, then mix, clean with AI, and export.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onGoToRecord,
            modifier = Modifier.height(48.dp)
        ) {
            Text("Open Studio Capture")
        }
    }
}
