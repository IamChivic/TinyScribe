package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun formatDurationTimer(ms: Long, showTenths: Boolean = false): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return when {
        hours > 0 -> "%d:%02d:%02d".format(hours, mins, secs)
        showTenths -> "%02d:%02d.%d".format(mins, secs, (safe % 1000L) / 100L)
        else -> "%02d:%02d".format(mins, secs)
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val mb = bytes / (1024.0 * 1024.0)
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> "%.2f GB".format(gb)
        mb >= 1.0 -> "%.1f MB".format(mb)
        else -> "${bytes / 1024} KB"
    }
}

fun formatShortDate(millis: Long): String {
    return SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(millis))
}

@Composable
fun OfflineStatusPill(
    label: String,
    isLiveActive: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.tertiary,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = if (isLiveActive) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f)
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (isLiveActive) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(MaterialTheme.colorScheme.secondary, CircleShape)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (isLiveActive) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onTertiaryContainer
                },
                maxLines = 1,
            )
        }
    }
}

@Composable
fun WaveformVisualizer(
    amplitudes: List<Float>,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    isActive: Boolean = true,
    progressFraction: Float? = null,
    modifier: Modifier = Modifier
        .fillMaxWidth()
        .height(84.dp),
) {
    Canvas(modifier = modifier) {
        val barCount = maxOf(amplitudes.size, 32)
        val gap = 4.dp.toPx()
        val totalGap = gap * (barCount - 1)
        val barWidth = ((size.width - totalGap) / barCount).coerceAtLeast(2.dp.toPx())
        val centerY = size.height / 2f
        val maxBarHeight = size.height * 0.9f

        for (i in 0 until barCount) {
            val rawAmp = amplitudes.getOrNull(
                ((i.toFloat() / barCount) * amplitudes.size).toInt().coerceIn(0, maxOf(0, amplitudes.lastIndex))
            ) ?: 0.08f
            val amp = rawAmp.coerceIn(0.06f, 1f)
            val barHeight = (amp * maxBarHeight).coerceAtLeast(6.dp.toPx())
            val x = i * (barWidth + gap)
            val y = centerY - barHeight / 2f
            val barColor = when {
                progressFraction != null -> {
                    val frac = i.toFloat() / barCount.toFloat()
                    if (frac <= progressFraction) activeColor else inactiveColor
                }
                isActive -> activeColor.copy(alpha = (0.35f + amp * 0.65f).coerceIn(0.35f, 1f))
                else -> inactiveColor
            }
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

@Composable
fun TinyScribeBrandMark(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.size(38.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(3.dp).height(10.dp).background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f), RoundedCornerShape(2.dp)))
                Box(Modifier.width(3.dp).height(18.dp).background(MaterialTheme.colorScheme.secondary, RoundedCornerShape(2.dp)))
                Box(Modifier.width(3.dp).height(22.dp).background(MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(2.dp)))
                Box(Modifier.width(3.dp).height(14.dp).background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f), RoundedCornerShape(2.dp)))
                Box(Modifier.width(3.dp).height(8.dp).background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.65f), RoundedCornerShape(2.dp)))
            }
        }
    }
}
