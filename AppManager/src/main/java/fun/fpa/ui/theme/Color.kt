package `fun`.fpa.ui.theme

import androidx.compose.ui.graphics.Color

/** 品牌色：青绿系，贴近 FPA 图标。 */
internal val FpaGreen = Color(0xFF00BFA5)
internal val FpaGreenDark = Color(0xFF00897B)
internal val FpaBlue = Color(0xFF2F80ED)
internal val FpaAmber = Color(0xFFF2A03D)

internal val LightScheme = androidx.compose.material3.lightColorScheme(
    primary = FpaGreenDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB2F2E8),
    onPrimaryContainer = Color(0xFF00251F),
    secondary = FpaBlue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E4FF),
    onSecondaryContainer = Color(0xFF001B3D),
    tertiary = FpaAmber,
    onTertiary = Color.White,
    surface = Color(0xFFF7FAF9),
    surfaceVariant = Color(0xFFDCE5E2),
)

/** 暗色主色：比亮色略亮一档，深底上更通透。 */
internal val DarkPrimary = Color(0xFF5CDBC8)

internal val DarkScheme = androidx.compose.material3.darkColorScheme(
    primary = DarkPrimary,
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF005046),
    onPrimaryContainer = Color(0xFFB2F2E8),
    secondary = Color(0xFFA9C7FF),
    onSecondary = Color(0xFF002F65),
    secondaryContainer = Color(0xFF00458F),
    onSecondaryContainer = Color(0xFFD6E4FF),
    tertiary = Color(0xFFFFD7A8),
    onTertiary = Color(0xFF482503),
    surface = Color(0xFF0E1513),
    surfaceVariant = Color(0xFF3F4946),
)
