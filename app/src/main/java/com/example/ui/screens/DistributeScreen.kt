package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DistributionLiaison
import com.example.model.DistributionRelease
import com.example.model.ExportFormat
import com.example.model.FreestyleSession
import com.example.model.StreamingAndDistributionLiaisons
import com.example.ui.theme.AnalogAmber
import com.example.ui.theme.MeterSafeGreen
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.SignalCyan
import com.example.viewmodel.AiTaskState
import com.example.viewmodel.ExportTaskState
import com.example.viewmodel.UiState

@Composable
fun DistributeScreen(
    sessionsState: UiState<List<FreestyleSession>>,
    releasesState: UiState<List<DistributionRelease>>,
    selectedSession: FreestyleSession?,
    defaultArtistName: String,
    aiTaskState: AiTaskState,
    exportTaskState: ExportTaskState,
    onSelectSession: (FreestyleSession) -> Unit,
    onExportAndShare: (ExportFormat) -> Unit,
    onSaveReleaseDraft: (
        session: FreestyleSession,
        trackTitle: String,
        artistName: String,
        genre: String,
        moodTags: String,
        bioPitch: String,
        targetPlatform: String,
        masteredFormat: ExportFormat
    ) -> Unit,
    onNotifyMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val sessions = (sessionsState as? UiState.Success)?.data ?: emptyList()
    val activeSession = selectedSession ?: sessions.firstOrNull()
    val releases = (releasesState as? UiState.Success)?.data ?: emptyList()

    var trackTitle by remember(activeSession?.id) {
        mutableStateOf(activeSession?.title ?: "Midnight Freestyle")
    }
    var artistName by remember(defaultArtistName) { mutableStateOf(defaultArtistName) }
    var genre by remember { mutableStateOf("Hip-Hop / Rap") }
    var moodTags by remember { mutableStateOf("freestyle, raw, studio-cut") }
    var bioPitch by remember { mutableStateOf("One-take mobile studio cut mixed & mastered in FlowCut at -14 LUFS.") }
    var selectedLiaison by remember { mutableStateOf(StreamingAndDistributionLiaisons.first()) }
    var coverUri by remember { mutableStateOf<Uri?>(null) }

    val coverPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) coverUri = uri
    }

    LaunchedEffect(aiTaskState) {
        if (aiTaskState is AiTaskState.Ready) {
            trackTitle = aiTaskState.suggestion.suggestedTrackTitle
            genre = aiTaskState.suggestion.suggestedGenre
            moodTags = aiTaskState.suggestion.suggestedMoodTags
            bioPitch = aiTaskState.suggestion.suggestedBioPitch
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Cover Art Preview (Zero-permission Photo Picker)
                    val bitmap = remember(coverUri) {
                        coverUri?.let { uri ->
                            try {
                                context.contentResolver.openInputStream(uri)?.use { stream ->
                                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                                }
                            } catch (_: Exception) {
                                null
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(86.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .border(1.dp, SignalCyan.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .clickable {
                                coverPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }
                    ) {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = "Selected release cover art",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Image(
                                painter = painterResource(id = R.drawable.img_beat_cover_1),
                                contentDescription = "Default studio cover art",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Artist Release & Distribution Hub",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Prepare streaming metadata, verify loudness, and ship to free platforms & mainstream distributors.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                coverPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier.height(40.dp)
                        ) {
                            Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Choose Cover Art")
                        }
                    }
                }
            }

            if (activeSession == null) {
                Surface(
                    color = AnalogAmber.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Record a freestyle cut in the Studio tab first to unlock release mastering & distribution.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = AnalogAmber,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                // Readiness Spec Checklist
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "DISTRIBUTION AUDIO COMPLIANCE CHECK",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ComplianceRow(
                            ok = true,
                            label = "Source Cut: ${activeSession.title} (${activeSession.sampleRate} Hz)"
                        )
                        ComplianceRow(
                            ok = activeSession.autoNormalizeEnabled,
                            label = if (activeSession.autoNormalizeEnabled) {
                                "Loudness Normalized to ${activeSession.targetLufs.toInt()} LUFS (-1 dBTP ceiling)"
                            } else {
                                "Auto-Normalize disabled (enable in Master rack for -14 LUFS DSP compliance)"
                            }
                        )
                        ComplianceRow(
                            ok = activeSession.aiCleanedApplied,
                            label = if (activeSession.aiCleanedApplied) {
                                "AI Noise Cleanup & Mastering Chain Applied"
                            } else {
                                "Tip: Run AI Clean & Master in Mix tab for optimal vocal clarity"
                            }
                        )
                    }
                }

                // Release Metadata Form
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
                            text = "RELEASE METADATA",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = trackTitle,
                            onValueChange = { trackTitle = it.take(100) },
                            label = { Text("Track Title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = artistName,
                                onValueChange = { artistName = it.take(80) },
                                label = { Text("Artist Name") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = genre,
                                onValueChange = { genre = it.take(40) },
                                label = { Text("Genre") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = moodTags,
                            onValueChange = { moodTags = it.take(200) },
                            label = { Text("Mood & Discovery Tags") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = bioPitch,
                            onValueChange = { bioPitch = it.take(500) },
                            label = { Text("Playlist Pitch / Release Description") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    onSaveReleaseDraft(
                                        activeSession,
                                        trackTitle,
                                        artistName,
                                        genre,
                                        moodTags,
                                        bioPitch,
                                        selectedLiaison.name,
                                        ExportFormat.WAV_24
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("save_release_draft_button")
                            ) {
                                Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save Release Prep")
                            }

                            OutlinedButton(
                                onClick = { onExportAndShare(ExportFormat.M4A_256) },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("export_social_m4a_button")
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Render M4A")
                            }
                        }

                        if (exportTaskState is ExportTaskState.Done) {
                            val res = exportTaskState.result
                            OutlinedButton(
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = res.format.mimeType
                                        putExtra(Intent.EXTRA_STREAM, res.shareUri)
                                        putExtra(Intent.EXTRA_TEXT, "$trackTitle - $artistName ($moodTags)\n$bioPitch")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Release"))
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Share Rendered ${res.file.name} to Socials / Apps")
                            }
                        }
                    }
                }
            }

            // Free Streaming & Distribution Liaisons
            Text(
                text = "FREE STREAMING & DISTRIBUTION LIAISONS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            StreamingAndDistributionLiaisons.forEach { liaison ->
                LiaisonCard(
                    liaison = liaison,
                    selected = selectedLiaison.id == liaison.id,
                    onSelectAndOpen = {
                        selectedLiaison = liaison
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val copyPayload = "$trackTitle — $artistName\nGenre: $genre | Tags: $moodTags\n\n$bioPitch"
                        clipboard.setPrimaryClip(ClipData.newPlainText("FlowCut Release Kit", copyPayload))
                        onNotifyMessage("Copied release pitch & tags. Opening ${liaison.name}...")
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(liaison.uploadUrl))
                        context.startActivity(intent)
                    }
                )
            }

            if (releases.isNotEmpty()) {
                Text(
                    text = "SYNCED RELEASE PIPELINE (${releases.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                releases.forEach { rel ->
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = rel.trackTitle, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${rel.artistName} • ${rel.targetPlatform} • ${rel.masteredFormat}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                color = SignalCyan.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = rel.status,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SignalCyan,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComplianceRow(ok: Boolean, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = if (ok) MeterSafeGreen else AnalogAmber,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (ok) MaterialTheme.colorScheme.onSurface else AnalogAmber
        )
    }
}

@Composable
private fun LiaisonCard(
    liaison: DistributionLiaison,
    selected: Boolean,
    onSelectAndOpen: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) RecordCoral else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = liaison.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = liaison.category,
                        style = MaterialTheme.typography.labelSmall,
                        color = SignalCyan
                    )
                }
                Surface(
                    color = MeterSafeGreen.copy(alpha = 0.15f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = liaison.costLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MeterSafeGreen,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                text = liaison.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = liaison.audioSpecNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = AnalogAmber
                )
                Button(
                    onClick = onSelectAndOpen,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RecordCoral,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Copy Kit & Upload")
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Open ${liaison.name}",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
