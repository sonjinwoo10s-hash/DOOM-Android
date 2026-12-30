package com.example.ui.theme

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R

val SpaceGroteskFontFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
    Font(R.font.space_grotesk, FontWeight.Medium),
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold)
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.SemiBold),
    Font(R.font.jetbrains_mono, FontWeight.Bold)
)

/**
 * Palette directly mirroring the Doom Special colors from gui/theme.py:
 * green-black surfaces, glowing emerald primary, antique brass thinking accent.
 */
@Immutable
data class DoomPalette(
    val bg: Color = Color(0xFF040807),
    val panel: Color = Color(0xFF09110E),
    val panel2: Color = Color(0xFF0D1813),
    val border: Color = Color(0xFF1B3429),
    val borderB: Color = Color(0xFF386C53),
    val borderA: Color = Color(0xFF294D3C),
    val pri: Color = Color(0xFF59E59C),
    val priDim: Color = Color(0xFF359E69),
    val priGhost: Color = Color(0xFF132B20),
    val acc: Color = Color(0xFF9CF8B5),     // speaking
    val acc2: Color = Color(0xFFE4BA75),    // thinking (antique brass)
    val green: Color = Color(0xFF52D79D),   // listening
    val greenDim: Color = Color(0xFF247C54),
    val red: Color = Color(0xFFFF4D5E),     // fault / alert
    val muted: Color = Color(0xFF9AA0AB),   // dead steel
    val text: Color = Color(0xFFD6D9DE),
    val textDim: Color = Color(0xFF7B7F88),
    val textMed: Color = Color(0xFFA4A8B1),
    val white: Color = Color(0xFFF2F2F4),
    val dark: Color = Color(0xFF050C08),
    val barBg: Color = Color(0xFF13251D),
    val steelDark: Color = Color(0xFF121317),
    val gunmetal: Color = Color(0xFF2A2C33),
    val steel: Color = Color(0xFF5D616B),
    val steelLight: Color = Color(0xFF9AA0AB),
    val steelHigh: Color = Color(0xFFD5D9E0)
)

const val DEFAULT_ACCENT_HEX = "#59e59c"

val AccentPresets: List<Pair<String, String>> = listOf(
    "Emerald" to "#59e59c",
    "Brass" to "#e4ba75",
    "Arc Cyan" to "#3bd4ff",
    "Crimson" to "#ff4d5e",
    "Ultraviolet" to "#a77bff",
    "Steel" to "#9aa0ab"
)

private val BaseDoomPalette = DoomPalette()

/**
 * Re-derives the hue-linked palette from a user-selected accent hex,
 * preserving brightness/saturation ratios exactly like gui/theme.py:apply_ui_accent.
 */
fun deriveDoomPalette(accentHex: String): DoomPalette {
    val clean = accentHex.trim()
    val parsed = runCatching { AndroidColor.parseColor(clean) }.getOrNull() ?: return BaseDoomPalette
    if (clean.equals(DEFAULT_ACCENT_HEX, ignoreCase = true)) return BaseDoomPalette

    val baseHsv = FloatArray(3)
    val accHsv = FloatArray(3)
    AndroidColor.colorToHSV(0xFF59E59C.toInt(), baseHsv)
    AndroidColor.colorToHSV(parsed, accHsv)
    val hueDelta = accHsv[0] - baseHsv[0]
    val desaturate = accHsv[1] < 0.08f

    fun shift(color: Color): Color {
        val hsv = FloatArray(3)
        val argb = AndroidColor.argb(
            (color.alpha * 255).toInt(),
            (color.red * 255).toInt(),
            (color.green * 255).toInt(),
            (color.blue * 255).toInt()
        )
        AndroidColor.colorToHSV(argb, hsv)
        hsv[0] = (hsv[0] + hueDelta + 360f) % 360f
        if (desaturate) hsv[1] = hsv[1] * 0.15f
        return Color(AndroidColor.HSVToColor(hsv))
    }

    return BaseDoomPalette.copy(
        bg = shift(BaseDoomPalette.bg),
        panel = shift(BaseDoomPalette.panel),
        panel2 = shift(BaseDoomPalette.panel2),
        border = shift(BaseDoomPalette.border),
        borderB = shift(BaseDoomPalette.borderB),
        borderA = shift(BaseDoomPalette.borderA),
        pri = shift(BaseDoomPalette.pri),
        priDim = shift(BaseDoomPalette.priDim),
        priGhost = shift(BaseDoomPalette.priGhost),
        dark = shift(BaseDoomPalette.dark),
        barBg = shift(BaseDoomPalette.barBg)
    )
}

val LocalDoomPalette = staticCompositionLocalOf { BaseDoomPalette }

val DoomTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Light,
        fontSize = 32.sp,
        lineHeight = 36.sp,
        letterSpacing = 3.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = 2.sp
    ),
    titleMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 1.4.sp
    ),
    titleSmall = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 1.6.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 15.sp
    ),
    labelLarge = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 1.2.sp
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        letterSpacing = 1.1.sp
    )
)

val DoomShapes = Shapes(
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(4.dp),
    large = RoundedCornerShape(8.dp)
)

@Composable
fun DoctorDoomTheme(
    accentHex: String = DEFAULT_ACCENT_HEX,
    content: @Composable () -> Unit
) {
    val palette = deriveDoomPalette(accentHex)
    val colorScheme = darkColorScheme(
        primary = palette.pri,
        onPrimary = palette.dark,
        primaryContainer = palette.priGhost,
        onPrimaryContainer = palette.pri,
        secondary = palette.acc2,
        onSecondary = palette.dark,
        secondaryContainer = palette.panel2,
        onSecondaryContainer = palette.acc2,
        tertiary = palette.acc,
        onTertiary = palette.dark,
        background = palette.bg,
        onBackground = palette.text,
        surface = palette.panel,
        onSurface = palette.text,
        surfaceVariant = palette.panel2,
        onSurfaceVariant = palette.textMed,
        outline = palette.borderB,
        outlineVariant = palette.border,
        error = palette.red,
        onError = palette.white
    )

    CompositionLocalProvider(LocalDoomPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = DoomTypography,
            shapes = DoomShapes,
            content = content
        )
    }
}
