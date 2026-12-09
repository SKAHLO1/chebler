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

/** Fixed pine palette from the PRD; dynamic wallpaper colour is never used. */
object Cb {
    val Paper = Color(0xFFF8FAF7)
    val Ink = Color(0xFF162820)
    val Muted = Color(0xFF616269)
    val Pine = Color(0xFF335E52)
    val Pressed = Color(0xFF24473D)
    val Mint = Color(0xFFDFEBE4)
    val Border = Color(0xFFCBD6CF)
    val Error = Color(0xFF842F3E)
    val Wash = Color(0xFFEDF3F0)
    /** Bottom bar, selected tile and the dark artwork backdrop. */
    val NavBar = Color(0xFF213F35)
    val NavSelected = Color(0xFFD8ECE1)
    val NavSelectedInk = Color(0xFF1A392E)
    val NavInk = Color(0xFFF7FFF8)
    val Scene = Color(0xFF17372B)
    // Dark-theme counterparts keeping the same hues with readable contrast.
    val NightPaper = Color(0xFF0F1B17)
    val NightInk = Color(0xFFE8F1EC)
    val NightMuted = Color(0xFFB4BAB7)
    val NightBorder = Color(0xFF34493F)
    val NightMint = Color(0xFF24453A)
    val NightPine = Color(0xFF8FC4B0)
}

/** accent = pine (brand, eyebrows, selected outlines); mint = selection fill; action = primary button fill. */
data class CbColors(val paper: Color, val ink: Color, val muted: Color, val accent: Color, val mint: Color, val border: Color, val error: Color, val wash: Color, val action: Color, val onAction: Color)

private val Light = CbColors(Cb.Paper, Cb.Ink, Cb.Muted, Cb.Pine, Cb.Mint, Cb.Border, Cb.Error, Cb.Wash, Cb.Pine, Color.White)
private val Night = CbColors(Cb.NightPaper, Cb.NightInk, Cb.NightMuted, Cb.NightPine, Cb.NightMint, Cb.NightBorder, Color(0xFFF0A3B0), Color(0xFF17251F), Cb.NightPine, Cb.NightPaper)

val LocalCb = staticCompositionLocalOf { Light }

/** Tabular digits for every amount and comparison. */
val Tabular = "tnum"

object CbType {
    val display = TextStyle(fontFamily = FontFamily.Serif, fontSize = 34.sp, lineHeight = 38.sp, letterSpacing = (-1).sp)
    val title = TextStyle(fontFamily = FontFamily.Serif, fontSize = 23.sp, lineHeight = 28.sp)
    val hero = TextStyle(fontFamily = FontFamily.Serif, fontSize = 40.sp, lineHeight = 46.sp, fontFeatureSettings = Tabular, letterSpacing = (-1.5).sp)
    val body = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 16.sp, lineHeight = 23.sp)
    val small = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 18.sp)
    val eyebrow = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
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
