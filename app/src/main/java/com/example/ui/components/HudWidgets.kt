package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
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
 * Upgraded luxury obsidian-glass beveled panel preserving full compatibility with existing
 * `ChamferPanel` callers while adding realistic layered shadows, top-edge metallic specular
 * sheen, refined corner chamfers, and controlled electric-cyan edge ticks.
 */
@Composable
fun ChamferPanel(
    title: String? = null,
    code: String? = null,
    modifier: Modifier = Modifier,
    cut: Dp = 12.dp,
    accent: Color? = null,
    headerIcon: ImageVector? = null,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val pal = LocalDoomPalette.current
    val edge = accent ?: pal.pri
    val shape = RoundedCornerShape(topStart = cut, topEnd = 14.dp, bottomEnd = cut, bottomStart = 14.dp)

    Box(
        modifier = modifier
            .shadow(
                elevation = 8.dp,
                shape = shape,
                ambientColor = pal.shadowColor,
                spotColor = edge.copy(alpha = 0.16f)
            )
            .drawBehind {
                val c = cut.toPx()
                val w = size.width
                val h = size.height
                val path = Path().apply {
                    moveTo(c, 0f)
                    lineTo(w - 2f, 0f)
                    lineTo(w, 2f)
                    lineTo(w, h - c)
                    lineTo(w - c, h)
                    lineTo(2f, h)
                    lineTo(0f, h - 2f)
                    lineTo(0f, c)
                    close()
                }
                // Subtle outer obsidian drop depth
                drawPath(path, color = pal.obsidianVoid.copy(alpha = 0.98f))
                // Metallic vertical surface fill
                drawPath(
                    path = path,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            pal.metallicTop.copy(alpha = 0.50f),
                            pal.panel.copy(alpha = 0.96f),
                            pal.obsidianVoid.copy(alpha = 0.96f)
                        )
                    )
                )
                // Inner soft top specular glow
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, pal.edgeLight.copy(alpha = 0.28f), Color.Transparent)
                    ),
                    start = Offset(c + 4f, 1.5f),
                    end = Offset(w - 8f, 1.5f),
                    strokeWidth = 1.dp.toPx()
                )
                // Outer chamfered hairline border with vertical lighting falloff
                drawPath(
                    path = path,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            edge.copy(alpha = 0.52f),
                            pal.borderB.copy(alpha = 0.55f),
                            pal.border.copy(alpha = 0.5f)
                        )
                    ),
                    style = Stroke(width = 1.dp.toPx())
                )
                // Precision electric cyan corner accents
                drawLine(
                    color = edge.copy(alpha = 0.92f),
                    start = Offset(c, 0.5f),
                    end = Offset((c + 28.dp.toPx()).coerceAtMost(w * 0.5f), 0.5f),
                    strokeWidth = 2.dp.toPx()
                )
                drawLine(
                    color = edge.copy(alpha = 0.45f),
                    start = Offset((w - c - 20.dp.toPx()).coerceAtLeast(w * 0.5f), h - 0.5f),
                    end = Offset(w - c, h - 0.5f),
                    strokeWidth = 1.5.dp.toPx()
                )
            }
    ) {
        Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 14.dp)) {
            if (title != null || code != null || headerAction != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (headerIcon != null) {
                            Icon(
                                imageVector = headerIcon,
                                contentDescription = null,
                                tint = edge,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(width = 4.dp, height = 12.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(edge)
                            )
                        }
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
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(edge.copy(alpha = 0.11f))
                                    .border(1.dp, edge.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = code,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = edge,
                                    maxLines = 1
                                )
                            }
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
                                listOf(edge.copy(alpha = 0.42f), pal.borderB.copy(alpha = 0.35f), Color.Transparent)
                            )
                        )
                )
                Spacer(modifier = Modifier.height(11.dp))
            }
            content()
        }
    }
}

/**
 * Swirling electric-cyan vortex emblem inspired by the iconic DOOM logo core.
 */
@Composable
fun ArcLogo(modifier: Modifier = Modifier, size: Dp = 32.dp) {
    val pal = LocalDoomPalette.current
    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val r = this.size.minDimension * 0.46f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(pal.pri.copy(alpha = 0.25f), pal.priGhost, pal.obsidianVoid),
                center = Offset(cx, cy),
                radius = r
            ),
            radius = r
        )
        drawCircle(
            brush = Brush.sweepGradient(
                colors = listOf(pal.pri, pal.acc, pal.steelHigh.copy(alpha = 0.5f), pal.priDim, pal.pri)
            ),
            radius = r,
            style = Stroke(width = 1.6.dp.toPx())
        )
        // Vortex swirl blades
        for (i in 0 until 4) {
            drawArc(
                color = if (i % 2 == 0) pal.acc else pal.pri,
                startAngle = i * 90f + 15f,
                sweepAngle = 52f,
                useCenter = false,
                topLeft = Offset(cx - r * 0.68f, cy - r * 0.68f),
                size = Size(r * 1.36f, r * 1.36f),
                style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        drawCircle(color = pal.white, radius = r * 0.17f)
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
    val isLive = mode == AssistantMode.LISTENING || mode == AssistantMode.THINKING || mode == AssistantMode.SPEAKING
    val dotAlpha = if (isLive) {
        val t = rememberInfiniteTransition(label = "statePulse")
        val a by t.animateFloat(
            initialValue = 0.4f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "alpha"
        )
        a
    } else 1f

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(accent.copy(alpha = 0.18f), accent.copy(alpha = 0.08f))
                )
            )
            .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = dotAlpha))
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = mode.label,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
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
    val animatedPercent by animateFloatAsState(
        targetValue = percent.coerceIn(0f, 100f),
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow),
        label = "ringSweep"
    )
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(104.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 7.5.dp.toPx()
                val pad = stroke / 2f + 6.dp.toPx()
                val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r = arcSize.width / 2f

                // Recessed radial obsidian plate
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(pal.panel2.copy(alpha = 0.65f), pal.obsidianVoid.copy(alpha = 0.9f)),
                        center = Offset(cx, cy),
                        radius = r
                    ),
                    radius = r - stroke * 0.4f,
                    center = Offset(cx, cy)
                )
                // Base metallic track
                drawArc(
                    color = pal.barBg,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                val sweep = (animatedPercent / 100f) * 270f
                if (sweep > 0f) {
                    // Subtle soft outer bloom
                    drawArc(
                        color = ringColor.copy(alpha = 0.18f),
                        startAngle = 135f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(width = stroke + 5.dp.toPx(), cap = StrokeCap.Round)
                    )
                    // Primary illuminated arc
                    drawArc(
                        color = ringColor,
                        startAngle = 135f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                    // Luminous tip node
                    val tipRad = ((135f + sweep) * PI / 180.0)
                    val tipX = cx + (r * cos(tipRad)).toFloat()
                    val tipY = cy + (r * sin(tipRad)).toFloat()
                    drawCircle(color = pal.white, radius = 2.6.dp.toPx(), center = Offset(tipX, tipY))
                }
                // Delicate inner metallic ring
                drawArc(
                    color = pal.edgeLight.copy(alpha = 0.22f),
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(pad + stroke * 1.35f, pad + stroke * 1.35f),
                    size = Size(arcSize.width - stroke * 2.7f, arcSize.height - stroke * 2.7f),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = valueText,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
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
            .height(72.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(pal.obsidianVoid)
            .border(1.dp, pal.border, RoundedCornerShape(10.dp))
    ) {
        // Architectural gridlines
        for (i in 1..2) {
            val y = size.height * i / 3f
            drawLine(pal.border.copy(alpha = 0.45f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        }
        for (i in 1..4) {
            val x = size.width * i / 5f
            drawLine(pal.border.copy(alpha = 0.25f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        }
        if (samples.size < 2) return@Canvas
        val maxVal = (samples.maxOrNull() ?: 0f).coerceAtLeast(0.25f)
        val stepX = size.width / (samples.size - 1).coerceAtLeast(1)

        val linePath = Path()
        val fillPath = Path()
        var lastPoint = Offset.Zero
        samples.forEachIndexed { idx, value ->
            val x = idx * stepX
            val normalized = (value / maxVal).coerceIn(0f, 1f)
            val y = size.height - normalized * (size.height - 14.dp.toPx()) - 7.dp.toPx()
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, size.height)
                fillPath.lineTo(x, y)
            } else {
                val prevX = (idx - 1) * stepX
                val midX = (prevX + x) / 2f
                linePath.cubicTo(midX, lastPoint.y, midX, y, x, y)
                fillPath.cubicTo(midX, lastPoint.y, midX, y, x, y)
            }
            lastPoint = Offset(x, y)
        }
        fillPath.lineTo(size.width, size.height)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                listOf(pal.pri.copy(alpha = 0.34f), pal.pri.copy(alpha = 0.04f), Color.Transparent)
            )
        )
        drawPath(
            path = linePath,
            color = pal.pri.copy(alpha = 0.28f),
            style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
        )
        drawPath(
            path = linePath,
            color = pal.pri,
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
        )
        // Live endpoint halo
        drawCircle(color = pal.pri.copy(alpha = 0.28f), radius = 6.dp.toPx(), center = lastPoint)
        drawCircle(color = pal.white, radius = 2.5.dp.toPx(), center = lastPoint)
    }
}

@Composable
fun DataRow(
    label: String,
    value: String,
    valueColor: Color? = null,
    showDivider: Boolean = false,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = pal.textDim,
                modifier = Modifier.padding(end = 12.dp)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Medium,
                color = valueColor ?: pal.white,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(pal.border.copy(alpha = 0.55f))
            )
        }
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
        val count = 32
        val gap = 3.dp.toPx()
        val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
        val centerY = size.height / 2f
        val base = when (mode) {
            AssistantMode.SPEAKING -> amplitude.coerceAtLeast(0.32f)
            AssistantMode.LISTENING -> amplitude.coerceAtLeast(0.26f)
            AssistantMode.THINKING -> 0.36f
            AssistantMode.MUTED -> 0.05f
            AssistantMode.FAULT -> 0.16f
            AssistantMode.READY -> 0.14f
        }
        for (i in 0 until count) {
            val env = 1f - kotlin.math.abs((i - count / 2f) / (count / 2f))
            val wave = kotlin.math.abs(sin(phase * 6.2f + i * 0.5f))
            val h = (3.5.dp.toPx() + (size.height - 6.dp.toPx()) * base * (0.28f + 0.72f * wave) * (0.3f + 0.7f * env))
                .coerceAtMost(size.height)
            val x = i * (barWidth + gap)
            drawRoundRect(
                color = if (mode == AssistantMode.MUTED) {
                    pal.muted.copy(alpha = 0.4f)
                } else {
                    accent.copy(alpha = 0.35f + 0.62f * env)
                },
                topLeft = Offset(x, centerY - h / 2f),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
