package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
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
 * Centerpiece of the Doctor Doom HUD (ported from gui/hud.py).
 * Renders the perspective grid atmosphere, bokeh, orbital ticks, and either:
 * - "face": authentic hooded Doctor Doom mask sprites with live audio lip-sync crossfading
 * - "reactor": rotating multi-ring emerald & brass arc core
 */
@Composable
fun DoomAvatarCanvas(
    hudStyle: String,
    mode: AssistantMode,
    amplitude: Float,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val accent = stateAccentColor(mode)

    val transition = rememberInfiniteTransition(label = "doomHud")
    val spinSlow by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(22000, easing = LinearEasing), RepeatMode.Restart),
        label = "spinSlow"
    )
    val spinMed by transition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(11000, easing = LinearEasing), RepeatMode.Restart),
        label = "spinMed"
    )
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Reverse),
        label = "breath"
    )
    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
        label = "wavePhase"
    )

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val minSide = if (maxWidth < maxHeight) maxWidth else maxHeight
        val centerSize = (minSide * 0.84f).coerceAtLeast(180.dp)

        // Atmosphere, perspective workshop floor grid & orbital HUD reticle
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h * 0.46f

            // Ambient radial glow behind mask / core
            val glowRadius = (maxOf(w, h) * 0.56f) * (0.94f + 0.08f * breath + amplitude * 0.14f)
            drawRect(color = pal.bg)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.19f + amplitude * 0.14f),
                        accent.copy(alpha = 0.05f),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = glowRadius
                ),
                radius = glowRadius,
                center = Offset(cx, cy)
            )

            // Perspective workshop floor grid (gui/hud.py:_make_grid)
            val horizonY = h * 0.72f
            val vanishY = h * 0.52f
            for (i in -8..8) {
                val bottomX = cx + i * w * 0.14f
                val topX = cx + (bottomX - cx) * 0.22f
                val alpha = (0.13f * (1f - kotlin.math.abs(i) / 10f)).coerceAtLeast(0.02f)
                drawLine(
                    color = accent.copy(alpha = alpha),
                    start = Offset(topX, horizonY),
                    end = Offset(bottomX, h),
                    strokeWidth = 1.dp.toPx()
                )
            }
            for (row in 0..5) {
                val t = row / 5f
                val y = horizonY + (h - horizonY) * (t * t)
                drawLine(
                    color = accent.copy(alpha = 0.04f + 0.07f * t),
                    start = Offset(0f, y),
                    end = Offset(w, y),
                    strokeWidth = 1.dp.toPx()
                )
            }
            // Subtle horizon rail
            drawLine(
                brush = Brush.horizontalGradient(
                    listOf(Color.Transparent, accent.copy(alpha = 0.22f), pal.acc2.copy(alpha = 0.16f), Color.Transparent)
                ),
                start = Offset(0f, horizonY),
                end = Offset(w, horizonY),
                strokeWidth = 1.2.dp.toPx()
            )
            // Soft bokeh dots near upper wings
            val bokeh = listOf(
                Offset(w * 0.14f, vanishY * 0.45f) to 18.dp.toPx(),
                Offset(w * 0.86f, vanishY * 0.55f) to 22.dp.toPx(),
                Offset(w * 0.22f, h * 0.68f) to 12.dp.toPx(),
                Offset(w * 0.80f, h * 0.64f) to 14.dp.toPx()
            )
            bokeh.forEachIndexed { idx, (pos, r) ->
                val tint = if (idx % 2 == 0) accent else pal.acc2
                drawCircle(color = tint.copy(alpha = 0.04f + 0.02f * breath), radius = r, center = pos)
            }

            // Corner HUD targeting brackets
            val brLen = 18.dp.toPx()
            val pad = 12.dp.toPx()
            val brCol = accent.copy(alpha = 0.50f)
            val brW = 1.5.dp.toPx()
            // TL
            drawLine(brCol, Offset(pad, pad), Offset(pad + brLen, pad), brW)
            drawLine(brCol, Offset(pad, pad), Offset(pad, pad + brLen), brW)
            // TR
            drawLine(brCol, Offset(w - pad, pad), Offset(w - pad - brLen, pad), brW)
            drawLine(brCol, Offset(w - pad, pad), Offset(w - pad, pad + brLen), brW)
            // BL
            drawLine(brCol, Offset(pad, h - pad), Offset(pad + brLen, h - pad), brW)
            drawLine(brCol, Offset(pad, h - pad), Offset(pad, h - pad - brLen), brW)
            // BR
            drawLine(brCol, Offset(w - pad, h - pad), Offset(w - pad - brLen, h - pad), brW)
            drawLine(brCol, Offset(w - pad, h - pad), Offset(w - pad, h - pad - brLen), brW)

            // Outer rotating reticle ring framing both FACE and REACTOR modes
            val ringR = (centerSize.toPx() * 0.52f)
            rotate(degrees = spinSlow, pivot = Offset(cx, cy)) {
                drawArc(
                    color = accent.copy(alpha = 0.35f),
                    startAngle = 15f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(cx - ringR, cy - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = pal.acc2.copy(alpha = 0.32f),
                    startAngle = 195f,
                    sweepAngle = 60f,
                    useCenter = false,
                    topLeft = Offset(cx - ringR, cy - ringR),
                    size = Size(ringR * 2f, ringR * 2f),
                    style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            if (hudStyle == "reactor") {
                val r2 = ringR * 0.78f
                val r3 = ringR * 0.52f
                val rCore = ringR * (0.24f + amplitude * 0.11f + breath * 0.04f)
                rotate(degrees = spinMed, pivot = Offset(cx, cy)) {
                    for (i in 0 until 12) {
                        val a = (i * 30.0) * PI / 180.0
                        val outer = r2 + if (i % 3 == 0) 9.dp.toPx() else 4.dp.toPx()
                        drawLine(
                            color = if (i % 3 == 0) pal.acc2.copy(alpha = 0.85f) else accent.copy(alpha = 0.55f),
                            start = Offset(cx + (r2 * 0.90f * cos(a)).toFloat(), cy + (r2 * 0.90f * sin(a)).toFloat()),
                            end = Offset(cx + (outer * cos(a)).toFloat(), cy + (outer * sin(a)).toFloat()),
                            strokeWidth = if (i % 3 == 0) 2.2.dp.toPx() else 1.2.dp.toPx()
                        )
                    }
                    drawCircle(
                        color = accent.copy(alpha = 0.55f),
                        radius = r2,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
                rotate(degrees = spinSlow * 1.6f, pivot = Offset(cx, cy)) {
                    drawArc(
                        color = accent,
                        startAngle = 0f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(cx - r3, cy - r3),
                        size = Size(r3 * 2, r3 * 2),
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    )
                    drawArc(
                        color = pal.acc2,
                        startAngle = 180f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(cx - r3, cy - r3),
                        size = Size(r3 * 2, r3 * 2),
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
                // Hex spokes
                for (i in 0 until 6) {
                    val a = (i * 60.0 + spinMed * 0.25) * PI / 180.0
                    drawLine(
                        color = accent.copy(alpha = 0.45f),
                        start = Offset(cx + (rCore * cos(a)).toFloat(), cy + (rCore * sin(a)).toFloat()),
                        end = Offset(cx + (r3 * 0.92f * cos(a)).toFloat(), cy + (r3 * 0.92f * sin(a)).toFloat()),
                        strokeWidth = 1.6.dp.toPx()
                    )
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(pal.white, accent, accent.copy(alpha = 0.1f), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = rCore * 1.9f
                    ),
                    radius = rCore * 1.9f,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = pal.white.copy(alpha = 0.92f),
                    radius = rCore * 0.56f,
                    center = Offset(cx, cy)
                )
            }
        }

        // Authentic Doctor Doom hooded mask sprites with live audio-driven mouth animation
        if (hudStyle == "face") {
            val spriteRes = when {
                mode != AssistantMode.SPEAKING -> R.drawable.doom_hooded
                amplitude > 0.72f -> R.drawable.doom_hooded_speaking
                amplitude > 0.52f -> R.drawable.doom_mouth_75
                amplitude > 0.34f -> R.drawable.doom_mouth_50
                amplitude > 0.16f -> R.drawable.doom_mouth_25
                else -> R.drawable.doom_hooded
            }
            val scale = 0.98f + breath * 0.022f + amplitude * 0.032f
            val floatY = (breath - 0.5f) * 6f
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
                .padding(horizontal = 28.dp, vertical = 14.dp)
                .size(width = (minSide * 0.76f).coerceAtLeast(180.dp), height = 28.dp)
        )
    }
}
