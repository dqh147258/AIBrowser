package app.aibrowser.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.RouteMode
import app.aibrowser.ui.components.AppIcons
import app.aibrowser.ui.theme.AIBrowserTheme

/**
 * 紧凑的应用入口卡片。
 * - 点按直接打开（或按模式给出轻量提示/直达代理页）。
 * - 长按或点按右上角 48dp「更多」按钮打开统一底部操作面板。
 * - 保持既有的读屏文案与自定义操作，方便黑盒测试和无障碍使用。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EntryCard(
    item: EntryWithProfile,
    status: EntryStatus,
    rowStyle: Boolean,
    onActivate: (EntryWithProfile, EntryStatus) -> Unit,
    onOpenMenu: (EntryWithProfile) -> Unit,
    onEdit: (String) -> Unit,
    onRequestDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = item.entry
    val colors = AIBrowserTheme.colors
    val shape = MaterialTheme.shapes.large
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val mark = remember(entry.url, entry.title) { ServiceMarks.forEntry(entry.url, entry.title) }

    val dimmed = status.availability == EntryAvailability.Blocked ||
        status.availability == EntryAvailability.ProfileDeleting ||
        status.availability == EntryAvailability.MissingNode
    val markAlpha by animateFloatAsState(if (dimmed) 0.48f else 1f, label = "markAlpha")
    val minimized = status.availability == EntryAvailability.Minimized
    val markModifier = if (minimized) {
        Modifier.drawWithContent {
            drawContent()
            val center = Offset(size.width - 4.dp.toPx(), size.height - 4.dp.toPx())
            drawCircle(colors.card, 7.dp.toPx(), center)
            drawCircle(colors.ready, 5.dp.toPx(), center)
        }
    } else Modifier.alpha(markAlpha)
    val showInlineStatus = status.availability == EntryAvailability.Blocked ||
        status.availability == EntryAvailability.ProfileDeleting ||
        status.availability == EntryAvailability.Starting ||
        status.availability == EntryAvailability.Opening ||
        status.availability == EntryAvailability.MissingNode

    val proxyDesc = when {
        status.availability == EntryAvailability.MissingNode -> "，固定代理已缺失"
        status.isPinned && status.targetNodeLabel != null -> "，固定代理：${status.targetNodeLabel}"
        status.targetNodeLabel != null -> "，代理：${status.targetNodeLabel}"
        else -> ""
    }
    val description = "${entry.title}，账号 Profile：${item.profile.name}，${routeModeLabel(entry.mode)}$proxyDesc"
    val stateText = when {
        minimized || status.availability == EntryAvailability.Opening -> status.describe()
        status.canOpen -> "可打开"
        else -> status.describe()
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.card)
            .border(
                width = if (focused) 2.5.dp else 0.75.dp,
                color = if (focused) colors.focusRing else colors.cardBorder,
                shape = shape,
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClickLabel = when {
                    minimized -> "恢复"
                    status.availability == EntryAvailability.Opening -> "正在准备代理"
                    status.canOpen -> "打开"
                    else -> "查看原因"
                },
                role = Role.Button,
                onLongClickLabel = "更多操作",
                onLongClick = { onOpenMenu(item) },
                onClick = { onActivate(item, status) },
            )
            .semantics {
                stateDescription = stateText
                customActions = listOf(
                    CustomAccessibilityAction("编辑") { onEdit(entry.id); true },
                    CustomAccessibilityAction("删除") { onRequestDelete(entry.id); true },
                )
            },
    ) {
        val contentSemantics = Modifier.clearAndSetSemantics { contentDescription = description }
        if (rowStyle) {
            Row(
                modifier = contentSemantics
                    .fillMaxWidth()
                    .heightIn(min = 70.dp)
                    .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ServiceMark(mark, 44.dp, markModifier)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    EntryTitle(entry.title)
                    Spacer(Modifier.height(3.dp))
                    EntryRowMeta(item.profile.name, entry.mode, status, showInlineStatus)
                }
            }
        } else {
            Column(
                modifier = contentSemantics
                    .fillMaxWidth()
                    .padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 13.dp),
            ) {
                // 右侧为右上角 48dp 更多按钮留出安全间距，避免图形或长标题碰撞。
                Box(Modifier.padding(end = 36.dp)) {
                    ServiceMark(mark, 42.dp, markModifier)
                }
                Spacer(Modifier.height(10.dp))
                EntryTitle(entry.title)
                Spacer(Modifier.height(4.dp))
                EntryGridMeta(item.profile.name, entry.mode, status, showInlineStatus)
            }
        }

        IconButton(
            onClick = { onOpenMenu(item) },
            modifier = Modifier
                .align(if (rowStyle) Alignment.CenterEnd else Alignment.TopEnd)
                .padding(2.dp),
        ) {
            Icon(
                imageVector = AppIcons.MoreVert,
                contentDescription = "更多操作：${entry.title}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
private fun EntryTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun EntryGridMeta(
    profileName: String,
    mode: RouteMode,
    status: EntryStatus,
    showInlineStatus: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (status.isPinned && status.availability != EntryAvailability.MissingNode) {
            Icon(
                imageVector = AppIcons.Pin,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(11.dp),
            )
            Spacer(Modifier.width(2.dp))
        }
        Text(
            text = profileName,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = " · ",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant.copy(alpha = 0.5f),
            maxLines = 1,
        )
        InlineModeTag(mode)
        if (showInlineStatus) {
            Spacer(Modifier.width(6.dp))
            StatusGlyph(status.availability, size = 14.dp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryRowMeta(
    profileName: String,
    mode: RouteMode,
    status: EntryStatus,
    showInlineStatus: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = profileName,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        InlineModeTag(mode, Modifier.align(Alignment.CenterVertically))
        if (status.isPinned && status.targetNodeLabel != null && status.availability != EntryAvailability.MissingNode) {
            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = AppIcons.Pin,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = status.targetNodeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showInlineStatus) {
            val isErrorStatus = status.availability == EntryAvailability.Blocked ||
                status.availability == EntryAvailability.MissingNode
            Row(
                modifier = Modifier.align(Alignment.CenterVertically),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                StatusGlyph(status.availability, size = 13.dp)
                Text(
                    text = status.shortLabel(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isErrorStatus) scheme.error else scheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 极简内联模式标识：小图标 + 短文案，去掉多余色块边框噪声。 */
@Composable
private fun InlineModeTag(mode: RouteMode, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (mode == RouteMode.FULL) scheme.primary else scheme.tertiary
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (mode == RouteMode.FULL) AppIcons.Shield else AppIcons.CallSplit,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(12.dp),
        )
        Spacer(Modifier.width(2.dp))
        Text(
            text = routeModeShortLabel(mode),
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
        )
    }
}
