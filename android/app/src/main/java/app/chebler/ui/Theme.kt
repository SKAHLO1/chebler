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

/** Fixed palette from the PRD; dynamic wallpaper colour is never used. */
object Cb {
    val Paper = Color(0xFFFFFAFB)
    val Ink = Color(0xFF201619)
    val Muted = Color(0xFF625459)
    val Cherry = Color(0xFFCF003C)
    val Pressed = Color(0xFF94002B)
    val Candy = Color(0xFFFFD6E3)
    val Border = Color(0xFFE4CAD2)
    val Error = Color(0xFF800823)
    val Wash = Color(0xFFF3EAEE)
    // Dark-theme counterparts keeping the same hues with readable contrast.
    val NightPaper = Color(0xFF1A1214)
    val NightInk = Color(0xFFF7EEF1)
    val NightMuted = Color(0xFFC9B6BD)
    val NightBorder = Color(0xFF4A3439)
    val NightCandy = Color(0xFF4D1A2A)
    val NightCherry = Color(0xFFFF5C84)
}

data class CbColors(val paper: Color, val ink: Color, val muted: Color, val accent: Color, val candy: Color, val border: Color, val error: Color, val wash: Color)

val LocalCb = staticCompositionLocalOf { CbColors(Cb.Paper, Cb.Ink, Cb.Muted, Cb.Cherry, Cb.Candy, Cb.Border, Cb.Error, Cb.Wash) }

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
    val cb = if (dark) CbColors(Cb.NightPaper, Cb.NightInk, Cb.NightMuted, Cb.NightCherry, Cb.NightCandy, Cb.NightBorder, Color(0xFFFF8FA6), Color(0xFF2A1D21))
    else CbColors(Cb.Paper, Cb.Ink, Cb.Muted, Cb.Cherry, Cb.Candy, Cb.Border, Cb.Error, Cb.Wash)
    val scheme = if (dark) darkColorScheme(primary = Cb.NightInk, onPrimary = Cb.NightPaper, secondary = Cb.NightCherry, background = Cb.NightPaper,
        surface = Cb.NightPaper, onBackground = Cb.NightInk, onSurface = Cb.NightInk, error = cb.error, outline = Cb.NightBorder)
    else lightColorScheme(primary = Cb.Ink, onPrimary = Cb.Paper, secondary = Cb.Cherry, background = Cb.Paper, surface = Cb.Paper,
        onBackground = Cb.Ink, onSurface = Cb.Ink, error = Cb.Error, outline = Cb.Border, surfaceVariant = Cb.Wash)
    androidx.compose.runtime.CompositionLocalProvider(LocalCb provides cb) {
        MaterialTheme(colorScheme = scheme, typography = Typography(bodyLarge = CbType.body, bodyMedium = CbType.small), content = content)
    }
}
