package com.example.ui.screens.onboarding

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SettingsApplications
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.permissions.ComponentCheck
import com.example.permissions.OnboardingStep
import com.example.permissions.PermissionActionType
import com.example.permissions.PermissionId
import com.example.permissions.PermissionItemState
import com.example.permissions.PermissionStatus
import com.example.ui.components.ChamferPanel
import com.example.ui.components.DoomIconHalo
import com.example.ui.components.DoomPrimaryButton
import com.example.ui.components.DoomSecondaryButton
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette

@Composable
fun permissionIcon(id: PermissionId): ImageVector = when (id) {
    PermissionId.RECORD_AUDIO -> Icons.Default.Mic
    PermissionId.INTERNET -> Icons.Default.Public
    PermissionId.FOREGROUND_SERVICE -> Icons.Default.SettingsApplications
    PermissionId.FOREGROUND_SERVICE_MICROPHONE -> Icons.Default.Mic
    PermissionId.POST_NOTIFICATIONS -> Icons.Default.Notifications
    PermissionId.READ_CONTACTS -> Icons.Default.Contacts
    PermissionId.ACCESSIBILITY_SERVICE -> Icons.Default.AccessibilityNew
    PermissionId.BATTERY_OPTIMIZATION -> Icons.Default.BatterySaver
    PermissionId.DEVICE_ADMIN -> Icons.Default.AdminPanelSettings
}

@Composable
fun permissionStatusColor(status: PermissionStatus): Color {
    val pal = LocalDoomPalette.current
    return when (status) {
        PermissionStatus.GRANTED -> pal.green
        PermissionStatus.NOT_GRANTED -> pal.red
        PermissionStatus.SYSTEM_SETTINGS_REQUIRED -> pal.acc2
        PermissionStatus.RESTRICTED_BY_SYSTEM -> pal.red
        PermissionStatus.NOT_APPLICABLE -> pal.textDim
        PermissionStatus.OPTIONAL_DISABLED -> pal.muted
    }
}

@Composable
fun StatusPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.13f))
            .border(1.dp, color.copy(alpha = 0.52f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = JetBrainsMonoFontFamily,
            color = color,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun StepProgressHeader(
    step: OnboardingStep,
    titleOverride: String? = null,
    codeOverride: String? = null,
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = codeOverride ?: step.code,
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.pri,
                    fontFamily = JetBrainsMonoFontFamily
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = titleOverride ?: step.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = pal.white,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("permission_center_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Permission Center",
                        tint = pal.text
                    )
                }
            }
        }
        if (onClose == null) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OnboardingStep.entries.forEach { entry ->
                    val active = entry.index <= step.index
                    val current = entry.index == step.index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(if (current) 4.dp else 3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (active) {
                                    Brush.horizontalGradient(listOf(pal.priDim, pal.pri))
                                } else {
                                    Brush.horizontalGradient(listOf(pal.border, pal.border))
                                }
                            )
                    )
                }
            }
        }
    }
}

@Composable
fun PermissionItemCard(
    item: PermissionItemState,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val statusColor = permissionStatusColor(item.status)
    ChamferPanel(
        accent = statusColor,
        modifier = modifier
            .fillMaxWidth()
            .testTag("perm_card_${item.id.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DoomIconHalo(
                    icon = permissionIcon(item.id),
                    color = statusColor,
                    size = 38.dp,
                    iconSize = 19.dp,
                    contentDescription = item.id.title
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.id.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = pal.white,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.id.category.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.isCoreRequired) pal.pri else pal.textDim
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            StatusPill(label = item.status.label, color = statusColor)
        }

        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = item.whyNeeded,
            style = MaterialTheme.typography.bodySmall,
            color = pal.text
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "If denied: ${item.impactIfDenied}",
            style = MaterialTheme.typography.labelSmall,
            color = pal.textDim
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = item.apiNote,
            style = MaterialTheme.typography.labelSmall,
            color = pal.acc2.copy(alpha = 0.9f)
        )

        if (item.actionType != PermissionActionType.NONE) {
            Spacer(modifier = Modifier.height(12.dp))
            val isPrimary = item.isCoreRequired && item.status != PermissionStatus.GRANTED
            if (isPrimary) {
                DoomPrimaryButton(
                    text = item.actionLabel,
                    onClick = onAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("perm_action_${item.id.name.lowercase()}")
                )
            } else {
                DoomSecondaryButton(
                    text = item.actionLabel,
                    accent = if (item.status == PermissionStatus.GRANTED) pal.green else pal.pri,
                    onClick = onAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("perm_action_${item.id.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
fun ComponentCheckRow(
    check: ComponentCheck,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val statusColor = when {
        check.available -> pal.green
        check.critical -> pal.red
        else -> pal.acc2
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            DoomIconHalo(
                icon = when {
                    check.available -> Icons.Default.CheckCircle
                    check.critical -> Icons.Default.ErrorOutline
                    else -> Icons.Default.WarningAmber
                },
                color = statusColor,
                size = 30.dp,
                iconSize = 16.dp,
                contentDescription = if (check.available) "Available" else "Unavailable"
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = check.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = pal.white,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = check.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = pal.textDim
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            StatusPill(
                label = when {
                    check.available -> "OK"
                    check.critical -> "FAIL"
                    else -> "INFO"
                },
                color = statusColor
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(pal.border.copy(alpha = 0.55f))
        )
    }
}

@Composable
fun ReadinessGateRow(
    label: String,
    ready: Boolean,
    statusText: String,
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val color = if (ready) pal.green else pal.acc2
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DoomIconHalo(
                    icon = if (ready) Icons.Default.VerifiedUser else Icons.Default.Info,
                    color = color,
                    size = 30.dp,
                    iconSize = 16.dp,
                    contentDescription = if (ready) "Ready" else "Not ready"
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = pal.white,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = pal.textDim
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            StatusPill(label = if (ready) "READY" else "LIMITED", color = color)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(pal.border.copy(alpha = 0.55f))
        )
    }
}

/**
 * Showcases the supplied DOOM AI Assistant identity artwork framed inside a slow-rotating
 * electric-cyan and champagne-gold metallic orbital bezel with volumetric radial bloom.
 */
@Composable
fun DoomSplashEmblem(
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val transition = rememberInfiniteTransition(label = "doomSplashOrbit")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )

    Box(
        modifier = modifier.size(216.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val maxR = size.minDimension * 0.48f

            // Volumetric cyan aura
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(pal.pri.copy(alpha = 0.28f + pulse * 0.14f), pal.priGhost.copy(alpha = 0.12f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = maxR * 1.05f
                ),
                radius = maxR * 1.05f,
                center = Offset(cx, cy)
            )

            // Subtle outer metallic ring
            drawCircle(
                color = pal.borderB.copy(alpha = 0.6f),
                radius = maxR * 0.90f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx())
            )

            // Rotating segmented cyan & champagne-gold bezel arcs
            val ringR = maxR * 0.90f
            val arcSize = Size(ringR * 2f, ringR * 2f)
            val topLeft = Offset(cx - ringR, cy - ringR)
            for (i in 0 until 4) {
                drawArc(
                    color = if (i % 2 == 0) pal.pri else pal.acc2.copy(alpha = 0.85f),
                    startAngle = i * 90f + rotation + 14f,
                    sweepAngle = 58f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Counter-rotating fine inner halo
            val innerR = maxR * 0.81f
            val innerSize = Size(innerR * 2f, innerR * 2f)
            val innerTL = Offset(cx - innerR, cy - innerR)
            for (i in 0 until 6) {
                drawArc(
                    color = pal.acc.copy(alpha = 0.38f),
                    startAngle = i * 60f - rotation * 0.6f,
                    sweepAngle = 32f,
                    useCenter = false,
                    topLeft = innerTL,
                    size = innerSize,
                    style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        // Supplied DOOM identity artwork framed cleanly inside a rounded metallic squircle
        Box(
            modifier = Modifier
                .size(152.dp)
                .shadow(
                    elevation = 16.dp,
                    shape = RoundedCornerShape(34.dp),
                    ambientColor = pal.pri.copy(alpha = 0.45f),
                    spotColor = pal.shadowColor
                )
                .clip(RoundedCornerShape(34.dp))
                .background(pal.obsidianVoid)
                .border(
                    width = 1.5.dp,
                    brush = Brush.linearGradient(
                        colors = listOf(pal.pri.copy(alpha = 0.9f), pal.edgeLight.copy(alpha = 0.55f), pal.acc2.copy(alpha = 0.7f))
                    ),
                    shape = RoundedCornerShape(34.dp)
                )
        ) {
            Image(
                painter = painterResource(id = R.drawable.doom_identity_emblem),
                contentDescription = "DOOM AI Assistant emblem",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
