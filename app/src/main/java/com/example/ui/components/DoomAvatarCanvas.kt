package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.LocalDoomPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Centerpiece of the DOOM AI Command HUD.
 * Combines cinematic obsidian atmosphere, precision metallic orbital bezels, controlled cyan bloom,
 * and either:
 * - "face": authentic hooded DOOM mask with live audio-driven lip-sync crossfading
 * - "reactor": swirling electric-cyan vortex core inspired by the DOOM identity emblem
 */
@Composable
fun DoomAvatarCanvas(
    hudStyle: String,
    mode: AssistantMode,
    amplitude: Float,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val targetAccent = stateAccentColor(mode)
    val accent by animateColorAsState(targetAccent, tween(280), label = "hudAccent")

    val transition = rememberInfiniteTransition(label = "doomHud")
    val spinSlow by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Restart),
        label = "spinSlow"
    )
    val spinMed by transition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(13000, easing = LinearEasing), RepeatMode.Restart),
        label = "spinMed"
    )
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3000, easing = LinearEasing), RepeatMode.Reverse),
        label = "breath"
    )
    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(1850, easing = LinearEasing), RepeatMode.Restart),
        label = "wavePhase"
    )

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val minSide = if (maxWidth < maxHeight) maxWidth else maxHeight
        val centerSize = (minSide * 0.82f).coerceAtLeast(164.dp)

        // Cinematic obsidian atmosphere, horizon grid, and precision orbital HUD bezel
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h * 0.45f
            val ringR = centerSize.toPx() * 0.52f

            // Volumetric radial glow behind centerpiece
            val glowRadius = (maxOf(w, h) * 0.58f) * (0.94f + 0.08f * breath + amplitude * 0.14f)
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(pal.obsidianVoid, pal.bg, Color(0xFF04070C))
                )
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.22f + amplitude * 0.16f),
                        accent.copy(alpha = 0.07f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = glowRadius
                ),
                radius = glowRadius,
                center = Offset(cx, cy)
            )

            // Refined perspective floor plane
            val horizonY = h * 0.74f
            for (i in -6..6) {
                val bottomX = cx + i * w * 0.16f
                val topX = cx + (bottomX - cx) * 0.24f
                val alpha = (0.11f * (1f - kotlin.math.abs(i) / 7.5f)).coerceAtLeast(0.015f)
                drawLine(
                    color = accent.copy(alpha = alpha),
                    start = Offset(topX, horizonY),
                    end = Offset(bottomX, h),
                    strokeWidth = 0.9.dp.toPx()
                )
            }
            for (row in 0..4) {
                val t = row / 4f
                val y = horizonY + (h - horizonY) * (t * t)
                drawLine(
                    color = accent.copy(alpha = 0.03f + 0.06f * t),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 0.9.dp.toPx()
                )
            }
            drawLine(
                brush = Brush.horizontalGradient(
                    listOf(Color.Transparent, accent.copy(alpha = 0.26f), pal.acc2.copy(alpha = 0.14f), Color.Transparent)
                ),
                start = Offset(0f, horizonY),
                end = Offset(w, horizonY),
                strokeWidth = 1.dp.toPx()
            )

            // Minimalist optical corner ticks
            val brLen = 14.dp.toPx()
            val pad = 12.dp.toPx()
            val brCol = pal.edgeLight.copy(alpha = 0.30f)
            val brW = 1.2.dp.toPx()
            drawLine(brCol, Offset(pad, pad), Offset(pad + brLen, pad), brW)
            drawLine(brCol, Offset(pad, pad), Offset(pad, pad + brLen), brW)
            drawLine(brCol, Offset(w - pad, pad), Offset(w - pad - brLen, pad), brW)
            drawLine(brCol, Offset(w - pad, pad), Offset(w - pad, pad + brLen), brW)
            drawLine(brCol, Offset(pad, h - pad), Offset(pad + brLen, h - pad), brW)
            drawLine(brCol, Offset(pad, h - pad), Offset(pad, h - pad - brLen), brW)
            drawLine(brCol, Offset(w - pad, h - pad), Offset(w - pad - brLen, h - pad), brW)
            drawLine(brCol, Offset(w - pad, h - pad), Offset(w - pad, h - pad - brLen), brW)

            // Outer recessed metallic halo track
            drawCircle(
                color = pal.border.copy(alpha = 0.42f),
                radius = ringR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx())
            )

            // Outer counter-rotating precision orbital arcs
            rotate(degrees = spinSlow, pivot = Offset(cx, cy)) {
                drawArc(
                    color = accent.copy(alpha = 0.72f),
                    startAngle = 18f,
                    sweepAngle = 72f,
                    useCenter = false,
                    topLeft = Offset(cx - ringR, cy - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = pal.acc2.copy(alpha = 0.48f),
                    startAngle = 198f,
                    sweepAngle = 62f,
                    useCenter = false,
                    topLeft = Offset(cx - ringR, cy - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                )
                // Cardinal telemetry ticks
                for (i in 0 until 24) {
                    val a = (i * 15.0) * PI / 180.0
                    val inner = ringR - if (i % 6 == 0) 6.dp.toPx() else 3.dp.toPx()
                    drawLine(
                        color = if (i % 6 == 0) accent.copy(alpha = 0.6f) else pal.borderB.copy(alpha = 0.45f),
                        start = Offset(cx + (inner * cos(a)).toFloat(), cy + (inner * sin(a)).toFloat()),
                        end = Offset(cx + (ringR * cos(a)).toFloat(), cy + (ringR * sin(a)).toFloat()),
                        strokeWidth = if (i % 6 == 0) 1.5.dp.toPx() else 0.9.dp.toPx()
                    )
                }
            }

            if (hudStyle == "reactor") {
                // Iconic swirling electric-cyan vortex inspired by the DOOM logo core
                val r2 = ringR * 0.80f
                val r3 = ringR * 0.56f
                val rCore = ringR * (0.24f + amplitude * 0.12f + breath * 0.045f)

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.25f), pal.obsidianVoid.copy(alpha = 0.88f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = ringR * 0.96f
                    ),
                    radius = ringR * 0.96f,
                    center = Offset(cx, cy)
                )

                rotate(degrees = spinMed, pivot = Offset(cx, cy)) {
                    for (i in 0 until 12) {
                        val a = (i * 30.0) * PI / 180.0
                        val outer = r2 + if (i % 3 == 0) 8.dp.toPx() else 4.dp.toPx()
                        drawLine(
                            color = if (i % 3 == 0) pal.white.copy(alpha = 0.72f) else accent.copy(alpha = 0.5f),
                            start = Offset(cx + (r2 * 0.90f * cos(a)).toFloat(), cy + (r2 * 0.90f * sin(a)).toFloat()),
                            end = Offset(cx + (outer * cos(a)).toFloat(), cy + (outer * sin(a)).toFloat()),
                            strokeWidth = if (i % 3 == 0) 2.dp.toPx() else 1.1.dp.toPx()
                        )
                    }
                    drawCircle(
                        color = accent.copy(alpha = 0.48f),
                        radius = r2,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.8.dp.toPx())
                    )
                }

                // Luminous vortex energy ribbons
                rotate(degrees = spinSlow * 2.2f, pivot = Offset(cx, cy)) {
                    for (k in 0 until 3) {
                        val start = k * 120f
                        drawArc(
                            color = accent.copy(alpha = 0.24f),
                            startAngle = start,
                            sweepAngle = 82f,
                            useCenter = false,
                            topLeft = Offset(cx - r3, cy - r3),
                            size = Size(r3 * 2, r3 * 2),
                            style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = if (k == 0) pal.white.copy(alpha = 0.88f) else accent,
                            startAngle = start,
                            sweepAngle = 76f,
                            useCenter = false,
                            topLeft = Offset(cx - r3, cy - r3),
                            size = Size(r3 * 2, r3 * 2),
                            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                }

                rotate(degrees = spinMed * 1.8f, pivot = Offset(cx, cy)) {
                    val rInner = r3 * 0.72f
                    drawArc(
                        color = pal.acc.copy(alpha = 0.82f),
                        startAngle = 30f,
                        sweepAngle = 95f,
                        useCenter = false,
                        topLeft = Offset(cx - rInner, cy - rInner),
                        size = Size(rInner * 2, rInner * 2),
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = pal.acc2.copy(alpha = 0.78f),
                        startAngle = 210f,
                        sweepAngle = 85f,
                        useCenter = false,
                        topLeft = Offset(cx - rInner, cy - rInner),
                        size = Size(rInner * 2, rInner * 2),
                        style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                // Radiant center orb
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(pal.white, accent, accent.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = rCore * 2.1f
                    ),
                    radius = rCore * 2.1f,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = pal.white.copy(alpha = 0.94f),
                    radius = rCore * 0.50f,
                    center = Offset(cx, cy)
                )
            } else {
                // Soft inner rim behind hooded mask sprites
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.16f + amplitude * 0.10f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = ringR * 0.88f
                    ),
                    radius = ringR * 0.88f,
                    center = Offset(cx, cy)
                )
            }
        }

        // Authentic hooded DOOM mask sprites with live audio-driven lip-sync crossfading
        if (hudStyle == "face") {
            val spriteRes = when {
                mode != AssistantMode.SPEAKING -> R.drawable.doom_hooded
                amplitude > 0.72f -> R.drawable.doom_hooded_speaking
                amplitude > 0.52f -> R.drawable.doom_mouth_75
                amplitude > 0.34f -> R.drawable.doom_mouth_50
                amplitude > 0.16f -> R.drawable.doom_mouth_25
                else -> R.drawable.doom_hooded
            }
            val scale = 0.985f + breath * 0.020f + amplitude * 0.032f
            val floatY = (breath - 0.5f) * 7f
            Image(
                painter = painterResource(id = spriteRes),
                contentDescription = "Doctor Doom animated hooded mask",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(centerSize)
                    .padding(bottom = 18.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationY = floatY
                        alpha = if (mode == AssistantMode.MUTED) 0.72f else 1f
                    }
            )
        }

        // Bottom live audio-reactive waveform overlay
        HudWaveform(
            amplitude = amplitude,
            mode = mode,
            phase = wavePhase,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 28.dp, vertical = 12.dp)
                .size(width = (minSide * 0.78f).coerceAtLeast(180.dp), height = 28.dp)
        )
    }
}
