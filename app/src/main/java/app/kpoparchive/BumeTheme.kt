package app.kpoparchive

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

internal val BumeNavy = Color(0xFF2B2D42)
internal val BumeSlate = Color(0xFF8D99AE)
internal val BumePaper = Color(0xFFEDF2F4)
internal val BumeRed = Color(0xFFEF233C)
internal val BumeCrimson = Color(0xFFD80032)

private val DarkPalette = darkColorScheme(
    primary = Color(0xFFFF8695), onPrimary = BumeNavy,
    primaryContainer = BumeCrimson, onPrimaryContainer = BumePaper,
    secondary = BumeSlate, onSecondary = BumeNavy,
    background = Color(0xFF202233), onBackground = BumePaper,
    surface = BumeNavy, onSurface = BumePaper,
    surfaceVariant = Color(0xFF383B53), onSurfaceVariant = Color(0xFFBCC5D4),
    secondaryContainer = Color(0xFF41465F), onSecondaryContainer = BumePaper,
    outline = BumeSlate, outlineVariant = Color(0xFF454A63),
    error = Color(0xFFFFA2AC), onError = BumeNavy,
)
private val LightPalette = lightColorScheme(
    primary = BumeCrimson, onPrimary = BumePaper,
    primaryContainer = Color(0xFFFFE1E5), onPrimaryContainer = BumeNavy,
    secondary = Color(0xFF526078), onSecondary = BumePaper,
    background = BumePaper, onBackground = BumeNavy,
    surface = Color.White, onSurface = BumeNavy,
    surfaceVariant = Color(0xFFE2E7EF), onSurfaceVariant = Color(0xFF526078),
    secondaryContainer = Color(0xFFDCE2EC), onSecondaryContainer = BumeNavy,
    outline = Color(0xFF66748B), outlineVariant = Color(0xFFCBD2DF),
    error = BumeCrimson, onError = BumePaper,
)

@Composable
internal fun BumeTheme(mode: String, content: @Composable () -> Unit) {
    val dark = when (mode) { "light" -> false; "dark" -> true; else -> isSystemInDarkTheme() }
    val family = FontFamily.SansSerif
    MaterialTheme(
        colorScheme = if (dark) DarkPalette else LightPalette,
        typography = Typography(
            headlineLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 34.sp, letterSpacing = (-1).sp),
            headlineMedium = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = 27.sp, letterSpacing = (-0.6).sp),
            titleLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 21.sp),
            bodyLarge = TextStyle(fontFamily = family, fontSize = 16.sp, lineHeight = 24.sp),
            bodyMedium = TextStyle(fontFamily = family, fontSize = 14.sp, lineHeight = 21.sp),
            labelLarge = TextStyle(fontFamily = family, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
        ), content = content,
    )
}
