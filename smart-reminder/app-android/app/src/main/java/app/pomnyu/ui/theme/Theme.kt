package app.pomnyu.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.pomnyu.R

/*
 * Дизайн-система «Помню»: глубокий бирюзовый (спокойствие, «всё под контролем») + коралловый акцент
 * только для того, что требует действия сейчас («пора выходить»). Контраст текста ≥ 4.5:1.
 */
val Teal = Color(0xFF0E5A57)
val TealLight = Color(0xFF8ED1CB)
val Coral = Color(0xFFFF5A4E)
val CoralDark = Color(0xFFB3261E)
val Amber = Color(0xFFF2A93B)
val Mint = Color(0xFF2F9E44)

val Onest = FontFamily(
    Font(R.font.onest_regular, FontWeight.Normal),
    Font(R.font.onest_medium, FontWeight.Medium),
    Font(R.font.onest_semibold, FontWeight.SemiBold),
    Font(R.font.onest_bold, FontWeight.Bold)
)
val Unbounded = FontFamily(Font(R.font.unbounded_semibold, FontWeight.SemiBold))

private val Light = lightColorScheme(
    primary = Teal, onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEBE7), onPrimaryContainer = Color(0xFF00201E),
    secondary = Color(0xFF4A635F), onSecondary = Color.White,
    secondaryContainer = Color(0xFFCCE8E2), onSecondaryContainer = Color(0xFF05201C),
    tertiary = CoralDark, onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFDAD5), onTertiaryContainer = Color(0xFF410001),
    background = Color(0xFFF7FAF9), onBackground = Color(0xFF161D1C),
    surface = Color(0xFFF7FAF9), onSurface = Color(0xFF161D1C),
    surfaceVariant = Color(0xFFDAE5E2), onSurfaceVariant = Color(0xFF3F4947),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF1F5F4),
    surfaceContainer = Color(0xFFEBF0EE), surfaceContainerHigh = Color(0xFFE5EAE9), surfaceContainerHighest = Color(0xFFDFE4E3),
    outline = Color(0xFF6F7977), outlineVariant = Color(0xFFBEC9C6),
    error = Color(0xFFBA1A1A)
)

private val Dark = darkColorScheme(
    primary = TealLight, onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF00504C), onPrimaryContainer = Color(0xFFAAF0E9),
    secondary = Color(0xFFB1CCC6), onSecondary = Color(0xFF1C3531),
    secondaryContainer = Color(0xFF334B47), onSecondaryContainer = Color(0xFFCCE8E2),
    tertiary = Color(0xFFFFB4AA), onTertiary = Color(0xFF690003),
    tertiaryContainer = Color(0xFF93000A), onTertiaryContainer = Color(0xFFFFDAD5),
    background = Color(0xFF0E1514), onBackground = Color(0xFFDDE4E2),
    surface = Color(0xFF0E1514), onSurface = Color(0xFFDDE4E2),
    surfaceVariant = Color(0xFF3F4947), onSurfaceVariant = Color(0xFFBEC9C6),
    surfaceContainerLowest = Color(0xFF09100F), surfaceContainerLow = Color(0xFF161D1C),
    surfaceContainer = Color(0xFF1A2120), surfaceContainerHigh = Color(0xFF252B2A), surfaceContainerHighest = Color(0xFF2F3635),
    outline = Color(0xFF889391), outlineVariant = Color(0xFF3F4947)
)

private val base = Typography()
private fun TextStyle.o(w: FontWeight? = null) = copy(fontFamily = Onest, fontWeight = w ?: fontWeight)
val AppType = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = Unbounded, fontWeight = FontWeight.SemiBold),
    displayMedium = base.displayMedium.copy(fontFamily = Unbounded, fontWeight = FontWeight.SemiBold),
    displaySmall = base.displaySmall.copy(fontFamily = Unbounded, fontWeight = FontWeight.SemiBold, fontSize = 30.sp),
    headlineLarge = base.headlineLarge.copy(fontFamily = Unbounded, fontWeight = FontWeight.SemiBold, fontSize = 26.sp),
    headlineMedium = base.headlineMedium.copy(fontFamily = Unbounded, fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    headlineSmall = base.headlineSmall.copy(fontFamily = Unbounded, fontWeight = FontWeight.SemiBold, fontSize = 19.sp),
    titleLarge = base.titleLarge.o(FontWeight.SemiBold),
    titleMedium = base.titleMedium.o(FontWeight.SemiBold),
    titleSmall = base.titleSmall.o(FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.o().copy(lineHeight = 24.sp),
    bodyMedium = base.bodyMedium.o().copy(lineHeight = 21.sp),
    bodySmall = base.bodySmall.o(),
    labelLarge = base.labelLarge.o(FontWeight.SemiBold),
    labelMedium = base.labelMedium.o(FontWeight.Medium),
    labelSmall = base.labelSmall.o(FontWeight.Medium)
)

@Composable
fun PomnyuTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = AppType, content = content)
}
