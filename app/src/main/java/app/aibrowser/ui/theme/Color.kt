package app.aibrowser.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/*
 * AIBrowser 视觉色板（明暗双主题，固定品牌色系以保证跨设备对比度稳定）：
 * - 普通文本对比度 ≥ 4.5:1，图形/图标与焦点环 ≥ 3:1。
 * - 状态色始终配合不同形状图形或文字表意。
 */

private val LightCanvas = Color(0xFFF4F6F4)
private val LightInk = Color(0xFF141D1B)
private val BrandJade = Color(0xFF19695B)

private val DarkCanvas = Color(0xFF0E1413)
private val DarkInk = Color(0xFFEAF0ED)
private val BrandMint = Color(0xFF78D6BE)

internal val LightColors: ColorScheme = lightColorScheme(
    primary = BrandJade,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCF1EA),
    onPrimaryContainer = Color(0xFF08332B),
    inversePrimary = BrandMint,
    secondary = Color(0xFF48615A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3ECE9),
    onSecondaryContainer = Color(0xFF14322B),
    tertiary = Color(0xFF4A5596),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE7E9FA),
    onTertiaryContainer = Color(0xFF1B2358),
    background = LightCanvas,
    onBackground = LightInk,
    surface = LightCanvas,
    onSurface = LightInk,
    surfaceVariant = Color(0xFFE6ECE9),
    onSurfaceVariant = Color(0xFF505D59),
    surfaceTint = BrandJade,
    inverseSurface = Color(0xFF232E2B),
    inverseOnSurface = Color(0xFFEFF4F1),
    error = Color(0xFFB92B27),
    onError = Color.White,
    errorContainer = Color(0xFFFBE9E8),
    onErrorContainer = Color(0xFF53100E),
    outline = Color(0xFF788480),
    outlineVariant = Color(0xFFE0E6E3),
    scrim = Color.Black,
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFDDE3DF),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAF8),
    surfaceContainer = Color(0xFFECEFED),
    surfaceContainerHigh = Color(0xFFE4E9E6),
    surfaceContainerHighest = Color(0xFFDCE2DF),
)

internal val DarkColors: ColorScheme = darkColorScheme(
    primary = BrandMint,
    onPrimary = Color(0xFF03352B),
    primaryContainer = Color(0xFF12483E),
    onPrimaryContainer = Color(0xFFB6F2E2),
    inversePrimary = BrandJade,
    secondary = Color(0xFFA8C4BC),
    onSecondary = Color(0xFF17312B),
    secondaryContainer = Color(0xFF253833),
    onSecondaryContainer = Color(0xFFD2EAE3),
    tertiary = Color(0xFFB8C0FF),
    onTertiary = Color(0xFF1F275C),
    tertiaryContainer = Color(0xFF2C3366),
    onTertiaryContainer = Color(0xFFE3E6FF),
    background = DarkCanvas,
    onBackground = DarkInk,
    surface = DarkCanvas,
    onSurface = DarkInk,
    surfaceVariant = Color(0xFF25302D),
    onSurfaceVariant = Color(0xFF9EACA7),
    surfaceTint = BrandMint,
    inverseSurface = DarkInk,
    inverseOnSurface = Color(0xFF1D2624),
    error = Color(0xFFF49B97),
    onError = Color(0xFF5B110E),
    errorContainer = Color(0xFF5A1A18),
    onErrorContainer = Color(0xFFFADAD8),
    outline = Color(0xFF788580),
    outlineVariant = Color(0xFF283330),
    scrim = Color.Black,
    surfaceBright = Color(0xFF2E3A36),
    surfaceDim = DarkCanvas,
    surfaceContainerLowest = Color(0xFF0B100F),
    surfaceContainerLow = Color(0xFF141B19),
    surfaceContainer = Color(0xFF1B2422),
    surfaceContainerHigh = Color(0xFF232D2A),
    surfaceContainerHighest = Color(0xFF2C3834),
)

/**
 * 产品扩展语义色：分组卡片表面、柔和细描边、连接状态色与键盘焦点环。
 */
@Immutable
data class AIBrowserColors(
    val isDark: Boolean,
    val card: Color,
    val cardBorder: Color,
    val divider: Color,
    val ready: Color,
    val onReady: Color,
    val readyContainer: Color,
    val onReadyContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val focusRing: Color,
)

internal val LightExtendedColors = AIBrowserColors(
    isDark = false,
    card = Color.White,
    cardBorder = Color(0xFFE3E8E5),
    divider = Color(0xFFEBEFED),
    ready = Color(0xFF177347),
    onReady = Color.White,
    readyContainer = Color(0xFFE2F4EA),
    onReadyContainer = Color(0xFF0C4227),
    warning = Color(0xFF9A5700),
    warningContainer = Color(0xFFFEF1D8),
    onWarningContainer = Color(0xFF4E2C00),
    focusRing = Color(0xFF0E60CC),
)

internal val DarkExtendedColors = AIBrowserColors(
    isDark = true,
    card = Color(0xFF161E1C),
    cardBorder = Color(0xFF25302D),
    divider = Color(0xFF222C29),
    ready = Color(0xFF6CE09C),
    onReady = Color(0xFF03371B),
    readyContainer = Color(0xFF143B25),
    onReadyContainer = Color(0xFFB6F3CE),
    warning = Color(0xFFF4BE64),
    warningContainer = Color(0xFF46310A),
    onWarningContainer = Color(0xFFFDE0AE),
    focusRing = Color(0xFF89B4F8),
)

val LocalAIBrowserColors = staticCompositionLocalOf { LightExtendedColors }
