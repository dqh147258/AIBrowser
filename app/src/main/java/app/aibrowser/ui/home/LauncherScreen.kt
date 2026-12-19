package app.aibrowser.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProfileState
import app.aibrowser.model.ProxyState
import app.aibrowser.model.RouteMode
import app.aibrowser.ui.components.AppIcons
import app.aibrowser.ui.components.InsetDivider
import app.aibrowser.ui.components.ResolvedProfileProxy
import app.aibrowser.ui.components.SheetActionRow
import app.aibrowser.ui.components.compactTargetLabel
import app.aibrowser.ui.components.displayHostOf
import app.aibrowser.ui.components.resolveProfileProxy
import app.aibrowser.ui.theme.AIBrowserDimens
import app.aibrowser.ui.theme.AIBrowserTheme
import kotlinx.coroutines.launch

private const val LargeFontScale = 1.3f
private val MaxScaledCellWidth = 420.dp
private val HeaderFixedWidth = 148.dp
private val HeaderTextWidth = 136.dp
private val FabClearance = 88.dp

/**
 * 首页：「应用」紧凑启动器。
 *
 * - 每个入口仅依据自身 mode 对应端口状态决定是否可打开，不跨模式回退；
 *   未配置代理时点击直接进入代理导入页。
 * - 删除确认在 [onRemove] 调用前弹出。
 * - 全部使用本地绘制图形，无外部网络请求。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherScreen(
    entries: List<EntryWithProfile>,
    proxy: ProxyState,
    nodes: List<NodeSummary>,
    defaultNodeId: String?,
    openingEntryId: String?,
    minimizedEntryId: String?,
    onOpen: (String) -> Unit,
    onRetryMode: (RouteMode) -> Unit,
    onRetryBlocked: () -> Unit,
    onFixProfileProxy: (String) -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onRemove: (String) -> Unit,
    onProfiles: () -> Unit,
    onProxy: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var activeMenuEntryId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val latestOnOpen by rememberUpdatedState(onOpen)
    val latestOnRetryMode by rememberUpdatedState(onRetryMode)
    val latestOnFixProfileProxy by rememberUpdatedState(onFixProfileProxy)
    val latestOnProxy by rememberUpdatedState(onProxy)

    val nodesById = remember(nodes) { nodes.associateBy { it.id } }
    val hasRunning = proxy.targetNodeId != null
    val runningNodeLabel = remember(nodesById, proxy.targetNodeId) {
        proxy.targetNodeId?.let { nodesById[it]?.label }
    }
    val fullStatus = remember(hasRunning, proxy.full) { modeEntryStatus(RouteMode.FULL, proxy.full, hasRunning) }
    val rulesStatus = remember(hasRunning, proxy.rules) { modeEntryStatus(RouteMode.RULES, proxy.rules, hasRunning) }
    val missingProfileCount = remember(entries, nodesById) {
        entries
            .asSequence()
            .filter { it.profile.state == ProfileState.ACTIVE }
            .map { it.profile }
            .distinctBy { it.id }
            .count { p -> p.pinnedNodeId != null && nodesById[p.pinnedNodeId] == null }
    }
    val notice = remember(fullStatus, rulesStatus, runningNodeLabel, missingProfileCount) {
        proxyNotice(
            full = fullStatus,
            rules = rulesStatus,
            runningNodeLabel = runningNodeLabel,
            missingProfileCount = missingProfileCount,
        )
    }

    val activate: (EntryWithProfile, EntryStatus) -> Unit = remember(scope, snackbarHostState) {
        { item: EntryWithProfile, status: EntryStatus ->
            when (status.availability) {
                EntryAvailability.Opening -> Unit
                EntryAvailability.Ready,
                EntryAvailability.Minimized,
                EntryAvailability.Standby,
                EntryAvailability.Starting,
                -> latestOnOpen(item.entry.id)
                EntryAvailability.NeedsConfig -> latestOnProxy()
                EntryAvailability.MissingNode -> {
                    val hint = status.openHint(item.profile.name)
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val result = snackbarHostState.showSnackbar(
                            message = hint.message,
                            actionLabel = hint.action,
                            withDismissAction = false,
                            duration = SnackbarDuration.Short,
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            latestOnFixProfileProxy(item.profile.id)
                        }
                    }
                }
                EntryAvailability.Blocked -> {
                    val hint = status.openHint(item.profile.name)
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val result = snackbarHostState.showSnackbar(
                            message = hint.message,
                            actionLabel = hint.action,
                            withDismissAction = hint.action == null,
                            duration = SnackbarDuration.Short,
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            if (isRetryableProxyError(status.code)) {
                                latestOnRetryMode(item.entry.mode)
                            } else {
                                latestOnProxy()
                            }
                        }
                    }
                }
                else -> {
                    val hint = status.openHint(item.profile.name)
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val result = snackbarHostState.showSnackbar(
                            message = hint.message,
                            actionLabel = hint.action,
                            withDismissAction = hint.action == null,
                            duration = SnackbarDuration.Short,
                        )
                        if (result == SnackbarResult.ActionPerformed) latestOnProxy()
                    }
                }
            }
        }
    }

    val openMenu: (EntryWithProfile) -> Unit = remember { { item -> activeMenuEntryId = item.entry.id } }
    val requestDelete: (String) -> Unit = remember { { id -> pendingDeleteId = id } }

    val scrolled by remember {
        derivedStateOf { gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0 }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            LauncherHeader(
                proxy = proxy,
                defaultNodeId = defaultNodeId,
                hasAnyNodes = nodes.isNotEmpty(),
                opening = openingEntryId != null,
                scrolled = scrolled,
                onProxy = onProxy,
                onProfiles = onProfiles,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAdd,
                shape = RoundedCornerShape(16.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(
                    defaultElevation = 3.dp,
                    pressedElevation = 5.dp,
                ),
                modifier = Modifier.semantics { contentDescription = "添加应用" },
            ) {
                Icon(
                    imageVector = AppIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                )
            }
        },
    ) { innerPadding ->
        LauncherGrid(
            entries = entries,
            proxy = proxy,
            defaultNodeId = defaultNodeId,
            nodesById = nodesById,
            openingEntryId = openingEntryId,
            minimizedEntryId = minimizedEntryId,
            notice = notice,
            gridState = gridState,
            innerPadding = innerPadding,
            onActivate = activate,
            onOpenMenu = openMenu,
            onAdd = onAdd,
            onEdit = onEdit,
            onRequestDelete = requestDelete,
            onNoticeAction = {
                if (notice?.isMissingProfiles == true) onProfiles() else onProxy()
            },
            onRetryBlocked = onRetryBlocked,
        )
    }

    val menuItem = activeMenuEntryId?.let { id -> entries.firstOrNull { it.entry.id == id } }
    if (menuItem != null) {
        val itemStatus = resolveEntryStatus(
            item = menuItem,
            proxy = proxy,
            defaultNodeId = defaultNodeId,
            nodesById = nodesById,
            openingEntryId = openingEntryId,
            minimizedEntryId = minimizedEntryId,
        )
        val resolvedProxy = remember(menuItem.profile.pinnedNodeId, defaultNodeId, nodesById) {
            resolveProfileProxy(menuItem.profile.pinnedNodeId, defaultNodeId, nodesById)
        }
        EntryActionSheet(
            item = menuItem,
            status = itemStatus,
            resolvedProxy = resolvedProxy,
            onDismiss = { activeMenuEntryId = null },
            onOpen = {
                activeMenuEntryId = null
                activate(menuItem, itemStatus)
            },
            onRetry = {
                activeMenuEntryId = null
                onRetryMode(menuItem.entry.mode)
            },
            onFixProfileProxy = {
                activeMenuEntryId = null
                onFixProfileProxy(menuItem.profile.id)
            },
            onOpenProxy = {
                activeMenuEntryId = null
                onProxy()
            },
            onEdit = {
                activeMenuEntryId = null
                onEdit(menuItem.entry.id)
            },
            onDelete = {
                activeMenuEntryId = null
                pendingDeleteId = menuItem.entry.id
            },
        )
    }

    val pending = pendingDeleteId?.let { id -> entries.firstOrNull { it.entry.id == id } }
    if (pending != null) {
        DeleteEntryDialog(
            item = pending,
            onConfirm = {
                pendingDeleteId = null
                onRemove(pending.entry.id)
            },
            onDismiss = { pendingDeleteId = null },
        )
    }
}

@Composable
private fun LauncherHeader(
    proxy: ProxyState,
    defaultNodeId: String?,
    hasAnyNodes: Boolean,
    opening: Boolean,
    scrolled: Boolean,
    onProxy: () -> Unit,
    onProfiles: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val reducedMotion = AIBrowserTheme.reducedMotion
    val container by animateColorAsState(
        targetValue = if (scrolled) scheme.surfaceContainerLow else scheme.background,
        label = "launcherHeader",
    )
    Surface(color = container, contentColor = scheme.onBackground) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = AIBrowserDimens.MaxHomeWidth)
                    .padding(start = AIBrowserDimens.ScreenPadding, end = 6.dp, top = 4.dp, bottom = 6.dp),
            ) {
                val fontScale = LocalDensity.current.fontScale
                val stacked = maxWidth < HeaderFixedWidth + HeaderTextWidth * fontScale
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "应用",
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .semantics { heading() },
                        )
                        if (!stacked) {
                            ProxyStatusButton(
                                proxy = proxy,
                                defaultNodeId = defaultNodeId,
                                hasAnyNodes = hasAnyNodes,
                                onClick = onProxy,
                            )
                            Spacer(Modifier.width(2.dp))
                        }
                        IconButton(onClick = onProfiles) {
                            Icon(
                                imageVector = AppIcons.People,
                                contentDescription = "账号 Profile 管理",
                                tint = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (stacked) {
                        ProxyStatusButton(
                            proxy = proxy,
                            defaultNodeId = defaultNodeId,
                            hasAnyNodes = hasAnyNodes,
                            onClick = onProxy,
                            modifier = Modifier.padding(end = 10.dp, bottom = 4.dp),
                        )
                    }
                }
            }
            if (opening) {
                if (reducedMotion) {
                    Surface(
                        color = scheme.primaryContainer,
                        contentColor = scheme.onPrimaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("launcher_opening_indicator"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(AppIcons.Hourglass, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("正在准备代理并打开…", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .testTag("launcher_opening_indicator"),
                        color = scheme.primary,
                        trackColor = scheme.surfaceContainerHigh,
                    )
                }
            } else if (scrolled) {
                HorizontalDivider(thickness = 0.75.dp, color = AIBrowserTheme.colors.divider)
            }
        }
    }
}

@Composable
private fun LauncherGrid(
    entries: List<EntryWithProfile>,
    proxy: ProxyState,
    defaultNodeId: String?,
    nodesById: Map<String, NodeSummary>,
    openingEntryId: String?,
    minimizedEntryId: String?,
    notice: ProxyNotice?,
    gridState: LazyGridState,
    innerPadding: PaddingValues,
    onActivate: (EntryWithProfile, EntryStatus) -> Unit,
    onOpenMenu: (EntryWithProfile) -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onRequestDelete: (String) -> Unit,
    onNoticeAction: () -> Unit,
    onRetryBlocked: () -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    val fontScale = LocalDensity.current.fontScale

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = AIBrowserDimens.MaxHomeWidth),
        ) {
            val start = innerPadding.calculateStartPadding(layoutDirection) + AIBrowserDimens.ScreenPadding
            val end = innerPadding.calculateEndPadding(layoutDirection) + AIBrowserDimens.ScreenPadding
            val gap = AIBrowserDimens.ItemSpacing
            val minCell = if (fontScale > LargeFontScale) {
                (AIBrowserDimens.GridMinCellWidth * fontScale).coerceAtMost(MaxScaledCellWidth)
            } else {
                AIBrowserDimens.GridMinCellWidth
            }
            val usable = (maxWidth - start - end).coerceAtLeast(0.dp)
            val columns = ((usable + gap) / (minCell + gap)).toInt().coerceAtLeast(1)
            val rowStyle = columns == 1

            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = start,
                    top = innerPadding.calculateTopPadding() + 6.dp,
                    end = end,
                    bottom = innerPadding.calculateBottomPadding() + FabClearance,
                ),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                if (notice != null) {
                    item(key = "proxy-notice", span = { GridItemSpan(maxLineSpan) }, contentType = "notice") {
                        ProxyNoticeStrip(
                            notice = notice,
                            onAction = onNoticeAction,
                            onRetry = if (notice.canRetry) onRetryBlocked else null,
                            retryEnabled = openingEntryId == null,
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
                if (entries.isEmpty()) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                        EmptyLauncher(onAdd = onAdd, modifier = Modifier.animateItem())
                    }
                }
                items(entries, key = { it.entry.id }, contentType = { "entry" }) { item ->
                    val status = resolveEntryStatus(
                        item = item,
                        proxy = proxy,
                        defaultNodeId = defaultNodeId,
                        nodesById = nodesById,
                        openingEntryId = openingEntryId,
                        minimizedEntryId = minimizedEntryId,
                    )
                    EntryCard(
                        item = item,
                        status = status,
                        rowStyle = rowStyle,
                        onActivate = onActivate,
                        onOpenMenu = onOpenMenu,
                        onEdit = onEdit,
                        onRequestDelete = onRequestDelete,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EntryActionSheet(
    item: EntryWithProfile,
    status: EntryStatus,
    resolvedProxy: ResolvedProfileProxy,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
    onFixProfileProxy: () -> Unit,
    onOpenProxy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val mark = remember(item.entry.url, item.entry.title) {
        ServiceMarks.forEntry(item.entry.url, item.entry.title)
    }
    val host = remember(item.entry.url) { displayHostOf(item.entry.url) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AIBrowserTheme.colors.card,
        contentColor = scheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ServiceMark(mark, 40.dp)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = item.entry.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$host · ${item.profile.name} · ${routeModeLabel(item.entry.mode)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "代理：${resolvedProxy.compactTargetLabel()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = when (resolvedProxy) {
                            is ResolvedProfileProxy.PinnedMissing -> scheme.error
                            is ResolvedProfileProxy.PinnedReady -> scheme.primary
                            else -> scheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            InsetDivider(startIndent = 0.dp)
            when (status.availability) {
                EntryAvailability.MissingNode -> {
                    SheetActionRow(
                        icon = AppIcons.Pin,
                        label = "重新选择代理节点",
                        subtitle = "账号「${item.profile.name}」的固定节点已缺失",
                        onClick = onFixProfileProxy,
                    )
                }
                EntryAvailability.Blocked -> {
                    if (isRetryableProxyError(status.code)) {
                        SheetActionRow(
                            icon = AppIcons.Refresh,
                            label = "重试连接",
                            subtitle = proxyErrorMessage(status.code),
                            onClick = onRetry,
                        )
                    }
                    SheetActionRow(
                        icon = AppIcons.Tune,
                        label = "前往代理设置",
                        subtitle = if (isRetryableProxyError(status.code)) null else proxyErrorMessage(status.code),
                        onClick = onOpenProxy,
                    )
                }
                EntryAvailability.Opening -> {
                    SheetActionRow(
                        icon = AppIcons.Hourglass,
                        label = "正在准备代理…",
                        enabled = false,
                        onClick = {},
                    )
                }
                else -> {
                    SheetActionRow(
                        icon = AppIcons.OpenInNew,
                        label = if (status.availability == EntryAvailability.Minimized) "恢复" else "打开",
                        onClick = onOpen,
                    )
                }
            }
            SheetActionRow(
                icon = AppIcons.Edit,
                label = "编辑",
                onClick = onEdit,
            )
            SheetActionRow(
                icon = AppIcons.Delete,
                label = "删除入口",
                destructive = true,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun EmptyLauncher(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(scheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = AppIcons.Apps,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = scheme.onPrimaryContainer,
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = "还没有应用",
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "添加网站并绑定账号 Profile 即可一键打开",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        FilledTonalButton(
            onClick = onAdd,
            modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
        ) {
            Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加应用")
        }
    }
}

@Composable
private fun DeleteEntryDialog(
    item: EntryWithProfile,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除「${item.entry.title}」？", style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(
                text = "仅移除此入口卡片，账号「${item.profile.name}」的登录与浏览数据会保留。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text("删除")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
            ) {
                Text("取消")
            }
        },
    )
}
