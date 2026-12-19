package app.aibrowser.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.ModeState
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProfileState
import app.aibrowser.model.ProxyState
import app.aibrowser.model.RouteMode
import app.aibrowser.ui.components.AppIcons
import app.aibrowser.ui.components.ResolvedProfileProxy
import app.aibrowser.ui.components.resolveProfileProxy
import app.aibrowser.ui.theme.AIBrowserDimens
import app.aibrowser.ui.theme.AIBrowserTheme

// ---------------------------------------------------------------------------
// 端口状态推导：严格按各模式与各 Profile 目标节点独立判断，绝不跨模式回退。
// ---------------------------------------------------------------------------

internal enum class EntryAvailability {
    Ready,
    Minimized,
    Standby,
    Opening,
    Starting,
    Paused,
    Idle,
    NeedsConfig,
    MissingNode,
    Blocked,
    ProfileDeleting,
}

@Immutable
internal data class EntryStatus(
    val mode: RouteMode,
    val availability: EntryAvailability,
    val code: String? = null,
    val targetNodeLabel: String? = null,
    val isPinned: Boolean = false,
) {
    val canOpen: Boolean
        get() = availability == EntryAvailability.Ready ||
            availability == EntryAvailability.Minimized ||
            availability == EntryAvailability.Standby ||
            availability == EntryAvailability.Starting
}

internal fun modeEntryStatus(mode: RouteMode, state: ModeState, hasTarget: Boolean): EntryStatus {
    if (!hasTarget) return EntryStatus(mode, EntryAvailability.NeedsConfig)
    return when (state) {
        is ModeState.Ready -> EntryStatus(mode, EntryAvailability.Ready)
        is ModeState.Starting -> EntryStatus(mode, EntryAvailability.Starting)
        is ModeState.Paused -> EntryStatus(mode, EntryAvailability.Paused)
        is ModeState.Idle -> EntryStatus(mode, EntryAvailability.Idle)
        is ModeState.Blocked -> EntryStatus(mode, EntryAvailability.Blocked, state.code)
    }
}

internal fun resolveEntryStatus(
    item: EntryWithProfile,
    proxy: ProxyState,
    defaultNodeId: String?,
    nodesById: Map<String, NodeSummary>,
    openingEntryId: String?,
    minimizedEntryId: String?,
): EntryStatus {
    val mode = item.entry.mode
    if (item.profile.state == ProfileState.DELETING) {
        return EntryStatus(mode, EntryAvailability.ProfileDeleting)
    }
    val resolved = resolveProfileProxy(item.profile.pinnedNodeId, defaultNodeId, nodesById)
    if (openingEntryId == item.entry.id || minimizedEntryId == item.entry.id) {
        return EntryStatus(
            mode = mode,
            availability = if (openingEntryId == item.entry.id) EntryAvailability.Opening else EntryAvailability.Minimized,
            targetNodeLabel = resolved.effectiveNode?.label,
            isPinned = resolved.isPinned,
        )
    }
    return when (resolved) {
        is ResolvedProfileProxy.PinnedMissing -> EntryStatus(
            mode = mode,
            availability = EntryAvailability.MissingNode,
            isPinned = true,
        )
        is ResolvedProfileProxy.InheritUnset -> EntryStatus(
            mode = mode,
            availability = EntryAvailability.NeedsConfig,
            isPinned = false,
        )
        is ResolvedProfileProxy.InheritReady,
        is ResolvedProfileProxy.PinnedReady,
        -> {
            val node = checkNotNull(resolved.effectiveNode)
            if (proxy.targetNodeId != node.id) {
                EntryStatus(
                    mode = mode,
                    availability = EntryAvailability.Standby,
                    targetNodeLabel = node.label,
                    isPinned = resolved.isPinned,
                )
            } else {
                val modeState = if (mode == RouteMode.FULL) proxy.full else proxy.rules
                when (modeState) {
                    is ModeState.Ready -> EntryStatus(
                        mode = mode,
                        availability = EntryAvailability.Ready,
                        targetNodeLabel = node.label,
                        isPinned = resolved.isPinned,
                    )
                    is ModeState.Starting -> EntryStatus(
                        mode = mode,
                        availability = EntryAvailability.Starting,
                        targetNodeLabel = node.label,
                        isPinned = resolved.isPinned,
                    )
                    is ModeState.Blocked -> EntryStatus(
                        mode = mode,
                        availability = EntryAvailability.Blocked,
                        code = modeState.code,
                        targetNodeLabel = node.label,
                        isPinned = resolved.isPinned,
                    )
                    is ModeState.Paused, is ModeState.Idle -> EntryStatus(
                        mode = mode,
                        availability = EntryAvailability.Standby,
                        targetNodeLabel = node.label,
                        isPinned = resolved.isPinned,
                    )
                }
            }
        }
    }
}

internal fun isRetryableProxyError(code: String?): Boolean = when (code) {
    "NO_NODE",
    "NO_PROXY_EGRESS",
    "KEY_UNAVAILABLE",
    "UNSUPPORTED_ROUTE",
    "INVALID_INPUT",
    "IMPORT_LIMIT",
    "CONFIG_TOO_LARGE",
    "FENCE_UNAVAILABLE",
    -> false
    else -> true
}

// ---------------------------------------------------------------------------
// 公开文案函数（保持对外兼容）
// ---------------------------------------------------------------------------

fun routeModeLabel(mode: RouteMode): String = when (mode) {
    RouteMode.FULL -> "全代理"
    RouteMode.RULES -> "规则分流"
}

internal fun routeModeShortLabel(mode: RouteMode): String = when (mode) {
    RouteMode.FULL -> "全代理"
    RouteMode.RULES -> "分流"
}

fun modeStateLabel(state: ModeState): String = when (state) {
    is ModeState.Ready -> "已就绪"
    is ModeState.Starting -> "启动中"
    is ModeState.Paused -> "已暂停"
    is ModeState.Idle -> "未启动"
    is ModeState.Blocked -> "不可用"
}

fun proxyErrorMessage(code: String?): String = when (code) {
    "NO_NODE" -> "尚未选择代理节点"
    "INVALID_INPUT" -> "配置内容无效"
    "IMPORT_LIMIT" -> "导入内容超过上限"
    "CONFIG_TOO_LARGE" -> "生成的配置过大"
    "CONFIG_TRANSFER_FAILED" -> "配置传输失败"
    "KEY_UNAVAILABLE" -> "密钥不可用，请重新导入"
    "NO_PROXY_EGRESS" -> "请重新选择全代理出口"
    "UNSUPPORTED_ROUTE" -> "包含不支持的路由配置"
    "PORT_BUSY" -> "本机端口被占用"
    "CORE_FAILED" -> "代理核心启动失败"
    "FENCE_UNAVAILABLE" -> "网络隔离门控未就绪"
    "STALE_LEASE" -> "会话授权已过期，请重试"
    "PROFILE_BUSY" -> "账号正在使用中"
    "SITE_LOGIN_REFUSED" -> "网站拒绝当前出口登录"
    null, "" -> "原因未知"
    else -> "错误（$code）"
}

internal fun EntryStatus.describe(): String {
    val m = routeModeLabel(mode)
    return when (availability) {
        EntryAvailability.Ready -> "${m}已就绪"
        EntryAvailability.Minimized -> "已最小化，正在后台运行"
        EntryAvailability.Standby -> "${m}待连接"
        EntryAvailability.Opening -> "正在准备${m}连接"
        EntryAvailability.Starting -> "${m}启动中"
        EntryAvailability.Paused -> "${m}已暂停"
        EntryAvailability.Idle -> "${m}未启动"
        EntryAvailability.NeedsConfig -> "尚未设置默认代理"
        EntryAvailability.MissingNode -> "固定代理节点已缺失"
        EntryAvailability.Blocked -> "${m}不可用：${proxyErrorMessage(code)}"
        EntryAvailability.ProfileDeleting -> "账号正在删除"
    }
}

internal fun EntryStatus.shortLabel(): String = when (availability) {
    EntryAvailability.Ready -> "就绪"
    EntryAvailability.Minimized -> "已最小化"
    EntryAvailability.Standby -> "可打开"
    EntryAvailability.Opening -> "准备中"
    EntryAvailability.Starting -> "启动中"
    EntryAvailability.Paused -> "已暂停"
    EntryAvailability.Idle -> "未启动"
    EntryAvailability.NeedsConfig -> "未配置"
    EntryAvailability.MissingNode -> "节点缺失"
    EntryAvailability.Blocked -> "不可用"
    EntryAvailability.ProfileDeleting -> "删除中"
}

internal data class OpenHint(val message: String, val action: String?)

internal fun EntryStatus.openHint(profileName: String): OpenHint {
    val m = routeModeLabel(mode)
    return when (availability) {
        EntryAvailability.Ready, EntryAvailability.Minimized, EntryAvailability.Standby -> OpenHint("", null)
        EntryAvailability.Opening -> OpenHint("正在准备代理连接，请稍候", null)
        EntryAvailability.Starting -> OpenHint("${m}正在启动，请稍候", null)
        EntryAvailability.Paused -> OpenHint("${m}连接已暂停，正在恢复", "查看")
        EntryAvailability.Idle -> OpenHint("${m}尚未启动", "去查看")
        EntryAvailability.NeedsConfig -> OpenHint("请先导入或选择默认代理配置", "去设置")
        EntryAvailability.MissingNode -> OpenHint("账号「$profileName」的固定代理已缺失", "去修改")
        EntryAvailability.Blocked -> OpenHint(
            message = "${m}不可用：${proxyErrorMessage(code)}",
            action = if (isRetryableProxyError(code)) "重试" else "处理",
        )
        EntryAvailability.ProfileDeleting -> OpenHint("账号「$profileName」正在清理删除", null)
    }
}

// ---------------------------------------------------------------------------
// 状态图形：形状 + 颜色双重区分，不依赖单一色彩。
// ---------------------------------------------------------------------------

@Composable
internal fun StatusGlyph(
    availability: EntryAvailability,
    modifier: Modifier = Modifier,
    size: Dp = 15.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    val spinning = availability == EntryAvailability.Starting || availability == EntryAvailability.Opening
    if (spinning && !AIBrowserTheme.reducedMotion) {
        CircularProgressIndicator(
            modifier = modifier
                .size(size)
                .padding(size * 0.08f),
            color = scheme.primary,
            strokeWidth = size * 0.13f,
        )
        return
    }
    val primary = scheme.primary
    val neutral = scheme.onSurfaceVariant
    val error = scheme.error
    val onError = scheme.onError
    val warning = colors.warning
    val ready = colors.ready
    val onReady = colors.onReady
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = s * 0.13f
        when (availability) {
            EntryAvailability.Minimized -> drawCircle(ready)
            EntryAvailability.Ready -> {
                drawCircle(ready)
                strokeLines(
                    onReady,
                    stroke * 1.2f,
                    listOf(Offset(0.28f * s, 0.52f * s), Offset(0.44f * s, 0.67f * s), Offset(0.73f * s, 0.36f * s)),
                )
            }

            EntryAvailability.Standby -> {
                ring(ready, stroke)
                drawCircle(ready, radius = 0.14f * s)
            }

            EntryAvailability.Blocked, EntryAvailability.MissingNode -> {
                drawCircle(error)
                strokeLines(onError, stroke * 1.25f, listOf(Offset(0.5f * s, 0.27f * s), Offset(0.5f * s, 0.56f * s)))
                drawCircle(onError, radius = 0.08f * s, center = Offset(0.5f * s, 0.73f * s))
            }

            EntryAvailability.Starting, EntryAvailability.Opening -> {
                drawArc(
                    color = primary,
                    startAngle = -90f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(s - stroke, s - stroke),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawCircle(primary, radius = 0.1f * s)
            }

            EntryAvailability.Paused -> {
                ring(neutral, stroke)
                strokeLines(neutral, stroke, listOf(Offset(0.41f * s, 0.34f * s), Offset(0.41f * s, 0.66f * s)))
                strokeLines(neutral, stroke, listOf(Offset(0.59f * s, 0.34f * s), Offset(0.59f * s, 0.66f * s)))
            }

            EntryAvailability.NeedsConfig -> {
                ring(warning, stroke)
                strokeLines(warning, stroke, listOf(Offset(0.33f * s, 0.5f * s), Offset(0.67f * s, 0.5f * s)))
            }

            EntryAvailability.Idle, EntryAvailability.ProfileDeleting -> {
                ring(neutral, stroke)
                strokeLines(neutral, stroke, listOf(Offset(0.33f * s, 0.5f * s), Offset(0.67f * s, 0.5f * s)))
            }
        }
    }
}

private fun DrawScope.ring(color: Color, stroke: Float) {
    drawCircle(color, radius = size.minDimension / 2f - stroke / 2f, style = Stroke(width = stroke))
}

private fun DrawScope.strokeLines(color: Color, width: Float, points: List<Offset>) {
    if (points.isEmpty()) return
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

// ---------------------------------------------------------------------------
// 首页顶栏紧凑代理状态胶囊（Surface 自动保证 48dp 最小触控热区）
// ---------------------------------------------------------------------------

@Composable
internal fun ProxyStatusButton(
    proxy: ProxyState,
    defaultNodeId: String?,
    hasAnyNodes: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    val hasRunning = proxy.targetNodeId != null
    val full = modeEntryStatus(RouteMode.FULL, proxy.full, hasRunning)
    val rules = modeEntryStatus(RouteMode.RULES, proxy.rules, hasRunning)
    val anyBlocked = hasRunning && (full.availability == EntryAvailability.Blocked || rules.availability == EntryAvailability.Blocked)
    val bothBlocked = hasRunning && full.availability == EntryAvailability.Blocked && rules.availability == EntryAvailability.Blocked

    val description = when {
        hasRunning -> "代理状态：${full.describe()}；${rules.describe()}。打开代理管理"
        defaultNodeId != null -> "默认代理已配置，待连接。打开代理管理"
        hasAnyNodes -> "未设置默认代理，可打开代理管理"
        else -> "尚未导入代理配置。打开导入"
    }

    val container: Color
    val content: Color
    val border: BorderStroke?
    when {
        !hasRunning && !hasAnyNodes -> {
            container = scheme.primaryContainer
            content = scheme.onPrimaryContainer
            border = null
        }
        bothBlocked -> {
            container = scheme.errorContainer
            content = scheme.onErrorContainer
            border = null
        }
        anyBlocked -> {
            container = colors.warningContainer
            content = colors.onWarningContainer
            border = null
        }
        else -> {
            container = colors.card
            content = scheme.onSurface
            border = BorderStroke(0.75.dp, colors.cardBorder)
        }
    }

    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        color = container,
        contentColor = content,
        border = border,
    ) {
        Row(
            modifier = Modifier
                .clearAndSetSemantics { contentDescription = description }
                .heightIn(min = 38.dp)
                .padding(start = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                hasRunning -> {
                    CompactModeChip(full, content)
                    Box(
                        Modifier
                            .padding(horizontal = 7.dp)
                            .size(width = 1.dp, height = 13.dp)
                            .background(content.copy(alpha = 0.18f)),
                    )
                    CompactModeChip(rules, content)
                }
                hasAnyNodes -> {
                    Icon(AppIcons.Globe, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (defaultNodeId != null) "代理待命" else "代理管理",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
                else -> {
                    Icon(AppIcons.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("导入配置", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                }
            }
            Spacer(Modifier.width(2.dp))
            Icon(
                AppIcons.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = content.copy(alpha = 0.65f),
            )
        }
    }
}

@Composable
private fun CompactModeChip(status: EntryStatus, textColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusGlyph(status.availability, size = 14.dp)
        Spacer(Modifier.width(5.dp))
        Text(
            text = routeModeShortLabel(status.mode),
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// 首页紧凑异常提示条：仅在存在故障时出现，单行可点击直达代理页或直接重试。
// ---------------------------------------------------------------------------

@Immutable
internal data class ProxyNotice(
    val isError: Boolean,
    val summary: String,
    val action: String,
    val canRetry: Boolean = false,
    val isMissingProfiles: Boolean = false,
)

internal fun proxyNotice(
    full: EntryStatus,
    rules: EntryStatus,
    runningNodeLabel: String? = null,
    missingProfileCount: Int = 0,
): ProxyNotice? {
    val fullDown = full.availability == EntryAvailability.Blocked
    val rulesDown = rules.availability == EntryAvailability.Blocked
    val prefix = runningNodeLabel?.takeIf { it.isNotBlank() }?.let { "$it：" }.orEmpty()
    return when {
        fullDown && rulesDown -> ProxyNotice(
            isError = true,
            summary = "${prefix}代理不可用 · ${proxyErrorMessage(full.code)}",
            action = "处理",
            canRetry = isRetryableProxyError(full.code) || isRetryableProxyError(rules.code),
        )
        fullDown -> ProxyNotice(
            isError = false,
            summary = "${prefix}全代理不可用 · ${proxyErrorMessage(full.code)}",
            action = "处理",
            canRetry = isRetryableProxyError(full.code),
        )
        rulesDown -> ProxyNotice(
            isError = false,
            summary = "${prefix}规则分流不可用 · ${proxyErrorMessage(rules.code)}",
            action = "处理",
            canRetry = isRetryableProxyError(rules.code),
        )
        missingProfileCount > 0 -> ProxyNotice(
            isError = false,
            summary = "有 $missingProfileCount 个账号的固定代理已缺失",
            action = "去修改",
            canRetry = false,
            isMissingProfiles = true,
        )
        else -> null
    }
}

@Composable
internal fun ProxyNoticeStrip(
    notice: ProxyNotice,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    retryEnabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    val container = if (notice.isError) scheme.errorContainer else colors.warningContainer
    val content = if (notice.isError) scheme.onErrorContainer else colors.onWarningContainer
    val icon = if (notice.isError) AppIcons.Error else AppIcons.Warning

    Surface(
        onClick = onAction,
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.medium,
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                text = notice.summary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (notice.canRetry && onRetry != null) {
                TextButton(
                    onClick = onRetry,
                    enabled = retryEnabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = content),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    modifier = Modifier
                        .heightIn(min = AIBrowserDimens.MinTouchTarget)
                        .testTag("launcher_notice_retry"),
                ) {
                    Text("重试", style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 4.dp),
            ) {
                Text(notice.action, style = MaterialTheme.typography.labelMedium)
                Icon(AppIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}
