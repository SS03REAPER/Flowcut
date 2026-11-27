package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.StudioPreferences
import com.example.model.AudioMeterState
import com.example.model.BufferPerformanceMode
import com.example.model.BuiltInBeat
import com.example.model.CaptureRoutingMode
import com.example.model.DefaultStudioBeats
import com.example.model.RecoveredRecording
import com.example.ui.components.BeatCardItem
import com.example.ui.components.DualChannelMeterPanel
import com.example.ui.components.formatDurationMs
import com.example.ui.theme.AnalogAmber
import com.example.ui.theme.MeterSafeGreen
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.SignalCyan

@Composable
fun StudioCaptureScreen(
    preferences: StudioPreferences,
    activeBeat: BuiltInBeat,
    meterState: AudioMeterState,
    recoveredRecordings: List<RecoveredRecording>,
    isImportingBeat: Boolean,
    onSelectBeat: (String) -> Unit,
    onToggleAudition: () -> Unit,
    onImportBeatUri: (Uri, String) -> Unit,
    onSetRoutingMode: (CaptureRoutingMode) -> Unit,
    onSetBufferMode: (BufferPerformanceMode) -> Unit,
    onToggleHardwareProcessing: (Boolean, Boolean) -> Unit,
    onStartRecording: (Int, android.content.Intent?) -> Unit,
    onTogglePauseRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onRecoverRecording: (RecoveredRecording) -> Unit,
    onDiscardRecovered: (RecoveredRecording) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pendingCaptureAfterPermission by remember { mutableStateOf(false) }
    var permissionDeniedWarning by remember { mutableStateOf(false) }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            onStartRecording(result.resultCode, result.data)
        } else {
            // Fall back cleanly to Mic-Only or Dual-Stem if user cancels screen/audio capture prompt
            onStartRecording(0, null)
        }
    }

    val launchCaptureWithProjectionIfNeeded = {
        if (preferences.routingMode == CaptureRoutingMode.EXTERNAL_PLAYBACK_CAPTURE &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        ) {
            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
        } else {
            onStartRecording(0, null)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            permissionDeniedWarning = false
            if (pendingCaptureAfterPermission) {
                pendingCaptureAfterPermission = false
                launchCaptureWithProjectionIfNeeded()
            }
        } else {
            pendingCaptureAfterPermission = false
            permissionDeniedWarning = true
        }
    }

    val openBeatLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = resolveDisplayName(context, uri) ?: "Custom Beat"
            onImportBeatUri(uri, name)
        }
    }

    val availableBeats = remember(preferences) {
        if (!preferences.importedBeatPath.isNullOrBlank()) {
            listOf(
                BuiltInBeat(
                    id = "beat_imported",
                    title = preferences.importedBeatName ?: "Imported Beat",
                    bpm = preferences.importedBeatBpm,
                    genre = "Custom Audio",
                    keySignature = "Imported",
                    patternId = 0,
                    coverResId = R.drawable.img_beat_cover_1,
                    isImported = true,
                    importedPcmPath = preferences.importedBeatPath
                )
            ) + DefaultStudioBeats
        } else {
            DefaultStudioBeats
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Crash-Recovery Rescue Banner (if OS killed a previous take)
            if (recoveredRecordings.isNotEmpty()) {
                val rec = recoveredRecordings.first()
                Surface(
                    color = AnalogAmber.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, AnalogAmber.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Restore,
                                contentDescription = "Recovered recording",
                                tint = AnalogAmber
                            )
                            Text(
                                text = "Crash-Safe Audio Rescued",
                                style = MaterialTheme.typography.titleMedium,
                                color = AnalogAmber
                            )
                        }
                        Text(
                            text = "Found uninterrupted PCM cut (${formatDurationMs(rec.durationMs)}) over ${rec.beatName}. Recover it into your Mixing Suite?",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onRecoverRecording(rec) },
                                colors = ButtonDefaults.buttonColors(containerColor = AnalogAmber, contentColor = Color.Black),
                                modifier = Modifier.testTag("recover_session_button")
                            ) {
                                Text("Recover Cut")
                            }
                            TextButton(onClick = { onDiscardRecovered(rec) }) {
                                Text("Discard", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            // 2. Live Dual-Channel Studio Telemetry & Waveform
            DualChannelMeterPanel(meterState = meterState)

            // 3. Primary Tactile Studio Transport
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (permissionDeniedWarning) {
                        Text(
                            text = "Microphone permission is required to capture your freestyle vocals.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Audition Beat Button
                        OutlinedButton(
                            onClick = onToggleAudition,
                            enabled = !meterState.isRecording,
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("audition_beat_button"),
                            border = BorderStroke(
                                1.dp,
                                if (meterState.isAuditioningBeat) SignalCyan else MaterialTheme.colorScheme.outline
                            )
                        ) {
                            Icon(
                                imageVector = if (meterState.isAuditioningBeat) Icons.Rounded.Stop else Icons.Rounded.VolumeUp,
                                contentDescription = "Audition beat",
                                tint = if (meterState.isAuditioningBeat) SignalCyan else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (meterState.isAuditioningBeat) "Stop Beat" else "Audition")
                        }

                        // Giant Record / Pause Button
                        if (!meterState.isRecording) {
                            Button(
                                onClick = {
                                    val hasMic = ContextCompat.checkSelfPermission(
                                        context, Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (hasMic) {
                                        launchCaptureWithProjectionIfNeeded()
                                    } else {
                                        pendingCaptureAfterPermission = true
                                        val reqs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            arrayOf(Manifest.permission.RECORD_AUDIO)
                                        }
                                        permissionLauncher.launch(reqs)
                                    }
                                },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = RecordCoral,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                                modifier = Modifier
                                    .height(64.dp)
                                    .testTag("record_freestyle_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FiberManualRecord,
                                    contentDescription = "Start freestyle recording",
                                    modifier = Modifier.size(26.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "REC CUT",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(
                                    onClick = onTogglePauseRecording,
                                    modifier = Modifier
                                        .height(60.dp)
                                        .testTag("pause_recording_button")
                                ) {
                                    Icon(
                                        imageVector = if (meterState.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                        contentDescription = if (meterState.isPaused) "Resume recording" else "Pause recording"
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (meterState.isPaused) "Resume" else "Pause")
                                }
                                Button(
                                    onClick = onStopRecording,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier
                                        .height(60.dp)
                                        .testTag("stop_recording_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Stop,
                                        contentDescription = "Stop and save recording"
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Stop & Save")
                                }
                            }
                        }
                    }

                    // Active Crash-Safe & Low-Latency Status Strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Crash-safe disk buffer active",
                            tint = MeterSafeGreen,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Crash-safe PCM streaming • ${preferences.bufferMode.label} • ${activeBeat.title}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 4. Signal Routing & Engine Performance Quick Strip
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "SIGNAL ROUTING",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CaptureRoutingMode.entries.forEach { mode ->
                        val selected = preferences.routingMode == mode
                        FilterChip(
                            selected = selected,
                            onClick = { if (!meterState.isRecording) onSetRoutingMode(mode) },
                            label = { Text(mode.label) },
                            leadingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = SignalCyan.copy(alpha = 0.16f),
                                selectedLabelColor = SignalCyan,
                                selectedLeadingIconColor = SignalCyan
                            )
                        )
                    }
                }
                Text(
                    text = preferences.routingMode.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 5. Beat Deck (Built-In Synth Beats + Zero-Permission Local Audio Import)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "STUDIO BEAT DECK",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Select a groove or import your own beat",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    OutlinedButton(
                        onClick = { openBeatLauncher.launch(arrayOf("audio/*")) },
                        enabled = !isImportingBeat && !meterState.isRecording,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("import_beat_button")
                    ) {
                        if (isImportingBeat) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Decoding...")
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AudioFile,
                                contentDescription = "Import beat file",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Import Beat")
                        }
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(availableBeats, key = { it.id }) { beat ->
                        BeatCardItem(
                            beat = beat,
                            selected = activeBeat.id == beat.id,
                            onSelect = { if (!meterState.isRecording) onSelectBeat(beat.id) }
                        )
                    }
                }
            }

            // 6. Low-CPU & Hardware Cleanup Quick Pills
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = "Low latency audio toggles",
                            tint = AnalogAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "LIVE ENGINE OPTIMIZATION",
                            style = MaterialTheme.typography.labelSmall,
                            color = AnalogAmber
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = preferences.bufferMode == BufferPerformanceMode.ECO_LOW_CPU,
                            onClick = {
                                val next = if (preferences.bufferMode == BufferPerformanceMode.LOW_LATENCY) {
                                    BufferPerformanceMode.ECO_LOW_CPU
                                } else {
                                    BufferPerformanceMode.LOW_LATENCY
                                }
                                onSetBufferMode(next)
                            },
                            label = {
                                Text(
                                    if (preferences.bufferMode == BufferPerformanceMode.ECO_LOW_CPU) {
                                        "Eco Low-CPU Buffer: ON"
                                    } else {
                                        "Ultra Low Latency: ON"
                                    }
                                )
                            }
                        )
                        FilterChip(
                            selected = preferences.hardwareAecEnabled,
                            onClick = {
                                onToggleHardwareProcessing(
                                    preferences.hardwareNsEnabled,
                                    !preferences.hardwareAecEnabled
                                )
                            },
                            label = { Text("Speaker Echo Cancel") }
                        )
                        FilterChip(
                            selected = preferences.hardwareNsEnabled,
                            onClick = {
                                onToggleHardwareProcessing(
                                    !preferences.hardwareNsEnabled,
                                    preferences.hardwareAecEnabled
                                )
                            },
                            label = { Text("Mic Noise Suppress") }
                        )
                    }
                }
            }
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else null
        }
    } catch (_: Exception) {
        uri.lastPathSegment
    }
}
