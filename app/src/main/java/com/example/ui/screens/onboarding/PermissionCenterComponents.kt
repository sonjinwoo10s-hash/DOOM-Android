package com.example.ui.screens.onboarding

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.permissions.ComponentCheck
import com.example.permissions.OnboardingStep
import com.example.permissions.PermissionActionType
import com.example.permissions.PermissionId
import com.example.permissions.PermissionItemState
import com.example.permissions.PermissionStatus
import com.example.ui.components.ChamferPanel
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalDoomPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
    Box(
        modifier = modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(3.dp))
            .border(1.dp, color.copy(alpha = 0.65f), RoundedCornerShape(3.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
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
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .background(if (active) pal.pri else pal.border)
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
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(statusColor.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                        .border(1.dp, statusColor.copy(alpha = 0.4f), RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = permissionIcon(item.id),
                        contentDescription = item.id.title,
                        tint = statusColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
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
            Spacer(modifier = Modifier.height(10.dp))
            val isPrimary = item.isCoreRequired && item.status != PermissionStatus.GRANTED
            if (isPrimary) {
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = pal.pri,
                        contentColor = pal.dark
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("perm_action_${item.id.name.lowercase()}")
                ) {
                    Text(item.actionLabel, fontWeight = FontWeight.Bold)
                }
            } else {
                OutlinedButton(
                    onClick = onAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("perm_action_${item.id.name.lowercase()}")
                ) {
                    Text(
                        text = item.actionLabel,
                        color = if (item.status == PermissionStatus.GRANTED) pal.green else pal.pri,
                        fontWeight = FontWeight.SemiBold
                    )
                }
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
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Icon(
            imageVector = when {
                check.available -> Icons.Default.CheckCircle
                check.critical -> Icons.Default.ErrorOutline
                else -> Icons.Default.WarningAmber
            },
            contentDescription = if (check.available) "Available" else "Unavailable",
            tint = statusColor,
            modifier = Modifier.size(18.dp)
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
        Text(
            text = when {
                check.available -> "OK"
                check.critical -> "FAIL"
                else -> "INFO"
            },
            style = MaterialTheme.typography.labelSmall,
            color = statusColor,
            fontWeight = FontWeight.Bold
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
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (ready) Icons.Default.VerifiedUser else Icons.Default.Info,
                contentDescription = if (ready) "Ready" else "Not ready",
                tint = color,
                modifier = Modifier.size(18.dp)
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
}

@Composable
fun DoomSplashEmblem(
    modifier: Modifier = Modifier
) {
    val pal = LocalDoomPalette.current
    val transition = rememberInfiniteTransition(label = "doomSplashPulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    Canvas(modifier = modifier.size(168.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = size.minDimension * 0.45f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(pal.pri.copy(alpha = 0.24f + pulse * 0.14f), Color.Transparent),
                center = Offset(cx, cy),
                radius = maxR * 1.1f
            ),
            radius = maxR * 1.1f,
            center = Offset(cx, cy)
        )

        // Outer segmented armor ring
        val ringR = maxR * 0.88f
        val arcSize = Size(ringR * 2f, ringR * 2f)
        val topLeft = Offset(cx - ringR, cy - ringR)
        for (i in 0 until 4) {
            drawArc(
                color = if (i % 2 == 0) pal.pri else pal.acc2.copy(alpha = 0.7f),
                startAngle = i * 90f + 12f + pulse * 6f,
                sweepAngle = 66f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Butt)
            )
        }

        // Hexagonal Latverian crest
        val hexR = maxR * 0.62f
        val hexPath = Path()
        for (i in 0 until 6) {
            val angle = (i * 60.0 - 90.0) * PI / 180.0
            val x = cx + (hexR * cos(angle)).toFloat()
            val y = cy + (hexR * sin(angle)).toFloat()
            if (i == 0) hexPath.moveTo(x, y) else hexPath.lineTo(x, y)
        }
        hexPath.close()
        drawPath(hexPath, color = pal.panel2.copy(alpha = 0.92f))
        drawPath(hexPath, color = pal.pri.copy(alpha = 0.85f), style = Stroke(width = 1.8.dp.toPx()))

        // Inner mask slit / twin optical emitters
        val eyeY = cy - maxR * 0.06f
        val eyeW = maxR * 0.22f
        val eyeH = maxR * 0.08f
        val leftEye = Path().apply {
            moveTo(cx - maxR * 0.30f, eyeY - eyeH * 0.6f)
            lineTo(cx - maxR * 0.08f, eyeY)
            lineTo(cx - maxR * 0.26f, eyeY + eyeH)
            close()
        }
        val rightEye = Path().apply {
            moveTo(cx + maxR * 0.30f, eyeY - eyeH * 0.6f)
            lineTo(cx + maxR * 0.08f, eyeY)
            lineTo(cx + maxR * 0.26f, eyeY + eyeH)
            close()
        }
        drawPath(leftEye, color = pal.pri.copy(alpha = 0.78f + pulse * 0.22f))
        drawPath(rightEye, color = pal.pri.copy(alpha = 0.78f + pulse * 0.22f))

        // Vertical spine notch
        drawLine(
            color = pal.borderB,
            start = Offset(cx, cy - maxR * 0.42f),
            end = Offset(cx, cy + maxR * 0.42f),
            strokeWidth = 1.2.dp.toPx()
        )
    }
}
