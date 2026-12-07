package app.aibrowser.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable

/**
 * AIBrowser 全局主题，跟随系统明暗。固定品牌配色，不使用壁纸动态取色，
 * 以保证状态色与对比度在所有设备上一致。窗口与系统栏样式由宿主 Activity 负责。
 */
@Composable
fun AIBrowserTheme(content: @Composable () -> Unit) {
    AIBrowserTheme(darkTheme = isSystemInDarkTheme(), content = content)
}

/** 显式指定明暗，供截图、预览与 UI 测试使用。 */
@Composable
fun AIBrowserTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val reducedMotion = rememberSystemReducedMotion()
    CompositionLocalProvider(
        LocalAIBrowserColors provides if (darkTheme) DarkExtendedColors else LightExtendedColors,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = AIBrowserTypography,
            shapes = AIBrowserShapes,
            content = content,
        )
    }
}

/** 读取主题扩展值：`AIBrowserTheme.colors.warning`、`AIBrowserTheme.reducedMotion`。 */
object AIBrowserTheme {
    val colors: AIBrowserColors
        @Composable
        @ReadOnlyComposable
        get() = LocalAIBrowserColors.current

    val reducedMotion: Boolean
        @Composable
        @ReadOnlyComposable
        get() = LocalReducedMotion.current
}
