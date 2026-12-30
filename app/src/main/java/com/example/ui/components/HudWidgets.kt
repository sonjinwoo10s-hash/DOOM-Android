package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Bevel-cut (45° chamfered) HoloPanel matching gui/style.py:chamfer and gui/widgets.py:HoloPanel.
 */
@Composable
fun ChamferPanel(
    title: String? = null,
    code: String? = null,
    modifier: Modifier = Modifier,
    cut: Dp = 10.dp,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val pal = LocalDoomPalette.current
    Box(
        modifier = modifier.drawBehind {
            val c = cut.toPx()
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(c, 0f)
                lineTo(w, 0f)
                lineTo(w, h - c)
                lineTo(w - c, h)
                lineTo(0f, h)
                lineTo(0f, c)
                close()
            }
            drawPath(path, color = pal.panel.copy(alpha = 0.94f))
            drawPath(path, color = pal.border, style = Stroke(width = 1.dp.toPx()))
            // Corner accent ticks
            drawLine(pal.pri.copy(alpha = 0.7f), Offset(c, 0f), Offset(c + 24.dp.toPx(), 0f), 2.dp.toPx())
            drawLine(pal.pri.copy(alpha = 0.4f), Offset(w - c - 18.dp.toPx(), h), Offset(w - c, h), 1.5.dp.toPx())
        }
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            if (title != null || code != null || headerAction != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(pal.pri)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        if (title != null) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = pal.white,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!code.isNullOrBlank()) {
                            Text(
                                text = code,
                                style = MaterialTheme.typography.labelSmall,
                                color = pal.pri
                            )
                        }
                        if (headerAction != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            headerAction()
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(pal.borderB, pal.border.copy(alpha = 0.25f))
                            )
                        )
                )
                Spacer(modifier = Modifier.height(10.dp))
            }
            content()
        }
    }
}

@Composable
fun ArcLogo(modifier: Modifier = Modifier, size: Dp = 32.dp) {
    val pal = LocalDoomPalette.current
    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val r = this.size.minDimension * 0.44f
        drawCircle(color = pal.priGhost, radius = r)
        drawCircle(color = pal.pri, radius = r, style = Stroke(width = 1.6.dp.toPx()))
        drawCircle(color = pal.acc2.copy(alpha = 0.7f), radius = r * 0.70f, style = Stroke(width = 1.dp.toPx()))
        for (i in 0 until 6) {
            val angle = (i * 60.0 - 30.0) * PI / 180.0
            val p1 = Offset(cx + (r * 0.28f * cos(angle)).toFloat(), cy + (r * 0.28f * sin(angle)).toFloat())
            val p2 = Offset(cx + (r * 0.68f * cos(angle)).toFloat(), cy + (r * 0.68f * sin(angle)).toFloat())
            drawLine(pal.priDim, p1, p2, strokeWidth = 1.1.dp.toPx())
        }
        drawCircle(color = pal.white, radius = r * 0.20f)
    }
}

enum class AssistantMode(val label: String) {
    READY("READY"),
    LISTENING("LISTENING"),
    THINKING("THINKING"),
    SPEAKING("SPEAKING"),
    MUTED("MUTED"),
    FAULT("FAULT")
}

@Composable
fun stateAccentColor(mode: AssistantMode): Color {
    val pal = LocalDoomPalette.current
    return when (mode) {
        AssistantMode.READY -> pal.pri
        AssistantMode.LISTENING -> pal.green
        AssistantMode.THINKING -> pal.acc2
        AssistantMode.SPEAKING -> pal.acc
        AssistantMode.MUTED -> pal.muted
        AssistantMode.FAULT -> pal.red
    }
}

@Composable
fun StateChip(mode: AssistantMode, modifier: Modifier = Modifier) {
    val targetColor = stateAccentColor(mode)
    val accent by animateColorAsState(targetColor, animationSpec = tween(220), label = "stateChipColor")
    val pal = LocalDoomPalette.current
    Row(
        modifier = modifier
            .background(accent.copy(alpha = 0.14f), shape = MaterialTheme.shapes.small)
            .border(1.dp, accent.copy(alpha = 0.65f), shape = MaterialTheme.shapes.small)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accent)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = mode.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (mode == AssistantMode.READY) pal.pri else accent,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun RingGauge(
    label: String,
    percent: Float,
    valueText: String,
    accent: Color? = null,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val ringColor = accent ?: if (percent > 85f) pal.red else if (percent > 68f) pal.acc2 else pal.pri
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(96.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 7.dp.toPx()
                val pad = stroke / 2f + 4.dp.toPx()
                val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                drawArc(
                    color = pal.barBg,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Butt)
                )
                val sweep = (percent.coerceIn(0f, 100f) / 100f) * 270f
                if (sweep > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = 135f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
                // Subtle inner brass hairline
                drawArc(
                    color = pal.acc2.copy(alpha = 0.25f),
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(pad + stroke * 1.25f, pad + stroke * 1.25f),
                    size = Size(arcSize.width - stroke * 2.5f, arcSize.height - stroke * 2.5f),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = valueText,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = pal.white
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
            }
        }
    }
}

@Composable
fun NetSparkline(
    samples: List<Float>,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .background(pal.dark)
            .border(1.dp, pal.border)
    ) {
        if (samples.size < 2) return@Canvas
        val maxVal = (samples.maxOrNull() ?: 0f).coerceAtLeast(0.25f)
        val stepX = size.width / (samples.size - 1).coerceAtLeast(1)

        // Horizontal guide lines
        for (i in 1..2) {
            val y = size.height * i / 3f
            drawLine(pal.border.copy(alpha = 0.55f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }

        val linePath = Path()
        val fillPath = Path()
        samples.forEachIndexed { idx, value ->
            val x = idx * stepX
            val normalized = (value / maxVal).coerceIn(0f, 1f)
            val y = size.height - normalized * (size.height - 8.dp.toPx()) - 4.dp.toPx()
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, size.height)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(size.width, size.height)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                listOf(pal.pri.copy(alpha = 0.30f), Color.Transparent)
            )
        )
        drawPath(
            path = linePath,
            color = pal.pri,
            style = Stroke(width = 1.6.dp.toPx())
        )
    }
}

@Composable
fun DataRow(
    label: String,
    value: String,
    valueColor: Color? = null,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = pal.textDim
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = valueColor ?: pal.white,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun HudWaveform(
    amplitude: Float,
    mode: AssistantMode,
    modifier: Modifier = Modifier,
    phase: Float = 0f
) {
    val accent = stateAccentColor(mode)
    val pal = LocalDoomPalette.current
    Canvas(modifier = modifier.height(34.dp)) {
        val count = 28
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val centerY = size.height / 2f
        val base = when (mode) {
            AssistantMode.SPEAKING -> amplitude.coerceAtLeast(0.28f)
            AssistantMode.LISTENING -> amplitude.coerceAtLeast(0.22f)
            AssistantMode.THINKING -> 0.34f
            AssistantMode.MUTED -> 0.05f
            AssistantMode.FAULT -> 0.14f
            AssistantMode.READY -> 0.12f
        }
        for (i in 0 until count) {
            val env = 1f - kotlin.math.abs((i - count / 2f) / (count / 2f))
            val wave = kotlin.math.abs(sin(phase * 6.2f + i * 0.55f))
            val h = (4.dp.toPx() + (size.height - 6.dp.toPx()) * base * (0.3f + 0.7f * wave) * (0.35f + 0.65f * env))
                .coerceAtMost(size.height)
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = if (mode == AssistantMode.MUTED) pal.muted.copy(alpha = 0.45f) else accent.copy(alpha = 0.45f + 0.5f * env),
                topLeft = Offset(x, centerY - h / 2f),
                size = Size(barWidth, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
