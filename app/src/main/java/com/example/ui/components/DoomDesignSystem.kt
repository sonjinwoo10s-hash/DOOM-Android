package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import kotlinx.coroutines.delay

/**
 * Subtle, GPU-friendly ambient obsidian backdrop featuring soft volumetric cyan/metallic lighting
 * and architectural vignette depth. Uses zero real-time blur operations.
 */
@Composable
fun DoomAmbientBackdrop(
    modifier: Modifier = Modifier,
    accentOverride: Color? = null,
    content: @Composable () -> Unit
) {
    val pal = LocalDoomPalette.current
    val accent = accentOverride ?: pal.pri
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(pal.bg)
            .drawBehind {
                val w = size.width
                val h = size.height
                // Base obsidian vertical depth gradient
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(pal.obsidianVoid, pal.bg, Color(0xFF04070C))
                    )
                )
                // Soft top-center ambient cyan light pool
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.085f), Color.Transparent),
                        center = Offset(w * 0.5f, h * 0.06f),
                        radius = w * 0.78f
                    ),
                    radius = w * 0.78f,
                    center = Offset(w * 0.5f, h * 0.06f)
                )
                // Subtle diagonal gunmetal reflection pool on lower corner
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(pal.acc2.copy(alpha = 0.032f), Color.Transparent),
                        center = Offset(w * 0.92f, h * 0.88f),
                        radius = w * 0.55f
                    ),
                    radius = w * 0.55f,
                    center = Offset(w * 0.92f, h * 0.88f)
                )
            }
    ) {
        content()
    }
}

/**
 * Renders the supplied DOOM AI Assistant identity emblem inside a brushed metallic & electric-cyan
 * circular bezel with ambient drop shadow and crisp edge lighting.
 */
@Composable
fun DoomIdentityBadge(
    size: Dp = 40.dp,
    accent: Color? = null,
    glow: Boolean = true,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val ring = accent ?: pal.pri
    Box(
        modifier = modifier
            .size(size)
            .drawBehind {
                if (glow) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(ring.copy(alpha = 0.28f), Color.Transparent),
                            center = center,
                            radius = this.size.minDimension * 0.68f
                        ),
                        radius = this.size.minDimension * 0.68f,
                        center = center
                    )
                }
            }
            .shadow(elevation = if (glow) 8.dp else 4.dp, shape = RoundedCornerShape(size * 0.28f), ambientColor = ring.copy(alpha = 0.35f), spotColor = pal.shadowColor)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(pal.obsidianVoid)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(ring.copy(alpha = 0.78f), pal.edgeLight, pal.borderB.copy(alpha = 0.6f))
                ),
                shape = RoundedCornerShape(size * 0.28f)
            ),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.doom_identity_emblem),
            contentDescription = "DOOM AI Assistant emblem",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * Multi-layered luxury glass surface modifier with soft outer shadow, top-edge metallic specular
 * sheen, inner depth shadow, and controlled edge lighting.
 */
@Composable
fun Modifier.doomGlassSurface(
    cornerRadius: Dp = 14.dp,
    accent: Color? = null,
    elevated: Boolean = false
): Modifier {
    val pal = LocalDoomPalette.current
    val edge = accent ?: pal.borderB
    val shape = RoundedCornerShape(cornerRadius)
    return this
        .shadow(
            elevation = if (elevated) 10.dp else 6.dp,
            shape = shape,
            ambientColor = pal.shadowColor,
            spotColor = (accent ?: pal.pri).copy(alpha = 0.22f)
        )
        .clip(shape)
        .background(
            brush = Brush.verticalGradient(
                colors = listOf(
                    if (elevated) pal.glassFillElevated else pal.metallicTop.copy(alpha = 0.42f),
                    if (elevated) pal.panel.copy(alpha = 0.96f) else pal.panel.copy(alpha = 0.94f),
                    pal.obsidianVoid.copy(alpha = 0.96f)
                )
            )
        )
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(
                    pal.edgeLight.copy(alpha = 0.22f),
                    edge.copy(alpha = 0.55f),
                    pal.border.copy(alpha = 0.45f)
                )
            ),
            shape = shape
        )
}

/**
 * Staggered entrance animation kept short and smooth (< 280ms) for high responsiveness.
 */
@Composable
fun DoomStaggeredEntrance(
    index: Int = 0,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (index > 0) delay((index.coerceAtMost(6) * 32L))
        visible = true
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(240, easing = FastOutSlowInEasing)) +
            slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 8 },
        modifier = modifier
    ) {
        content()
    }
}

/**
 * Frosted glowing status badge with optional gentle breathing pulse for active runtime states.
 */
@Composable
fun DoomStatusBadge(
    label: String,
    color: Color,
    pulse: Boolean = false,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    val dotAlpha = if (pulse) {
        val t = rememberInfiniteTransition(label = "badgePulse")
        val a by t.animateFloat(
            initialValue = 0.48f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "dotAlpha"
        )
        a
    } else 1f

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.52f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(12.dp)
            )
        } else {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = dotAlpha))
            )
        }
        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Icon framed inside a layered metallic obsidian square halo.
 */
@Composable
fun DoomIconHalo(
    icon: ImageVector,
    color: Color,
    size: Dp = 38.dp,
    iconSize: Dp = 19.dp,
    contentDescription: String? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(color.copy(alpha = 0.18f), color.copy(alpha = 0.05f))
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0.18f))
                ),
                shape = RoundedCornerShape(10.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = color,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Luxury primary action button with electric-cyan metallic gradient and spring press feedback.
 */
@Composable
fun DoomPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    accent: Color? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 12.dp)
) {
    val pal = LocalDoomPalette.current
    val fill = accent ?: pal.pri
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "btnScale"
    )
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(11.dp),
        contentPadding = contentPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = fill,
            contentColor = pal.dark,
            disabledContainerColor = pal.gunmetal,
            disabledContentColor = pal.textDim
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = if (enabled) 4.dp else 0.dp,
            pressedElevation = 1.dp
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Luxury secondary glass button with metallic border and subtle spring press response.
 */
@Composable
fun DoomSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    accent: Color? = null
) {
    val pal = LocalDoomPalette.current
    val tint = accent ?: pal.pri
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.975f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "secBtnScale"
    )
    val shape = RoundedCornerShape(11.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = shape,
        color = pal.panel2.copy(alpha = if (enabled) 0.85f else 0.45f),
        modifier = modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .border(
                width = 1.dp,
                color = if (enabled) tint.copy(alpha = 0.45f) else pal.border,
                shape = shape
            )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) tint else pal.textDim,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) tint else pal.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Spring-animated segmented tab control inside a recessed obsidian gunmetal track.
 */
@Composable
fun DoomSegmentedControl(
    items: List<Pair<String, String>>, // label to testTag
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    if (items.isEmpty()) return
    val clampedIndex = selectedIndex.coerceIn(0, items.lastIndex)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(pal.obsidianVoid)
            .border(1.dp, pal.border, RoundedCornerShape(12.dp))
            .padding(4.dp)
    ) {
        val segmentWidth = maxWidth / items.size
        val indicatorOffset by animateDpAsState(
            targetValue = segmentWidth * clampedIndex,
            animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
            label = "segmentOffset"
        )
        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segmentWidth)
                .height(40.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(pal.pri.copy(alpha = 0.22f), pal.priGhost)
                    )
                )
                .border(1.dp, pal.pri.copy(alpha = 0.65f), RoundedCornerShape(9.dp))
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { idx, (label, tag) ->
                val active = idx == clampedIndex
                val textColor by animateColorAsState(
                    targetValue = if (active) pal.white else pal.textDim,
                    animationSpec = tween(180),
                    label = "segText"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onSelect(idx) }
                        .then(if (tag.isNotBlank()) Modifier.testTag(tag) else Modifier),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }
    }
}

/**
 * Refined section header with electric cyan marker pip and trailing metadata badge.
 */
@Composable
fun DoomSectionHeader(
    title: String,
    trailing: String? = null,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(14.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(pal.pri)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = pal.white
            )
        }
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = pal.pri
            )
        }
    }
}

/**
 * Luminous progress bar with metallic obsidian track and animated sweep.
 */
@Composable
fun DoomProgressBar(
    progress: Float,
    color: Color? = null,
    height: Dp = 6.dp,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val fill = color ?: pal.pri
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "doomProgress"
    )
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val radius = size.height / 2f
        drawRoundRect(
            color = pal.barBg,
            size = size,
            cornerRadius = CornerRadius(radius, radius)
        )
        val fillW = size.width * animatedProgress
        if (fillW > 0f) {
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(fill.copy(alpha = 0.72f), fill)
                ),
                size = Size(fillW.coerceAtLeast(size.height), size.height),
                cornerRadius = CornerRadius(radius, radius)
            )
        }
    }
}

/**
 * Refined empty state displaying an icon halo, title, and helpful action tip.
 */
@Composable
fun DoomEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    accent: Color? = null,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val tint = accent ?: pal.pri
    Column(
        modifier = modifier
            .fillMaxWidth()
            .doomGlassSurface(cornerRadius = 14.dp, accent = pal.border)
            .padding(horizontal = 20.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DoomIconHalo(icon = icon, color = tint, size = 44.dp, iconSize = 22.dp)
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = pal.white,
            textAlign = TextAlign.Center
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = pal.textDim,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Shared luxury obsidian styling helpers for Material 3 inputs, switches, and sliders.
 */
@Composable
fun doomTextFieldColors(): TextFieldColors {
    val pal = LocalDoomPalette.current
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = pal.pri,
        unfocusedBorderColor = pal.borderB.copy(alpha = 0.7f),
        focusedContainerColor = pal.obsidianVoid.copy(alpha = 0.9f),
        unfocusedContainerColor = pal.obsidianVoid.copy(alpha = 0.75f),
        focusedTextColor = pal.white,
        unfocusedTextColor = pal.white,
        focusedLabelColor = pal.pri,
        unfocusedLabelColor = pal.textDim,
        focusedPlaceholderColor = pal.textDim,
        unfocusedPlaceholderColor = pal.textDim,
        cursorColor = pal.pri
    )
}

@Composable
fun doomSwitchColors(accent: Color? = null): SwitchColors {
    val pal = LocalDoomPalette.current
    val on = accent ?: pal.pri
    return SwitchDefaults.colors(
        checkedThumbColor = pal.dark,
        checkedTrackColor = on,
        checkedBorderColor = on,
        uncheckedThumbColor = pal.steelLight,
        uncheckedTrackColor = pal.panel2,
        uncheckedBorderColor = pal.borderB
    )
}

@Composable
fun doomSliderColors(accent: Color? = null): SliderColors {
    val pal = LocalDoomPalette.current
    val on = accent ?: pal.pri
    return SliderDefaults.colors(
        thumbColor = pal.white,
        activeTrackColor = on,
        inactiveTrackColor = pal.barBg
    )
}
