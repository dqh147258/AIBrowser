package app.aibrowser.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 首页使用的本地矢量图标。路径数据取自 Material Icons（Apache License 2.0），
 * 直接随代码打包：不依赖 material-icons 构件，也不做任何网络加载。
 * 填充色固定为黑色，实际颜色由 Icon 的 tint 决定。
 */
internal object HomeIcons {
    val Add: ImageVector by lazy { materialIcon("Add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z") }

    val MoreVert: ImageVector by lazy {
        materialIcon(
            "MoreVert",
            "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2z" +
                "M12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z" +
                "M12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        )
    }

    val Edit: ImageVector by lazy {
        materialIcon(
            "Edit",
            "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25z" +
                "M20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0" +
                "l-1.83,1.83 3.75,3.75 1.83,-1.83z",
        )
    }

    val Delete: ImageVector by lazy {
        materialIcon(
            "Delete",
            "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12z" +
                "M19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z",
        )
    }

    val Person: ImageVector by lazy {
        materialIcon(
            "Person",
            "M12,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4 -4,1.79 -4,4 1.79,4 4,4z" +
                "M12,14c-2.67,0 -8,1.34 -8,4v2h16v-2c0,-2.66 -5.33,-4 -8,-4z",
        )
    }

    val People: ImageVector by lazy {
        materialIcon(
            "People",
            "M16,11c1.66,0 2.99,-1.34 2.99,-3S17.66,5 16,5c-1.66,0 -3,1.34 -3,3s1.34,3 3,3z" +
                "M8,11c1.66,0 2.99,-1.34 2.99,-3S9.66,5 8,5C6.34,5 5,6.34 5,8s1.34,3 3,3z" +
                "M8,13c-2.33,0 -7,1.17 -7,3.5L1,19h14v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5z" +
                "M16,13c-0.29,0 -0.62,0.02 -0.97,0.05 1.16,0.84 1.97,1.97 1.97,3.45L17,19h6v-2.5" +
                "c0,-2.33 -4.67,-3.5 -7,-3.5z",
        )
    }

    /** 全代理：所有流量经所选代理。 */
    val Shield: ImageVector by lazy {
        materialIcon("Shield", "M12,1L3,5v6c0,5.55 3.84,10.74 9,12 5.16,-1.26 9,-6.45 9,-12V5l-9,-4z")
    }

    /** 规则分流：先进本机代理，再由规则决定代理、直连或阻断。 */
    val CallSplit: ImageVector by lazy {
        materialIcon(
            "CallSplit",
            "M14,4l2.29,2.29 -2.88,2.88 1.42,1.42 2.88,-2.88L20,10V4z" +
                "M10,4H4v6l2.29,-2.29 4.71,4.7V20h2v-8.41l-5.29,-5.3z",
        )
    }

    val ChevronRight: ImageVector by lazy {
        materialIcon("ChevronRight", "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z")
    }

    val Download: ImageVector by lazy {
        materialIcon("Download", "M19,9h-4V3H9v6H5l7,7 7,-7z" + "M5,18v2h14v-2H5z")
    }

    val Warning: ImageVector by lazy {
        materialIcon("Warning", "M1,21h22L12,2 1,21z" + "M13,18h-2v-2h2v2z" + "M13,14h-2v-4h2v4z")
    }

    val Error: ImageVector by lazy {
        materialIcon(
            "Error",
            "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2z" +
                "M13,17h-2v-2h2v2z" + "M13,13h-2V7h2v6z",
        )
    }

    val Apps: ImageVector by lazy {
        materialIcon(
            "Apps",
            "M4,8h4V4H4v4z" + "M10,20h4v-4h-4v4z" + "M4,20h4v-4H4v4z" + "M4,14h4v-4H4v4z" +
                "M10,14h4v-4h-4v4z" + "M16,4v4h4V4h-4z" + "M10,8h4V4h-4v4z" + "M16,14h4v-4h-4v4z" +
                "M16,20h4v-4h-4v4z",
        )
    }
}

private fun materialIcon(name: String, pathData: String): ImageVector =
    ImageVector.Builder(
        name = "AIBrowser.$name",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = addPathNodes(pathData),
        fill = SolidColor(Color.Black),
    ).build()
