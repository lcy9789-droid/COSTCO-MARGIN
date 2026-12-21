package com.costcomargin.hunter.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.roundToInt

object BrandColors {
    val DaangnOrange = Color(0xFFFF6F0F)
    val DaangnSoft = Color(0xFFFFF1E8)
    val NaverGreen = Color(0xFF03C75A)
    val NaverSoft = Color(0xFFE7FAEF)
    val CostcoBlue = Color(0xFF005DAA)
    val CostcoRed = Color(0xFFE31837)
    val DangerRed = Color(0xFFE03131)
    val DangerSoft = Color(0xFFFFEBEB)
    val AmberCaution = Color(0xFF9C6500)
    val AmberBg = Color(0xFFFFF9DB)
    val AmberBorder = Color(0xFFFFD43B)
    val LiqBlue = Color(0xFF3B82F6)
}

private val LightScheme = lightColorScheme(
    primary = BrandColors.DaangnOrange,
    onPrimary = Color.White,
    secondary = BrandColors.NaverGreen,
    onSecondary = Color.White,
    tertiary = BrandColors.CostcoBlue,
    background = Color(0xFFF6F7F9),
    surface = Color.White,
    surfaceVariant = Color(0xFFF0F2F5),
    onBackground = Color(0xFF191F28),
    onSurface = Color(0xFF191F28),
    onSurfaceVariant = Color(0xFF5C6470),
    outlineVariant = Color(0xFFE5E8EB),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFFF8533),
    onPrimary = Color(0xFF1F0C00),
    secondary = Color(0xFF20DF73),
    onSecondary = Color(0xFF00240E),
    tertiary = Color(0xFF7DD3FC),
    background = Color(0xFF111317),
    surface = Color(0xFF1B1E24),
    surfaceVariant = Color(0xFF252932),
    onBackground = Color(0xFFF2F4F6),
    onSurface = Color(0xFFF2F4F6),
    onSurfaceVariant = Color(0xFFAEB5C0),
    outlineVariant = Color(0xFF2E333D),
)

@Composable
fun CostcoMarginTheme(content: @Composable () -> Unit) {
    val scheme = if (isSystemInDarkTheme()) DarkScheme else LightScheme
    MaterialTheme(colorScheme = scheme, content = content)
}

fun formatWon(amount: Int): String = "${"%,d".format(amount)}원"

fun formatSignedWon(amount: Int): String = (if (amount > 0) "+" else "") + formatWon(amount)

fun compactCount(num: Int): String {
    val n = max(0, num)
    return when {
        n >= 10000 -> "${"%.1f".format(n / 10000.0).removeSuffix(".0")}만"
        n >= 1000 -> "${"%.1f".format(n / 1000.0).removeSuffix(".0")}천"
        else -> "%,d".format(n)
    }
}

fun gradeBadgeLabel(grade: String): String = when (grade) {
    "S" -> "🔥 S급 꿀매"
    "A" -> "👍 A급 추천"
    "B" -> "👀 B급 관심"
    else -> "C급"
}
