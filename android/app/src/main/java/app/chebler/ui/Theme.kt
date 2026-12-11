package app.chebler.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Fixed slate palette from the PRD; dynamic wallpaper colour is never used. */
object Cb {
    val Paper = Color(0xFFFAFBFE)
    val Ink = Color(0xFF202537)
    val Muted = Color(0xFF616269)
    val Slate = Color(0xFF323A4F)
    val Pressed = Color(0xFF232A3D)
    val Mist = Color(0xFFE5E9F4)
    val Border = Color(0xFFD5D9E4)
    val Error = Color(0xFF842F3E)
    val Wash = Color(0xFFF2F4F9)
    val Sheet = Color.White
    /** Page gradient behind the summary (145°, #E5EAF5 → #FAFBFE at 65%). */
    val GradientStart = Color(0xFFE5EAF5)
    /** Dock: opaque light capsule (the translucent variant falls back to this). */
    val Dock = Color(0xFFF1F3F9)
    val DockInk = Color(0xFF515B72)
    val DockInkOn = Color(0xFF232C42)
    val DockGlyphOn = Color(0xFFDCE2EF)
    // Dark-theme counterparts keeping the same hues with readable contrast.
    val NightPaper = Color(0xFF12151F)
    val NightInk = Color(0xFFE9ECF5)
    val NightMuted = Color(0xFFB3B8C6)
    val NightBorder = Color(0xFF353C52)
    val NightMist = Color(0xFF2A3247)
    val NightSlate = Color(0xFFAAB6D6)
}

/** accent = slate (brand, eyebrows, selected outlines); mint = mist selection fill; action = primary fill; sheet = content surface. */
data class CbColors(val paper: Color, val ink: Color, val muted: Color, val accent: Color, val mint: Color, val border: Color, val error: Color, val wash: Color,
                    val action: Color, val onAction: Color, val sheet: Color, val gradientStart: Color,
                    /** Soft fill for grouped rows and cards on the sheet; replaces hairline dividers. */
                    val tile: Color = wash, val tileIcon: Color = Color.White)

private val Light = CbColors(Cb.Paper, Cb.Ink, Cb.Muted, Cb.Slate, Cb.Mist, Cb.Border, Cb.Error, Cb.Wash, Cb.Slate, Color.White, Cb.Sheet, Cb.GradientStart)
private val Night = CbColors(Cb.NightPaper, Cb.NightInk, Cb.NightMuted, Cb.NightSlate, Cb.NightMist, Cb.NightBorder, Color(0xFFF0A3B0), Color(0xFF1A1F2C),
    Cb.NightSlate, Cb.NightPaper, Color(0xFF181C28), Color(0xFF1C2233), tile = Color(0xFF222838), tileIcon = Color(0xFF2D3550))

val LocalCb = staticCompositionLocalOf { Light }

/** True when the system animator scale is 0; motion such as the floating artwork stops. */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Tabular digits for every amount and comparison. */
val Tabular = "tnum"

/** System sans throughout (PRD slate revision); monospace only for addresses and digests. */
object CbType {
    val display = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 27.sp, lineHeight = 31.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.6).sp)
    val title = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    val hero = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = Tabular)
    val body = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 23.sp)
    val small = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 18.sp)
    val eyebrow = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = Tabular)
    val number = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = Tabular)
}

@Composable
fun CheblerTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val cb = if (dark) Night else Light
    val scheme = if (dark) darkColorScheme(primary = cb.action, onPrimary = cb.onAction, secondary = cb.accent, background = cb.paper,
        surface = cb.paper, onBackground = cb.ink, onSurface = cb.ink, error = cb.error, outline = cb.border, surfaceVariant = cb.wash)
    else lightColorScheme(primary = cb.action, onPrimary = cb.onAction, secondary = cb.accent, background = cb.paper, surface = cb.paper,
        onBackground = cb.ink, onSurface = cb.ink, error = cb.error, outline = cb.border, surfaceVariant = cb.wash)
    androidx.compose.runtime.CompositionLocalProvider(LocalCb provides cb) {
        MaterialTheme(colorScheme = scheme, typography = Typography(bodyLarge = CbType.body, bodyMedium = CbType.small), content = content)
    }
}
