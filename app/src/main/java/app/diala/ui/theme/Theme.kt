package app.diala.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FiberNew
import androidx.compose.material.icons.filled.RemoveCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Brand placeholders — swap these (and res/values/colors.xml, the launcher icon) when brand assets arrive. */
object Brand {
    val Primary = Color(0xFF1F5EFF)
    val PrimaryDark = Color(0xFF8DA9FF)
    val Accent = Color(0xFF00A88E)
}

/** API status colours (never computed in the app): always shown with an icon or text. */
data class StatusStyle(val fg: Color, val bg: Color, val icon: ImageVector)

fun statusStyle(colour: String?, dark: Boolean): StatusStyle = when (colour) {
    "green" -> StatusStyle(if (dark) Color(0xFF7BDCA0) else Color(0xFF1B7F45), if (dark) Color(0xFF173B27) else Color(0xFFE3F6EA), Icons.Filled.CheckCircle)
    "yellow" -> StatusStyle(if (dark) Color(0xFFFFD36B) else Color(0xFF8A5A00), if (dark) Color(0xFF3D3214) else Color(0xFFFFF3D6), Icons.Filled.Warning)
    "red" -> StatusStyle(if (dark) Color(0xFFFF9A8F) else Color(0xFFB3261E), if (dark) Color(0xFF45201C) else Color(0xFFFCE4E1), Icons.Filled.Error)
    "blue" -> StatusStyle(if (dark) Color(0xFF9DB8FF) else Color(0xFF1F4FD1), if (dark) Color(0xFF1C2A4A) else Color(0xFFE6EDFF), Icons.Filled.FiberNew)
    "purple" -> StatusStyle(if (dark) Color(0xFFD7B5FF) else Color(0xFF6A2FB5), if (dark) Color(0xFF33224A) else Color(0xFFF1E7FF), Icons.Filled.AutoAwesome)
    else -> StatusStyle(if (dark) Color(0xFFC4C6CF) else Color(0xFF5C5F67), if (dark) Color(0xFF2B2D33) else Color(0xFFEDEEF2), Icons.Filled.RemoveCircle)
}

private val Light = lightColorScheme(
    primary = Brand.Primary, onPrimary = Color.White, secondary = Brand.Accent,
    background = Color(0xFFFAFBFF), surface = Color.White, surfaceVariant = Color(0xFFF0F2F8),
)
private val Dark = darkColorScheme(
    primary = Brand.PrimaryDark, onPrimary = Color(0xFF0B1A47), secondary = Color(0xFF5FD8C2),
    background = Color(0xFF111318), surface = Color(0xFF16181E), surfaceVariant = Color(0xFF23262E),
)

/** System font: Roboto for Latin, Noto Sans Devanagari (Android's built-in fallback) for Hindi. */
private val Type = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, lineHeight = 30.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp),
)

@Composable
fun DialaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type, content = content)
}
