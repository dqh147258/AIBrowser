package app.aibrowser.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

internal val AIBrowserShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/** 全应用共享布局常量。 */
object AIBrowserDimens {
    val ScreenPadding = 16.dp
    val ItemSpacing = 10.dp
    val SectionSpacing = 18.dp
    val CornerRadius = 18.dp
    val MinTouchTarget = 48.dp
    val MaxFormWidth = 640.dp
    val MaxHomeWidth = 860.dp

    /** 首页紧凑网格最小列宽；360dp 屏幕两列，大屏自动扩展至三/四列。 */
    val GridMinCellWidth = 152.dp
}
