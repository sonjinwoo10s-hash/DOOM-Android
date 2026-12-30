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

val OxaniumFontFamily = FontFamily(
    Font(R.font.oxanium, FontWeight.Normal),
    Font(R.font.oxanium, FontWeight.Medium),
    Font(R.font.oxanium, FontWeight.SemiBold),
    Font(R.font.oxanium, FontWeight.Bold)
)

val OutfitFontFamily = FontFamily(
    Font(R.font.outfit, FontWeight.Light),
    Font(R.font.outfit, FontWeight.Normal),
    Font(R.font.outfit, FontWeight.Medium),
    Font(R.font.outfit, FontWeight.SemiBold),
    Font(R.font.outfit, FontWeight.Bold)
)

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
 * Luxury Obsidian & Electric Cyan design token palette inspired by the DOOM AI Assistant emblem:
 * deep obsidian voids, brushed gunmetal surfaces, crisp titanium typography, controlled cyan bloom,
 * and subtle champagne-gold secondary accents.
 *
 * Keeps legacy field names (`bg`, `panel`, `pri`, `acc2`, etc.) for seamless compatibility across
 * existing screens while adding depth/glass/metallic tokens for layered UI surfaces.
 */
@Immutable
data class DoomPalette(
    val bg: Color = Color(0xFF05080D),           // Deep Obsidian Black
    val panel: Color = Color(0xFF0B111A),        // Graphite Black surface
    val panel2: Color = Color(0xFF111A26),       // Elevated Gunmetal surface
    val border: Color = Color(0xFF1E2D3F),       // Gunmetal hairline border
    val borderB: Color = Color(0xFF2E4963),      // Refined metallic edge
    val borderA: Color = Color(0xFF243A50),      // Ambient bevel edge
    val pri: Color = Color(0xFF00D4FF),          // Electric Cyan primary
    val priDim: Color = Color(0xFF0B8FB3),       // Controlled cyan dim
    val priGhost: Color = Color(0xFF082230),     // Deep cyan tint container
    val acc: Color = Color(0xFF7BE8FF),          // Speaking luminous ice-cyan
    val acc2: Color = Color(0xFFE5B95C),         // Thinking / premium champagne gold
    val green: Color = Color(0xFF12DB93),        // Listening / verified emerald
    val greenDim: Color = Color(0xFF0C6E4D),     // Muted emerald
    val red: Color = Color(0xFFFF4A5E),          // Fault / alert crimson
    val muted: Color = Color(0xFF8C9BB0),        // Dead brushed steel
    val text: Color = Color(0xFFDCE5F0),         // Primary readable titanium body
    val textDim: Color = Color(0xFF71839B),      // Subtle metadata / caption
    val textMed: Color = Color(0xFF9DB0C7),      // Secondary titanium body
    val white: Color = Color(0xFFF4F8FC),        // Titanium White
    val dark: Color = Color(0xFF020408),         // Void black ink on glowing buttons
    val barBg: Color = Color(0xFF142233),        // Track background
    val steelDark: Color = Color(0xFF0E141D),
    val gunmetal: Color = Color(0xFF1F2B3A),
    val steel: Color = Color(0xFF47576C),
    val steelLight: Color = Color(0xFF93A5BC),
    val steelHigh: Color = Color(0xFFD7E2EE),
    // Extended luxury depth, glass, and lighting tokens
    val obsidianVoid: Color = Color(0xFF030509),
    val glassFill: Color = Color(0xD90C131D),
    val glassFillElevated: Color = Color(0xE6121C2A),
    val glassBorder: Color = Color(0x337BE8FF),
    val edgeLight: Color = Color(0x28F4F8FC),
    val innerShadow: Color = Color(0x66000000),
    val metallicTop: Color = Color(0xFF1B2736),
    val metallicBottom: Color = Color(0xFF0B111A),
    val cyanBloom: Color = Color(0x2E00D4FF),
    val shadowColor: Color = Color(0xB3000000)
)

const val DEFAULT_ACCENT_HEX = "#00d4ff"

val AccentPresets: List<Pair<String, String>> = listOf(
    "Arc Cyan" to "#00d4ff",
    "Gold" to "#e5b95c",
    "Emerald" to "#12db93",
    "Titanium" to "#a8bad0",
    "Ultraviolet" to "#9b7bff",
    "Crimson" to "#ff4a5e"
)

private val BaseDoomPalette = DoomPalette()

/**
 * Re-derives the hue-linked obsidian-metallic palette from any user-selected accent hex,
 * preserving contrast, metallic neutrality, and luxury dark depth ratios.
 */
fun deriveDoomPalette(accentHex: String): DoomPalette {
    val clean = accentHex.trim()
    val parsed = runCatching { AndroidColor.parseColor(clean) }.getOrNull() ?: return BaseDoomPalette
    if (clean.equals(DEFAULT_ACCENT_HEX, ignoreCase = true)) return BaseDoomPalette

    val baseHsv = FloatArray(3)
    val accHsv = FloatArray(3)
    AndroidColor.colorToHSV(0xFF00D4FF.toInt(), baseHsv)
    AndroidColor.colorToHSV(parsed, accHsv)
    val hueDelta = accHsv[0] - baseHsv[0]
    val desaturate = accHsv[1] < 0.14f

    fun shift(color: Color, preserveSaturation: Boolean = false): Color {
        val hsv = FloatArray(3)
        val argb = AndroidColor.argb(
            (color.alpha * 255).toInt(),
            (color.red * 255).toInt(),
            (color.green * 255).toInt(),
            (color.blue * 255).toInt()
        )
        AndroidColor.colorToHSV(argb, hsv)
        hsv[0] = (hsv[0] + hueDelta + 360f) % 360f
        if (desaturate && !preserveSaturation) hsv[1] = hsv[1] * 0.14f
        else if (desaturate) hsv[1] = hsv[1] * 0.25f
        val shifted = AndroidColor.HSVToColor((color.alpha * 255).toInt(), hsv)
        return Color(shifted)
    }

    return BaseDoomPalette.copy(
        bg = shift(BaseDoomPalette.bg),
        panel = shift(BaseDoomPalette.panel),
        panel2 = shift(BaseDoomPalette.panel2),
        border = shift(BaseDoomPalette.border),
        borderB = shift(BaseDoomPalette.borderB),
        borderA = shift(BaseDoomPalette.borderA),
        pri = shift(BaseDoomPalette.pri, preserveSaturation = true),
        priDim = shift(BaseDoomPalette.priDim),
        priGhost = shift(BaseDoomPalette.priGhost),
        acc = shift(BaseDoomPalette.acc, preserveSaturation = true),
        dark = shift(BaseDoomPalette.dark),
        barBg = shift(BaseDoomPalette.barBg),
        glassFill = shift(BaseDoomPalette.glassFill),
        glassFillElevated = shift(BaseDoomPalette.glassFillElevated),
        glassBorder = shift(BaseDoomPalette.glassBorder, preserveSaturation = true),
        cyanBloom = shift(BaseDoomPalette.cyanBloom, preserveSaturation = true),
        metallicTop = shift(BaseDoomPalette.metallicTop),
        metallicBottom = shift(BaseDoomPalette.metallicBottom)
    )
}

val LocalDoomPalette = staticCompositionLocalOf { BaseDoomPalette }

val DoomTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = OxaniumFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = 2.8.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = OxaniumFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 21.sp,
        lineHeight = 27.sp,
        letterSpacing = 2.0.sp
    ),
    titleMedium = TextStyle(
        fontFamily = OxaniumFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 1.4.sp
    ),
    titleSmall = TextStyle(
        fontFamily = OxaniumFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 1.5.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.5.sp,
        letterSpacing = 0.1.sp
    ),
    bodySmall = TextStyle(
        fontFamily = OutfitFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.5.sp
    ),
    labelLarge = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
        letterSpacing = 1.1.sp
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.sp,
        lineHeight = 13.sp,
        letterSpacing = 1.0.sp
    )
)

val DoomShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(18.dp)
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
