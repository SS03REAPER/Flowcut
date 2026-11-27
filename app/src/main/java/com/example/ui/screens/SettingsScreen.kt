package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.StudioPreferences
import com.example.model.BufferPerformanceMode
import com.example.model.StudioProfile
import com.example.ui.components.StudioParameterSlider
import com.example.ui.theme.MeterSafeGreen
import com.example.ui.theme.SignalCyan
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    userEmail: String?,
    profile: StudioProfile?,
    preferences: StudioPreferences,
    onSaveProfile: (String, BufferPerformanceMode, Double) -> Unit,
    onToggleHardwareProcessing: (Boolean, Boolean) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    var artistAlias by remember(profile?.artistAlias) {
        mutableStateOf(profile?.artistAlias ?: "Studio Artist")
    }
    var bufferMode by remember(preferences.bufferMode) {
        mutableStateOf(preferences.bufferMode)
    }
    var defaultLufs by remember(profile?.defaultTargetLufs) {
        mutableDoubleStateOf(profile?.defaultTargetLufs ?: preferences.defaultTargetLufs)
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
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
                        text = "CREATOR STUDIO PROFILE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = artistAlias,
                        onValueChange = { artistAlias = it.take(60) },
                        label = { Text("Artist Alias") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!userEmail.isNullOrBlank()) {
                        Text(
                            text = "Cloud Sync Account: $userEmail",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MeterSafeGreen
                        )
                    }
                }
            }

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
                        text = "LOW-LATENCY & LOW-CPU AUDIO ENGINE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BufferPerformanceMode.entries.forEach { mode ->
                            FilterChip(
                                selected = bufferMode == mode,
                                onClick = { bufferMode = mode },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    Text(
                        text = bufferMode.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    StudioParameterSlider(
                        label = "Default Master Target Loudness",
                        valueText = "${defaultLufs.roundToInt()} LUFS",
                        value = defaultLufs.toFloat(),
                        valueRange = -20f..-8f,
                        accentColor = SignalCyan,
                        onValueChange = { defaultLufs = it.toDouble() }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hardware Acoustic Echo Canceler", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Prevents beat speaker bleed when recording without headphones",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.hardwareAecEnabled,
                            onCheckedChange = { aec ->
                                onToggleHardwareProcessing(preferences.hardwareNsEnabled, aec)
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hardware Mic Noise Suppressor", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Pre-filters steady fan/room hum at the HAL layer",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.hardwareNsEnabled,
                            onCheckedChange = { ns ->
                                onToggleHardwareProcessing(ns, preferences.hardwareAecEnabled)
                            }
                        )
                    }

                    Button(
                        onClick = { onSaveProfile(artistAlias, bufferMode, defaultLufs) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("save_settings_button")
                    ) {
                        Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Save & Sync Preferences")
                    }
                }
            }

            OutlinedButton(
                onClick = onSignOut,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("sign_out_button")
            ) {
                Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Sign Out")
            }
        }
    }
}
