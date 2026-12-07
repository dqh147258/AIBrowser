package app.aibrowser.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/*
 * 系统默认字体（中文环境为系统 CJK 字体），全部以 sp 定义，自然响应系统字号缩放。
 * 克制紧凑的移动端层级：22sp 页标题、15sp 卡片/行主标题、12-13sp 辅助说明。
 */

private fun TextStyle.zh(size: TextUnit, line: TextUnit, weight: FontWeight = FontWeight.Normal) = copy(
    fontFamily = FontFamily.Default,
    fontSize = size,
    lineHeight = line,
    fontWeight = weight,
    letterSpacing = 0.sp,
)

internal val AIBrowserTypography: Typography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.zh(22.sp, 28.sp, FontWeight.SemiBold),
        titleLarge = base.titleLarge.zh(19.sp, 26.sp, FontWeight.SemiBold),
        titleMedium = base.titleMedium.zh(15.sp, 21.sp, FontWeight.SemiBold),
        titleSmall = base.titleSmall.zh(14.sp, 19.sp, FontWeight.Medium),
        bodyLarge = base.bodyLarge.zh(15.sp, 22.sp),
        bodyMedium = base.bodyMedium.zh(14.sp, 20.sp),
        bodySmall = base.bodySmall.zh(12.sp, 17.sp),
        labelLarge = base.labelLarge.zh(14.sp, 19.sp, FontWeight.Medium),
        labelMedium = base.labelMedium.zh(12.sp, 16.sp, FontWeight.Medium),
        labelSmall = base.labelSmall.zh(11.sp, 15.sp, FontWeight.Medium),
    )
}
