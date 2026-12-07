package app.aibrowser.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aibrowser.ui.theme.AIBrowserDimens
import app.aibrowser.ui.theme.AIBrowserTheme

/**
 * 统一的分组卡片容器：纯白/深炭表面配合极细描边，呈现克制的移动端设置层级。
 */
@Composable
internal fun GroupedSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    containerColor: Color = AIBrowserTheme.colors.card,
    borderColor: Color = AIBrowserTheme.colors.cardBorder,
    borderWidth: Dp = 0.75.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Column(modifier = Modifier.fillMaxWidth(), content = content)
    }
}

@Composable
internal fun InsetDivider(
    modifier: Modifier = Modifier,
    startIndent: Dp = 16.dp,
) {
    HorizontalDivider(
        modifier = modifier.padding(start = startIndent),
        thickness = 0.75.dp,
        color = AIBrowserTheme.colors.divider,
    )
}

/**
 * 轻量的分组小标题，无冗长说明段落；右侧可选放置操作按钮。
 */
@Composable
internal fun SectionLabel(
    title: String,
    modifier: Modifier = Modifier,
    countText: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
        if (countText != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                text = countText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                maxLines = 1,
            )
        }
        Spacer(Modifier.weight(1f))
        if (trailing != null) {
            trailing()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompactTopBar(
    title: String,
    onBack: () -> Unit,
    backTestTag: String,
    scrolled: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (scrolled) scheme.surfaceContainerLow else scheme.background,
        label = "topBarBg",
    )
    Column(Modifier.fillMaxWidth()) {
        TopAppBar(
            title = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            navigationIcon = {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag(backTestTag),
                ) {
                    Icon(
                        imageVector = AppIcons.ArrowBack,
                        contentDescription = "返回",
                    )
                }
            },
            actions = actions,
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = container,
                titleContentColor = scheme.onBackground,
                navigationIconContentColor = scheme.onBackground,
                actionIconContentColor = scheme.onSurfaceVariant,
            ),
        )
        if (scrolled) {
            HorizontalDivider(thickness = 0.75.dp, color = AIBrowserTheme.colors.divider)
        }
    }
}

private val LightAvatarContainers = listOf(
    Color(0xFFDDF1EB),
    Color(0xFFE0EBFA),
    Color(0xFFEBE4FA),
    Color(0xFFFBE6E1),
    Color(0xFFF9EED8),
    Color(0xFFDDF1F4),
)

private val LightAvatarContents = listOf(
    Color(0xFF0E4D41),
    Color(0xFF1A457C),
    Color(0xFF472C7D),
    Color(0xFF7D2E20),
    Color(0xFF6B4200),
    Color(0xFF104F5B),
)

private val DarkAvatarContainers = listOf(
    Color(0xFF17453B),
    Color(0xFF1D3860),
    Color(0xFF33265A),
    Color(0xFF54251D),
    Color(0xFF4D350D),
    Color(0xFF14424A),
)

private val DarkAvatarContents = listOf(
    Color(0xFFA6EAD8),
    Color(0xFFB3D2FF),
    Color(0xFFD5C4FF),
    Color(0xFFFFC1B4),
    Color(0xFFFAD89A),
    Color(0xFFA6E5EE),
)

/**
 * 账号 Profile 圆形字母头像：按名称稳定分配柔和色相，不随系统字号溢出。
 */
@Composable
internal fun ProfileAvatar(
    name: String,
    size: Dp = 36.dp,
    isError: Boolean = false,
    emphasized: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = AIBrowserTheme.colors.isDark
    val idx = stableHash(name.trim().ifEmpty { "?" }) % LightAvatarContainers.size
    val bg: Color
    val fg: Color
    when {
        isError -> {
            bg = scheme.errorContainer
            fg = scheme.onErrorContainer
        }
        emphasized -> {
            bg = scheme.primary
            fg = scheme.onPrimary
        }
        dark -> {
            bg = DarkAvatarContainers[idx]
            fg = DarkAvatarContents[idx]
        }
        else -> {
            bg = LightAvatarContainers[idx]
            fg = LightAvatarContents[idx]
        }
    }
    val textSize = with(LocalDensity.current) { (size * 0.44f).toSp() }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = firstGlyphOf(name),
            maxLines = 1,
            style = TextStyle(
                color = fg,
                fontSize = textSize,
                lineHeight = textSize,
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

/**
 * 底部弹窗中的单行操作项，保持 ≥ 52dp 点击高度。
 */
@Composable
internal fun SheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val tint = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.45f)
        destructive -> scheme.error
        else -> scheme.onSurface
    }
    val iconTint = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.45f)
        destructive -> scheme.error
        else -> scheme.onSurfaceVariant
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = tint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun InlineAlertBanner(
    icon: ImageVector,
    text: String,
    isError: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    val container = if (isError) scheme.errorContainer else colors.warningContainer
    val content = if (isError) scheme.onErrorContainer else colors.onWarningContainer
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * 列表位置对应的圆角形状：让 LazyColumn 中的独立虚拟化条目组合出连续分组卡片观感。
 */
internal fun groupedItemShape(index: Int, total: Int, radius: Dp = AIBrowserDimens.CornerRadius): Shape {
    if (total <= 1) return RoundedCornerShape(radius)
    return when (index) {
        0 -> RoundedCornerShape(topStart = radius, topEnd = radius, bottomStart = 0.dp, bottomEnd = 0.dp)
        total - 1 -> RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = radius, bottomEnd = radius)
        else -> RoundedCornerShape(0.dp)
    }
}
