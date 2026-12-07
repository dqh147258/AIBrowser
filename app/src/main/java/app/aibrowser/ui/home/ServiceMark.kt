package app.aibrowser.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import app.aibrowser.ui.components.firstGlyphOf
import app.aibrowser.ui.components.stableHash
import app.aibrowser.ui.theme.AIBrowserTheme
import java.net.IDN
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 入口卡片的本地抽象识别图形（100% 本地绘制，不加载 favicon 或任何网络资源）。
 * 常见 AI 站点使用本应用原创抽象几何图形；其余站点按域名生成稳定的字母色块。
 */
@Immutable
internal data class ServiceMarkSpec(val style: Style, val glyph: String = "", val tone: Int = 0) {
    enum class Style {
        Chat,
        TwinSpark,
        Sunburst,
        OceanWave,
        Orbital,
        Facet,
        Crescent,
        PrismHex,
        TwinOrb,
        Monogram,
    }
}

internal object ServiceMarks {
    private val Chat = ServiceMarkSpec(ServiceMarkSpec.Style.Chat)
    private val TwinSpark = ServiceMarkSpec(ServiceMarkSpec.Style.TwinSpark)
    private val Sunburst = ServiceMarkSpec(ServiceMarkSpec.Style.Sunburst)
    private val OceanWave = ServiceMarkSpec(ServiceMarkSpec.Style.OceanWave)
    private val Orbital = ServiceMarkSpec(ServiceMarkSpec.Style.Orbital)
    private val Facet = ServiceMarkSpec(ServiceMarkSpec.Style.Facet)
    private val Crescent = ServiceMarkSpec(ServiceMarkSpec.Style.Crescent)
    private val PrismHex = ServiceMarkSpec(ServiceMarkSpec.Style.PrismHex)
    private val TwinOrb = ServiceMarkSpec(ServiceMarkSpec.Style.TwinOrb)

    private val GenericLabels = setOf("www", "m", "chat", "app", "web", "beta", "home", "my", "ai")

    fun forEntry(url: String, title: String): ServiceMarkSpec {
        val host = hostOf(url)
        if (host != null) {
            when {
                matches(host, "chatgpt.com") || host == "chat.openai.com" -> return Chat
                host == "gemini.google.com" || host == "bard.google.com" -> return TwinSpark
                matches(host, "claude.ai") -> return Sunburst
                matches(host, "deepseek.com") -> return OceanWave
                matches(host, "grok.com") || matches(host, "x.ai") -> return Orbital
                matches(host, "perplexity.ai") -> return Facet
                matches(host, "kimi.moonshot.cn") || matches(host, "kimi.ai") -> return Crescent
                matches(host, "qwen.ai") || matches(host, "tongyi.aliyun.com") || matches(host, "qianwen.aliyun.com") -> return PrismHex
                matches(host, "doubao.com") -> return TwinOrb
            }
        }
        val key = host?.let(::brandLabel)?.takeIf { it.isNotBlank() } ?: title.trim()
        return ServiceMarkSpec(
            style = ServiceMarkSpec.Style.Monogram,
            glyph = firstGlyphOf(key),
            tone = stableHash(key) % MonogramTones.size,
        )
    }

    private fun matches(host: String, domain: String): Boolean =
        host == domain || host.endsWith(".$domain")

    fun hostOf(url: String): String? {
        val trimmed = url.trim()
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) return null
        var authority = trimmed.substring(schemeEnd + 3)
        val end = authority.indexOfFirst { it == '/' || it == '?' || it == '#' || it == '\\' }
        if (end >= 0) authority = authority.substring(0, end)
        authority = authority.substringAfterLast('@')
        val host = if (authority.startsWith("[")) {
            authority.substringBefore(']').removePrefix("[")
        } else {
            authority.substringBefore(':')
        }
        return host.trimEnd('.').lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
    }

    fun brandLabel(host: String): String {
        val unicode = runCatching { IDN.toUnicode(host, IDN.ALLOW_UNASSIGNED) }.getOrDefault(host)
        val labels = unicode.split('.').filter { it.isNotEmpty() }
        if (labels.size <= 1) return labels.firstOrNull() ?: unicode
        val candidates = labels.dropLast(1)
        return candidates.firstOrNull { it !in GenericLabels } ?: candidates.last()
    }
}

private val MonogramTones = listOf(
    Color(0xFF1B6E5E),
    Color(0xFF2B5CA8),
    Color(0xFF6B4BB5),
    Color(0xFFB3473C),
    Color(0xFF9C5E08),
    Color(0xFF19758A),
    Color(0xFFA03B6F),
    Color(0xFF476B30),
    Color(0xFF525A99),
    Color(0xFF394C54),
)

/** 纯装饰图形：清空语义避免读屏重复播报字母。 */
@Composable
internal fun ServiceMark(spec: ServiceMarkSpec, size: Dp, modifier: Modifier = Modifier) {
    val tileModifier = modifier
        .size(size)
        .clip(RoundedCornerShape(percent = 28))
        .clearAndSetSemantics { }

    when (spec.style) {
        ServiceMarkSpec.Style.Chat -> {
            val isDark = AIBrowserTheme.colors.isDark
            val top = if (isDark) Color(0xFF2E423D) else Color(0xFF1F342F)
            val bottom = if (isDark) Color(0xFF1E2D29) else Color(0xFF12211E)
            Canvas(tileModifier) { drawChatMark(top, bottom) }
        }

        ServiceMarkSpec.Style.TwinSpark -> Canvas(tileModifier) {
            drawGradientBg(Color(0xFF3A6BE0), Color(0xFF7D55D6))
            val u = this.size.minDimension / 24f
            drawPath(sparkPath(10.3f * u, 13.6f * u, 7.2f * u), Color.White)
            drawPath(sparkPath(17.5f * u, 6.5f * u, 3.3f * u), Color.White.copy(alpha = 0.9f))
        }

        ServiceMarkSpec.Style.Sunburst -> Canvas(tileModifier) {
            drawGradientBg(Color(0xFFD26D44), Color(0xFFAC4E2A))
            val u = this.size.minDimension / 24f
            val cx = 12f * u
            val cy = 12f * u
            for (i in 0 until 8) {
                val angle = i * PI / 4.0
                val inner = 2.6f * u
                val outer = if (i % 2 == 0) 7.4f * u else 5.8f * u
                drawLine(
                    color = Color.White,
                    start = Offset(cx + (cos(angle) * inner).toFloat(), cy + (sin(angle) * inner).toFloat()),
                    end = Offset(cx + (cos(angle) * outer).toFloat(), cy + (sin(angle) * outer).toFloat()),
                    strokeWidth = 1.9f * u,
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(Color.White, radius = 1.6f * u, center = Offset(cx, cy))
        }

        ServiceMarkSpec.Style.OceanWave -> Canvas(tileModifier) {
            drawGradientBg(Color(0xFF2B62CC), Color(0xFF1A4196))
            val u = this.size.minDimension / 24f
            val wave1 = Path().apply {
                moveTo(4.5f * u, 11.2f * u)
                cubicTo(7.5f * u, 6.8f * u, 11f * u, 15.6f * u, 14.5f * u, 10.6f * u)
                cubicTo(16.5f * u, 7.8f * u, 18.2f * u, 9.2f * u, 19.5f * u, 10.4f * u)
            }
            val wave2 = Path().apply {
                moveTo(4.5f * u, 15.6f * u)
                cubicTo(8f * u, 11.8f * u, 11.5f * u, 19.2f * u, 15.2f * u, 14.8f * u)
                cubicTo(17f * u, 12.6f * u, 18.4f * u, 13.8f * u, 19.5f * u, 14.8f * u)
            }
            drawPath(wave1, Color.White, style = Stroke(width = 2.1f * u, cap = StrokeCap.Round))
            drawPath(wave2, Color.White.copy(alpha = 0.78f), style = Stroke(width = 1.8f * u, cap = StrokeCap.Round))
        }

        ServiceMarkSpec.Style.Orbital -> {
            val isDark = AIBrowserTheme.colors.isDark
            val top = if (isDark) Color(0xFF333B44) else Color(0xFF262D35)
            val bottom = if (isDark) Color(0xFF20252C) else Color(0xFF14181E)
            Canvas(tileModifier) {
                drawGradientBg(top, bottom)
                val u = this.size.minDimension / 24f
                drawArc(
                    color = Color.White,
                    startAngle = 25f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = Offset(5.6f * u, 5.6f * u),
                    size = Size(12.8f * u, 12.8f * u),
                    style = Stroke(width = 2.0f * u, cap = StrokeCap.Round),
                )
                drawLine(
                    color = Color.White,
                    start = Offset(7.2f * u, 17.6f * u),
                    end = Offset(17.8f * u, 6.2f * u),
                    strokeWidth = 2.0f * u,
                    cap = StrokeCap.Round,
                )
            }
        }

        ServiceMarkSpec.Style.Facet -> Canvas(tileModifier) {
            drawGradientBg(Color(0xFF1C7E8C), Color(0xFF115460))
            val u = this.size.minDimension / 24f
            val diamond = Path().apply {
                moveTo(12f * u, 4.6f * u)
                lineTo(19.2f * u, 12f * u)
                lineTo(12f * u, 19.4f * u)
                lineTo(4.8f * u, 12f * u)
                close()
            }
            drawPath(diamond, Color.White, style = Stroke(width = 1.8f * u, join = StrokeJoin.Round))
            drawLine(Color.White, Offset(12f * u, 4.8f * u), Offset(12f * u, 19.2f * u), strokeWidth = 1.5f * u)
            drawLine(Color.White.copy(alpha = 0.85f), Offset(5f * u, 12f * u), Offset(19f * u, 12f * u), strokeWidth = 1.5f * u)
        }

        ServiceMarkSpec.Style.Crescent -> Canvas(tileModifier) {
            drawGradientBg(Color(0xFF33428C), Color(0xFF1F295E))
            val u = this.size.minDimension / 24f
            drawArc(
                color = Color.White,
                startAngle = 42f,
                sweepAngle = 238f,
                useCenter = false,
                topLeft = Offset(5.6f * u, 5.6f * u),
                size = Size(12.8f * u, 12.8f * u),
                style = Stroke(width = 2.4f * u, cap = StrokeCap.Round),
            )
            drawCircle(Color.White, radius = 1.7f * u, center = Offset(16.2f * u, 8.2f * u))
        }

        ServiceMarkSpec.Style.PrismHex -> Canvas(tileModifier) {
            drawGradientBg(Color(0xFF674ED1), Color(0xFF4731A3))
            val u = this.size.minDimension / 24f
            val hex = regularHexPath(12f * u, 12f * u, 7.1f * u)
            drawPath(hex, Color.White, style = Stroke(width = 1.9f * u, join = StrokeJoin.Round))
            drawCircle(Color.White, radius = 2.3f * u, center = Offset(12f * u, 12f * u))
        }

        ServiceMarkSpec.Style.TwinOrb -> Canvas(tileModifier) {
            drawGradientBg(Color(0xFF2187CC), Color(0xFF1560A3))
            val u = this.size.minDimension / 24f
            drawCircle(Color.White, radius = 4.9f * u, center = Offset(9.5f * u, 12.6f * u))
            drawCircle(Color.White.copy(alpha = 0.72f), radius = 3.7f * u, center = Offset(15.6f * u, 10.6f * u))
        }

        ServiceMarkSpec.Style.Monogram -> {
            val tone = MonogramTones[spec.tone.coerceIn(0, MonogramTones.lastIndex)]
            val letterSize = with(LocalDensity.current) { (size * 0.44f).toSp() }
            Box(
                tileModifier.background(
                    Brush.linearGradient(listOf(lerp(tone, Color.White, 0.12f), tone)),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = spec.glyph,
                    maxLines = 1,
                    style = TextStyle(
                        color = Color.White,
                        fontSize = letterSize,
                        lineHeight = letterSize,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        lineHeightStyle = LineHeightStyle(
                            alignment = LineHeightStyle.Alignment.Center,
                            trim = LineHeightStyle.Trim.Both,
                        ),
                    ),
                )
            }
        }
    }
}

private fun DrawScope.drawGradientBg(start: Color, end: Color) {
    drawRect(
        Brush.linearGradient(
            colors = listOf(start, end),
            start = Offset.Zero,
            end = Offset(size.width, size.height),
        ),
    )
}

private fun DrawScope.drawChatMark(top: Color, bottom: Color) {
    drawGradientBg(top, bottom)
    val u = size.minDimension / 24f
    drawRoundRect(
        color = Color.White,
        topLeft = Offset(5.2f * u, 5.6f * u),
        size = Size(13.6f * u, 10.2f * u),
        cornerRadius = CornerRadius(4.2f * u),
    )
    val tail = Path().apply {
        moveTo(8.2f * u, 14.2f * u)
        lineTo(7.4f * u, 18.8f * u)
        lineTo(12.4f * u, 15.5f * u)
        close()
    }
    drawPath(tail, Color.White)
    for (x in floatArrayOf(9.1f, 12f, 14.9f)) {
        drawCircle(bottom, radius = 1.1f * u, center = Offset(x * u, 10.7f * u))
    }
}

private fun sparkPath(cx: Float, cy: Float, r: Float): Path {
    val waist = r * 0.28f
    return Path().apply {
        moveTo(cx, cy - r)
        cubicTo(cx, cy - waist, cx + waist, cy, cx + r, cy)
        cubicTo(cx + waist, cy, cx, cy + waist, cx, cy + r)
        cubicTo(cx, cy + waist, cx - waist, cy, cx - r, cy)
        cubicTo(cx - waist, cy, cx, cy - waist, cx, cy - r)
        close()
    }
}

private fun regularHexPath(cx: Float, cy: Float, r: Float): Path = Path().apply {
    for (i in 0 until 6) {
        val angle = (i * 60.0 - 30.0) * PI / 180.0
        val x = cx + (cos(angle) * r).toFloat()
        val y = cy + (sin(angle) * r).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
