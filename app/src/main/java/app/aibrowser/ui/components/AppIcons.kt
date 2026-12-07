package app.aibrowser.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 全应用统一的本地 24dp 矢量图标库。
 * 直接以 Path 数据内嵌打包，无 material-icons-extended 体积开销，无任何网络请求。
 */
internal object AppIcons {
    val ArrowBack: ImageVector by lazy {
        vector("ArrowBack", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z")
    }

    val Add: ImageVector by lazy {
        vector("Add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
    }

    val Close: ImageVector by lazy {
        vector(
            "Close",
            "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z",
        )
    }

    val MoreVert: ImageVector by lazy {
        vector(
            "MoreVert",
            "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2z" +
                "M12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z" +
                "M12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        )
    }

    val Edit: ImageVector by lazy {
        vector(
            "Edit",
            "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25z" +
                "M20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0" +
                "l-1.83,1.83 3.75,3.75 1.83,-1.83z",
        )
    }

    val Delete: ImageVector by lazy {
        vector(
            "Delete",
            "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12z" +
                "M8,9h8v10H8V9z" +
                "M15.5,4l-1,-1h-5l-1,1H5v2h14V4h-3.5z",
        )
    }

    val ClearData: ImageVector by lazy {
        vector(
            "ClearData",
            "M19.36,2.72L20.78,4.14 15.06,9.85c1.75,1.54 1.88,4.18 0.31,5.88L10.12,21H3v-2h3.8" +
                "l-2.12,-2.12c-1.56,-1.56 -1.56,-4.09 0,-5.66l3.54,-3.54c1.7,-1.57 4.34,-1.44 5.88,0.31" +
                "L19.36,2.72z" +
                "M9.64,9.1L6.1,12.64c-0.78,0.78 -0.78,2.05 0,2.83L9.29,18.66L13.95,14" +
                "c0.78,-0.78 0.78,-2.05 0,-2.83L12.47,9.69c-0.78,-0.78 -2.05,-0.78 -2.83,-0.59z",
        )
    }

    val People: ImageVector by lazy {
        vector(
            "People",
            "M16,11c1.66,0 2.99,-1.34 2.99,-3S17.66,5 16,5c-1.66,0 -3,1.34 -3,3s1.34,3 3,3z" +
                "M8,11c1.66,0 2.99,-1.34 2.99,-3S9.66,5 8,5C6.34,5 5,6.34 5,8s1.34,3 3,3z" +
                "M8,13c-2.33,0 -7,1.17 -7,3.5L1,19h14v-2.5c0,-2.33 -4.67,-3.5 -7,-3.5z" +
                "M16,13c-0.29,0 -0.62,0.02 -0.97,0.05 1.16,0.84 1.97,1.97 1.97,3.45L17,19h6v-2.5" +
                "c0,-2.33 -4.67,-3.5 -7,-3.5z",
        )
    }

    val Shield: ImageVector by lazy {
        vector(
            "Shield",
            "M12,2L4,5v6.09c0,5.05 3.41,9.76 8,10.91 4.59,-1.15 8,-5.86 8,-10.91V5l-8,-3z" +
                "M18,11.09c0,4 -2.55,7.7 -6,8.83 -3.45,-1.13 -6,-4.82 -6,-8.83V6.31l6,-2.25 6,2.25v4.78z",
        )
    }

    val CallSplit: ImageVector by lazy {
        vector(
            "CallSplit",
            "M14,4l2.29,2.29 -2.88,2.88 1.42,1.42 2.88,-2.88L20,10V4z" +
                "M10,4H4v6l2.29,-2.29 4.71,4.7V20h2v-8.41l-5.29,-5.3z",
        )
    }

    val ChevronRight: ImageVector by lazy {
        vector("ChevronRight", "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z")
    }

    val Check: ImageVector by lazy {
        vector("Check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z")
    }

    val Download: ImageVector by lazy {
        vector("Download", "M19,9h-4V3H9v6H5l7,7 7,-7zM5,18v2h14v-2H5z")
    }

    val Warning: ImageVector by lazy {
        vector("Warning", "M1,21h22L12,2 1,21zM13,18h-2v-2h2v2zM13,14h-2v-4h2v4z")
    }

    val Error: ImageVector by lazy {
        vector(
            "Error",
            "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2z" +
                "M13,17h-2v-2h2v2zM13,13h-2V7h2v6z",
        )
    }

    val Info: ImageVector by lazy {
        vector(
            "Info",
            "M11,7h2v2h-2zM11,11h2v6h-2z" +
                "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2z" +
                "M12,20c-4.41,0 -8,-3.59 -8,-8s3.59,-8 8,-8 8,3.59 8,8 -3.59,8 -8,8z",
        )
    }

    val Apps: ImageVector by lazy {
        vector(
            "Apps",
            "M4,8h4V4H4v4zM10,20h4v-4h-4v4zM4,20h4v-4H4v4zM4,14h4v-4H4v4z" +
                "M10,14h4v-4h-4v4zM16,4v4h4V4h-4zM10,8h4V4h-4v4zM16,14h4v-4h-4v4zM16,20h4v-4h-4v4z",
        )
    }

    val Refresh: ImageVector by lazy {
        vector(
            "Refresh",
            "M17.65,6.35C16.2,4.9 14.21,4 12,4c-4.42,0 -7.99,3.58 -7.99,8s3.57,8 7.99,8" +
                "c3.73,0 6.84,-2.55 7.73,-6h-2.08c-0.82,2.33 -3.04,4 -5.65,4 -3.31,0 -6,-2.69 -6,-6" +
                "s2.69,-6 6,-6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4l-2.35,2.35z",
        )
    }

    val Paste: ImageVector by lazy {
        vector(
            "Paste",
            "M19,2h-4.18C14.4,0.84 13.3,0 12,0S9.6,0.84 9.18,2H5c-1.1,0 -2,0.9 -2,2v16" +
                "c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2z" +
                "M12,2c0.55,0 1,0.45 1,1s-0.45,1 -1,1 -1,-0.45 -1,-1 0.45,-1 1,-1z" +
                "M19,20H5V4h2v3h10V4h2v16z",
        )
    }

    val FileOpen: ImageVector by lazy {
        vector(
            "FileOpen",
            "M14,2H6c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V8l-6,-6z" +
                "M18,20H6V4h7v5h5v11z",
        )
    }

    /** 相机扫码：取景四角 + 扫描横线。 */
    val QrScanner: ImageVector by lazy {
        vector(
            "QrScanner",
            "M3,5v4h2V5h4V3H5c-1.1,0 -2,0.9 -2,2z" +
                "M5,15H3v4c0,1.1 0.9,2 2,2h4v-2H5v-4z" +
                "M19,19h-4v2h4c1.1,0 2,-0.9 2,-2v-4h-2v4z" +
                "M19,3h-4v2h4v4h2V5c0,-1.1 -0.9,-2 -2,-2z" +
                "M5,11h14v2H5z",
        )
    }

    /** 二维码图片：相册图框 + 山峰轮廓，与相机扫码清晰区分。 */
    val QrImage: ImageVector by lazy {
        vector(
            "QrImage",
            "M19,5v14H5V5h14m0,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5" +
                "c0,-1.1 -0.9,-2 -2,-2z" +
                "M14.14,11.86l-3,3.87L9,13.14 6,17h12l-3.86,-5.14z",
        )
    }

    val Tune: ImageVector by lazy {
        vector(
            "Tune",
            "M3,17v2h6v-2H3zM3,5v2h10V5H3zM13,21v-2h8v-2h-8v-2h-2v6h2z" +
                "M7,9v2H3v2h4v2h2V9H7zM21,13v-2H11v2h10zM15,9h2V7h4V5h-4V3h-2v6z",
        )
    }

    val Search: ImageVector by lazy {
        vector(
            "Search",
            "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3" +
                "S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99" +
                "L20.49,19l-4.99,-5z" +
                "M9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z",
        )
    }

    val Locate: ImageVector by lazy {
        vector(
            "Locate",
            "M12,8c-2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4 -1.79,-4 -4,-4z" +
                "M20.94,11c-0.46,-4.17 -3.77,-7.48 -7.94,-7.94V1h-2v2.06C6.83,3.52 3.52,6.83 3.06,11" +
                "H1v2h2.06c0.46,4.17 3.77,7.48 7.94,7.94V23h2v-2.06c4.17,-0.46 7.48,-3.77 7.94,-7.94" +
                "H23v-2h-2.06z" +
                "M12,19c-3.87,0 -7,-3.13 -7,-7s3.13,-7 7,-7 7,3.13 7,7 -3.13,7 -7,7z",
        )
    }

    val Globe: ImageVector by lazy {
        vector(
            "Globe",
            "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2z" +
                "M11,19.93c-3.95,-0.49 -7,-3.85 -7,-7.93 0,-0.62 0.08,-1.21 0.21,-1.79L9,15v1" +
                "c0,1.1 0.9,2 2,2v1.93z" +
                "M17.9,17.39c-0.26,-0.81 -1,-1.39 -1.9,-1.39h-1v-3c0,-0.55 -0.45,-1 -1,-1H8v-2h2" +
                "c0.55,0 1,-0.45 1,-1V7h2c1.1,0 2,-0.9 2,-2v-0.41c2.93,1.19 5,4.06 5,7.41" +
                " 0,2.08 -0.8,3.97 -2.1,5.39z",
        )
    }

    val Hourglass: ImageVector by lazy {
        vector(
            "Hourglass",
            "M6,2v6l4,4 -4,4v6h12v-6l-4,-4 4,-4V2H6z" +
                "M16,16.5V20H8v-3.5l4,-4 4,4zM12,11.5l-4,-4V4h8v3.5l-4,4z",
        )
    }

    val OpenInNew: ImageVector by lazy {
        vector(
            "OpenInNew",
            "M19,19H5V5h7V3H5c-1.11,0 -2,0.9 -2,2v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2v-7h-2v7z" +
                "M14,3v2h3.59l-9.83,9.83 1.41,1.41L19,6.41V10h2V3h-7z",
        )
    }

    val Pin: ImageVector by lazy {
        vector(
            "Pin",
            "M16,9V4h1c0.55,0 1,-0.45 1,-1s-0.45,-1 -1,-1H7C6.45,2 6,2.45 6,3s0.45,1 1,1h1v5" +
                "c0,1.66 -1.34,3 -3,3v2h5.97v7l1,1 1,-1v-7H19v-2C17.34,12 16,10.66 16,9z",
        )
    }

    private fun vector(name: String, pathData: String): ImageVector =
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
}
