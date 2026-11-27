package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AudioMeterState
import com.example.model.BuiltInBeat
import com.example.ui.theme.AnalogAmber
import com.example.ui.theme.MeterClipRed
import com.example.ui.theme.MeterSafeGreen
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.SignalCyan
import kotlin.math.roundToInt

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val tenths = (ms % 1000L) / 100L
    return "%02d:%02d.%d".format(mins, secs, tenths)
}

@Composable
fun DualChannelMeterPanel(
    meterState: AudioMeterState,
    modifier: Modifier = Modifier
) {
    val vocalNorm = ((meterState.vocalRmsDb + 60f) / 60f).coerceIn(0f, 1f)
    val beatNorm = ((meterState.beatRmsDb + 60f) / 60f).coerceIn(0f, 1f)
    val surfaceColor = MaterialTheme.colorScheme.surfaceVariant

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = "Signal telemetry",
                        tint = if (meterState.isRecording) RecordCoral else SignalCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = when {
                            meterState.isRecording && meterState.isPaused -> "PAUSED (SAVED TO DISK)"
                            meterState.isRecording -> "LIVE DUAL-STEM CAPTURE"
                            meterState.isAuditioningBeat -> "BEAT AUDITIONING"
                            else -> "44.1 KHZ STUDIO READY"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (meterState.isRecording) RecordCoral else SignalCyan
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (meterState.isClipping) {
                        Surface(
                            color = MeterClipRed.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "CLIP",
                                style = MaterialTheme.typography.labelSmall,
                                color = MeterClipRed,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = formatDurationMs(meterState.elapsedMs),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Live 40-bar waveform Canvas
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp)
            ) {
                val bars = meterState.recentWaveform
                val count = bars.size.coerceAtLeast(1)
                val gap = 4.dp.toPx()
                val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
                val midY = size.height / 2f

                // Center baseline
                drawLine(
                    color = surfaceColor,
                    start = Offset(0f, midY),
                    end = Offset(size.width, midY),
                    strokeWidth = 1.dp.toPx()
                )

                for (i in bars.indices) {
                    val amp = bars[i].coerceIn(0.04f, 1f)
                    val h = (amp * size.height * 0.9f).coerceAtLeast(4.dp.toPx())
                    val x = i * (barW + gap)
                    val y = midY - h / 2f
                    val color = when {
                        amp > 0.9f -> MeterClipRed
                        amp > 0.65f -> AnalogAmber
                        meterState.isRecording -> RecordCoral
                        else -> SignalCyan
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, y),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            }

            // Dual Channel VU Bars (Vocal Mic + Beat Bus)
            ChannelMeterRow(
                label = "MIC",
                dbValue = meterState.vocalRmsDb,
                normalized = vocalNorm,
                accentColor = RecordCoral
            )
            ChannelMeterRow(
                label = "BEAT",
                dbValue = meterState.beatRmsDb,
                normalized = beatNorm,
                accentColor = SignalCyan
            )
        }
    }
}

@Composable
private fun ChannelMeterRow(
    label: String,
    dbValue: Float,
    normalized: Float,
    accentColor: Color
) {
    val trackBg = MaterialTheme.colorScheme.surfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(36.dp)
        )
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
        ) {
            drawRoundRect(
                color = trackBg,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
            )
            val fillW = (size.width * normalized).coerceIn(0f, size.width)
            if (fillW > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(MeterSafeGreen, accentColor, MeterClipRed)
                    ),
                    topLeft = Offset.Zero,
                    size = Size(fillW, size.height),
                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                )
            }
        }
        Text(
            text = "${dbValue.roundToInt()} dB",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(48.dp)
        )
    }
}

@Composable
fun SessionWaveformScrubber(
    bars: List<Float>,
    progressFraction: Float,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColor = RecordCoral
    val playedColor = SignalCyan
    val unplayedColor = MaterialTheme.colorScheme.surfaceVariant

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeekFraction(frac)
                }
            }
    ) {
        val safeBars = if (bars.isEmpty()) List(48) { 0.15f } else bars
        val count = safeBars.size
        val gap = 3.dp.toPx()
        val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val midY = size.height / 2f
        val clampedProgress = progressFraction.coerceIn(0f, 1f)

        for (i in safeBars.indices) {
            val barFrac = i.toFloat() / count.toFloat()
            val amp = safeBars[i].coerceIn(0.06f, 1f)
            val h = (amp * size.height * 0.88f).coerceAtLeast(5.dp.toPx())
            val x = i * (barW + gap)
            val y = midY - h / 2f
            val color = if (barFrac <= clampedProgress) playedColor else unplayedColor
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }

        val playheadX = (clampedProgress * size.width).coerceIn(0f, size.width)
        drawLine(
            color = activeColor,
            start = Offset(playheadX, 0f),
            end = Offset(playheadX, size.height),
            strokeWidth = 2.5.dp.toPx()
        )
    }
}

@Composable
fun StudioParameterSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    accentColor: Color = SignalCyan,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Surface(
                color = accentColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        )
    }
}

@Composable
fun BeatCardItem(
    beat: BuiltInBeat,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (selected) RecordCoral else MaterialTheme.colorScheme.outlineVariant
    Surface(
        color = if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .width(156.dp)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(16.dp)
            )
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onSelect)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(78.dp)
                    .clip(RoundedCornerShape(10.dp))
            ) {
                Image(
                    painter = painterResource(id = beat.coverResId),
                    contentDescription = "${beat.title} cover art",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                ) {
                    Text(
                        text = "${beat.bpm} BPM",
                        style = MaterialTheme.typography.labelSmall,
                        color = SignalCyan,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = beat.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${beat.genre} • ${beat.keySignature}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
