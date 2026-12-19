@file:OptIn(ExperimentalMaterial3Api::class)

package app.aibrowser.ui.proxy

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.aibrowser.model.AccountProfile
import app.aibrowser.model.ModeState
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProxyState
import app.aibrowser.model.RouteMode
import app.aibrowser.model.SubscriptionSummary
import app.aibrowser.proxy.config.NodeEndpoint
import app.aibrowser.ui.components.AppIcons
import app.aibrowser.ui.components.CompactTagBadge
import app.aibrowser.ui.components.CompactTopBar
import app.aibrowser.ui.components.FollowDefaultOptionRow
import app.aibrowser.ui.components.GroupedSurface
import app.aibrowser.ui.components.InsetDivider
import app.aibrowser.ui.components.PickerSourceFilter
import app.aibrowser.ui.components.ProxyPickerNodeRow
import app.aibrowser.ui.components.SectionLabel
import app.aibrowser.ui.components.SheetActionRow
import app.aibrowser.ui.components.filterPickerNodes
import app.aibrowser.ui.components.groupedItemShape
import app.aibrowser.ui.home.StatusGlyph
import app.aibrowser.ui.home.modeEntryStatus
import app.aibrowser.ui.home.modeStateLabel
import app.aibrowser.ui.theme.AIBrowserDimens
import app.aibrowser.ui.theme.AIBrowserTheme
import kotlinx.coroutines.launch

@Composable
fun ProxyScreen(
    state: ProxyState,
    defaultNodeId: String?,
    nodes: List<NodeSummary>,
    subscriptions: List<SubscriptionSummary>,
    profiles: List<AccountProfile>,
    busy: Boolean,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onBack: () -> Unit,
    onImportText: (String) -> Unit,
    onImportFile: () -> Unit,
    onScanQr: () -> Unit,
    onImportQr: () -> Unit,
    onSelect: (String) -> Unit,
    onRetry: (RouteMode) -> Unit,
    onRefresh: (String) -> Unit,
    onChooseTag: (String) -> Unit,
    onRemoveNode: (String) -> Unit,
    onRebindAndRemoveNode: (nodeId: String, replacementNodeId: String?) -> Unit,
    onRemoveSubscription: (String) -> Unit,
    pasteDraft: MutableState<String> = remember { mutableStateOf("") },
) {
    val context = LocalContext.current
    val reducedMotion = AIBrowserTheme.reducedMotion
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    // 大段粘贴配置仅保存在内存中，避免写入 SavedInstanceState Binder 缓冲区。
    var pasteText by pasteDraft
    var clipboardFeedback by remember { mutableStateOf<String?>(null) }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilterName by rememberSaveable { mutableStateOf(NodeListFilter.ALL.name) }
    var showRulesSheet by rememberSaveable { mutableStateOf(false) }
    var activeNodeSheetId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDeleteNodeId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoveSubId by rememberSaveable { mutableStateOf<String?>(null) }

    val activeFilter = remember(activeFilterName) {
        NodeListFilter.entries.firstOrNull { it.name == activeFilterName } ?: NodeListFilter.ALL
    }
    val subscriptionLabelById = remember(subscriptions) {
        subscriptions.associate { it.id to it.label }
    }
    val nodesById = remember(nodes) {
        nodes.associateBy { it.id }
    }
    val nodeCountBySourceId = remember(nodes) {
        val counts = HashMap<String, Int>()
        for (node in nodes) {
            val sourceId = node.sourceId
            if (sourceId != null) counts[sourceId] = (counts[sourceId] ?: 0) + 1
        }
        counts
    }
    val pinnedProfilesByNodeId = remember(profiles) {
        val map = HashMap<String, MutableList<AccountProfile>>()
        for (profile in profiles) {
            val pinned = profile.pinnedNodeId ?: continue
            map.getOrPut(pinned) { mutableListOf() }.add(profile)
        }
        map
    }
    val affectedProfilesBySubId = remember(nodesById, profiles) {
        val map = HashMap<String, MutableList<Pair<AccountProfile, NodeSummary>>>()
        for (profile in profiles) {
            val pinned = profile.pinnedNodeId ?: continue
            val node = nodesById[pinned] ?: continue
            val subId = node.sourceId ?: continue
            map.getOrPut(subId) { mutableListOf() }.add(profile to node)
        }
        map
    }
    val runningNode = remember(nodesById, state.targetNodeId) {
        state.targetNodeId?.let { nodesById[it] }
    }
    val defaultNode = remember(nodesById, defaultNodeId) {
        defaultNodeId?.let { nodesById[it] }
    }
    val rulesSource = remember(runningNode, defaultNode) { rulesSourceInfo(runningNode ?: defaultNode) }
    val visibleNodes = remember(nodes, searchQuery, activeFilter, subscriptionLabelById) {
        filterNodes(nodes, searchQuery, activeFilter, subscriptionLabelById)
    }
    val locateNodeId = defaultNodeId ?: state.targetNodeId
    val selectedVisibleIndex = remember(visibleNodes, locateNodeId) {
        val id = locateNodeId ?: return@remember -1
        visibleNodes.indexOfFirst { it.id == id }
    }
    val isFiltered = searchQuery.isNotBlank() || activeFilter != NodeListFilter.ALL
    val firstNodeListIndex = 2 + (if (subscriptions.isNotEmpty()) 1 + subscriptions.size else 0) + 1

    val scrolled by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(Modifier.fillMaxWidth()) {
                CompactTopBar(
                    title = "代理",
                    onBack = onBack,
                    backTestTag = "proxy_back_button",
                    scrolled = scrolled,
                    actions = {
                        IconButton(onClick = { showRulesSheet = true }) {
                            Icon(
                                imageVector = AppIcons.Info,
                                contentDescription = "分流规则说明",
                            )
                        }
                    },
                )
                if (busy) {
                    BusyProgressStrip(reducedMotion = reducedMotion)
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = AIBrowserDimens.MaxFormWidth)
                    .testTag("proxy_screen_list"),
                contentPadding = PaddingValues(horizontal = AIBrowserDimens.ScreenPadding, vertical = 10.dp),
            ) {
                // 0: 统一代理状态卡（当前运行核心 + 全局默认 + 全代理 / 规则分流双端紧凑行）
                item(key = "proxy_modes_section", contentType = "modes_overview") {
                    ProxyStatusCard(
                        state = state,
                        defaultNodeId = defaultNodeId,
                        runningNode = runningNode,
                        defaultNode = defaultNode,
                        hasAnyNodes = nodes.isNotEmpty(),
                        subscriptionLabelById = subscriptionLabelById,
                        loadEndpoints = loadEndpoints,
                        busy = busy,
                        onRetry = onRetry,
                        onChooseTag = onChooseTag,
                        onShowRulesInfo = { showRulesSheet = true },
                    )
                    Spacer(Modifier.height(AIBrowserDimens.SectionSpacing))
                }

                // 1: 扫码与多方式导入区
                item(key = "proxy_import_section", contentType = "import_panel") {
                    ImportSection(
                        pasteText = pasteText,
                        onPasteTextChange = {
                            pasteText = it
                            if (clipboardFeedback != null) clipboardFeedback = null
                        },
                        clipboardFeedback = clipboardFeedback,
                        busy = busy,
                        onPasteFromClipboard = {
                            val clipText = readClipboardPlainText(context)
                            if (clipText != null) {
                                pasteText = clipText
                                clipboardFeedback = "已粘贴，点击「导入文本」生效"
                            } else {
                                clipboardFeedback = "剪贴板为空"
                            }
                        },
                        onSubmitText = {
                            val trimmed = pasteText.trim()
                            if (trimmed.isNotEmpty()) {
                                clipboardFeedback = null
                                onImportText(trimmed)
                            }
                        },
                        onImportFile = onImportFile,
                        onScanQr = onScanQr,
                        onImportQr = onImportQr,
                    )
                    Spacer(Modifier.height(AIBrowserDimens.SectionSpacing))
                }

                // 订阅（有订阅时才显示，避免空状态占位冗余卡片）
                if (subscriptions.isNotEmpty()) {
                    item(key = "proxy_subscriptions_header", contentType = "section_header") {
                        SectionLabel(title = "订阅", countText = "${subscriptions.size}")
                        Spacer(Modifier.height(8.dp))
                    }
                    itemsIndexed(
                        items = subscriptions,
                        key = { _, sub -> "sub_${sub.id}" },
                        contentType = { _, _ -> "subscription" },
                    ) { index, subscription ->
                        SubscriptionRow(
                            subscription = subscription,
                            nodeCount = nodeCountBySourceId[subscription.id] ?: 0,
                            affectedProfileCount = affectedProfilesBySubId[subscription.id]?.size ?: 0,
                            index = index,
                            total = subscriptions.size,
                            busy = busy,
                            onRefresh = { onRefresh(subscription.id) },
                            onRemove = { pendingRemoveSubId = subscription.id },
                        )
                        if (index == subscriptions.lastIndex) {
                            Spacer(Modifier.height(AIBrowserDimens.SectionSpacing))
                        }
                    }
                }

                // 节点区标题 + 按需搜索/筛选
                item(key = "proxy_nodes_header", contentType = "nodes_header") {
                    NodesHeader(
                        totalCount = nodes.size,
                        visibleCount = visibleNodes.size,
                        isFiltered = isFiltered,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        activeFilter = activeFilter,
                        onFilterSelect = { activeFilterName = it.name },
                        canLocateSelected = selectedVisibleIndex >= 0 && visibleNodes.size > 10,
                        onLocateSelected = {
                            if (selectedVisibleIndex >= 0) {
                                val targetIndex = firstNodeListIndex + selectedVisibleIndex
                                coroutineScope.launch {
                                    if (reducedMotion) listState.scrollToItem(targetIndex)
                                    else listState.animateScrollToItem(targetIndex)
                                }
                            }
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                }

                if (nodes.isEmpty()) {
                    item(key = "proxy_nodes_empty", contentType = "empty_nodes") {
                        EmptyNodesSurface()
                    }
                } else if (visibleNodes.isEmpty()) {
                    item(key = "proxy_nodes_filtered_empty", contentType = "filtered_empty_nodes") {
                        FilteredEmptyNodesSurface(
                            onClearFilter = {
                                searchQuery = ""
                                activeFilterName = NodeListFilter.ALL.name
                            },
                        )
                    }
                } else {
                    itemsIndexed(
                        items = visibleNodes,
                        key = { _, node -> node.id },
                        contentType = { _, _ -> "proxy_node" },
                    ) { index, node ->
                        val isDefault = node.id == defaultNodeId
                        val isRunning = node.id == state.targetNodeId
                        val fullTagInvalid = isRunning &&
                            state.full is ModeState.Blocked &&
                            state.full.code == "NO_PROXY_EGRESS"
                        val pinnedCount = pinnedProfilesByNodeId[node.id]?.size ?: 0
                        NodeRow(
                            node = node,
                            index = index,
                            total = visibleNodes.size,
                            isDefault = isDefault,
                            isRunning = isRunning,
                            runningState = state,
                            pinnedProfileCount = pinnedCount,
                            sourceLabel = node.sourceId?.let { subscriptionLabelById[it] ?: "订阅" },
                            fullTagNeedsAttention = fullTagInvalid,
                            loadEndpoints = loadEndpoints,
                            busy = busy,
                            onSelect = { onSelect(node.id) },
                            onQuickChooseTag = { onChooseTag(node.id) },
                            onOpenMenu = { activeNodeSheetId = node.id },
                        )
                    }
                }

                item(key = "proxy_bottom_spacer", contentType = "spacer") {
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }

    val sheetNode = activeNodeSheetId?.let { nodesById[it] }
    if (sheetNode != null) {
        val isDefault = sheetNode.id == defaultNodeId
        val isRunning = sheetNode.id == state.targetNodeId
        val showChooseTag = supportsFullOutboundTagSelection(sheetNode, isRunning, state.full)
        val pinnedProfiles = pinnedProfilesByNodeId[sheetNode.id].orEmpty()
        NodeActionSheet(
            node = sheetNode,
            sourceLabel = sheetNode.sourceId?.let { subscriptionLabelById[it] ?: "订阅" },
            isDefault = isDefault,
            isRunning = isRunning,
            pinnedProfiles = pinnedProfiles,
            showChooseTag = showChooseTag,
            loadEndpoints = loadEndpoints,
            busy = busy,
            onDismiss = { activeNodeSheetId = null },
            onChooseTag = {
                val id = sheetNode.id
                activeNodeSheetId = null
                onChooseTag(id)
            },
            onRemove = {
                val id = sheetNode.id
                activeNodeSheetId = null
                pendingDeleteNodeId = id
            },
        )
    }

    val deleteNode = pendingDeleteNodeId?.let { nodesById[it] }
    if (deleteNode != null) {
        val affectedProfiles = pinnedProfilesByNodeId[deleteNode.id].orEmpty()
        if (affectedProfiles.isEmpty()) {
            DeleteNodeConfirmDialog(
                node = deleteNode,
                isDefault = deleteNode.id == defaultNodeId,
                isRunning = deleteNode.id == state.targetNodeId,
                onDismiss = { pendingDeleteNodeId = null },
                onConfirm = {
                    val id = deleteNode.id
                    pendingDeleteNodeId = null
                    onRemoveNode(id)
                },
            )
        } else {
            RebindAndDeleteNodeSheet(
                deletingNode = deleteNode,
                affectedProfiles = affectedProfiles,
                allNodes = nodes,
                subscriptions = subscriptions,
                defaultNodeId = defaultNodeId,
                isRunning = deleteNode.id == state.targetNodeId,
                busy = busy,
                loadEndpoints = loadEndpoints,
                onDismiss = { pendingDeleteNodeId = null },
                onConfirm = { replacementNodeId ->
                    val id = deleteNode.id
                    pendingDeleteNodeId = null
                    onRebindAndRemoveNode(id, replacementNodeId)
                },
            )
        }
    }

    val removeSub = pendingRemoveSubId?.let { id -> subscriptions.firstOrNull { it.id == id } }
    if (removeSub != null) {
        RemoveSubscriptionDialog(
            subscription = removeSub,
            nodeCount = nodeCountBySourceId[removeSub.id] ?: 0,
            affectedProfiles = affectedProfilesBySubId[removeSub.id].orEmpty(),
            onDismiss = { pendingRemoveSubId = null },
            onConfirm = {
                val id = removeSub.id
                pendingRemoveSubId = null
                onRemoveSubscription(id)
            },
        )
    }

    if (showRulesSheet) {
        RulesInfoSheet(
            rulesSource = rulesSource,
            onDismiss = { showRulesSheet = false },
        )
    }
}

@Composable
private fun BusyProgressStrip(reducedMotion: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("proxy_busy_indicator"),
    ) {
        if (reducedMotion) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(AppIcons.Hourglass, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("正在处理…", style = MaterialTheme.typography.labelMedium)
                }
            }
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
        }
    }
}

@Composable
private fun ProxyStatusCard(
    state: ProxyState,
    defaultNodeId: String?,
    runningNode: NodeSummary?,
    defaultNode: NodeSummary?,
    hasAnyNodes: Boolean,
    subscriptionLabelById: Map<String, String>,
    busy: Boolean,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onRetry: (RouteMode) -> Unit,
    onChooseTag: (String) -> Unit,
    onShowRulesInfo: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    val hasRunning = state.targetNodeId != null
    val runningDiffersFromDefault = hasRunning && state.targetNodeId != defaultNodeId
    val primaryNode = runningNode ?: defaultNode
    val canChooseActiveTag = runningNode != null &&
        supportsFullOutboundTagSelection(runningNode, isSelected = true, fullState = state.full)

    val runningBadgeBg: Color
    val runningBadgeFg: Color
    when {
        state.full is ModeState.Ready || state.rules is ModeState.Ready -> {
            runningBadgeBg = colors.readyContainer
            runningBadgeFg = colors.onReadyContainer
        }
        state.full is ModeState.Blocked && state.rules is ModeState.Blocked -> {
            runningBadgeBg = scheme.errorContainer
            runningBadgeFg = scheme.onErrorContainer
        }
        else -> {
            runningBadgeBg = scheme.secondaryContainer
            runningBadgeFg = scheme.onSecondaryContainer
        }
    }

    GroupedSurface(modifier = Modifier.testTag("proxy_active_node_banner")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 14.dp, end = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = when {
                            runningNode != null -> runningNode.label
                            hasRunning -> "当前运行节点不可见"
                            defaultNode != null -> defaultNode.label
                            defaultNodeId != null -> "默认节点不可用"
                            else -> "未设置默认代理"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (hasRunning) {
                        CompactTagBadge("当前运行", runningBadgeBg, runningBadgeFg)
                    }
                    if ((!hasRunning && defaultNodeId != null) || (hasRunning && state.targetNodeId == defaultNodeId)) {
                        CompactTagBadge("全局默认", scheme.primaryContainer, scheme.onPrimaryContainer)
                    }
                }
                val meta = when {
                    primaryNode != null -> buildList {
                        add(nodeTypeLabel(primaryNode.upstreamType))
                        add(primaryNode.sourceId?.let { subscriptionLabelById[it] ?: "订阅" } ?: "手动")
                        primaryNode.fullOutboundTag?.let { add("出口：$it") }
                        if (!hasRunning) add("核心未运行")
                    }.joinToString(" · ")
                    hasRunning -> "请在下方重新选择节点或刷新订阅"
                    defaultNodeId != null -> "原默认节点已不存在，请在下方重新选择"
                    hasAnyNodes -> "在下方点选节点设为全局默认，或为账号单独固定代理"
                    else -> "导入配置并选择节点后自动启动双端口"
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (primaryNode != null) EndpointLines(primaryNode, loadEndpoints)
            }
            if (canChooseActiveTag && runningNode != null) {
                TextButton(
                    onClick = { onChooseTag(runningNode.id) },
                    enabled = !busy,
                    modifier = Modifier
                        .heightIn(min = AIBrowserDimens.MinTouchTarget)
                        .testTag("proxy_active_choose_tag_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(AppIcons.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (runningNode.fullOutboundTag != null) "换出口" else "选出口")
                }
            }
        }

        if (runningDiffersFromDefault) {
            InsetDivider(startIndent = 16.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                    .testTag("proxy_default_vs_actual_strip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CompactTagBadge("全局默认", scheme.primaryContainer, scheme.onPrimaryContainer)
                Text(
                    text = when {
                        defaultNode != null -> defaultNode.label
                        defaultNodeId != null -> "默认节点不可用"
                        else -> "未设置（当前仅运行账号固定节点）"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

            }
        }

        InsetDivider(startIndent = 16.dp)

        ModeStatusRow(
            mode = RouteMode.FULL,
            modeState = state.full,
            hasTargetNode = hasRunning,
            targetNode = runningNode,
            busy = busy,
            onRetry = { onRetry(RouteMode.FULL) },
            onChooseTag = runningNode?.let { node -> { onChooseTag(node.id) } },
            onShowRulesInfo = null,
        )

        InsetDivider(startIndent = 44.dp)

        ModeStatusRow(
            mode = RouteMode.RULES,
            modeState = state.rules,
            hasTargetNode = hasRunning,
            targetNode = runningNode,
            busy = busy,
            onRetry = { onRetry(RouteMode.RULES) },
            onChooseTag = null,
            onShowRulesInfo = onShowRulesInfo,
        )
    }
}

@Composable
private fun ModeStatusRow(
    mode: RouteMode,
    modeState: ModeState,
    hasTargetNode: Boolean,
    targetNode: NodeSummary?,
    busy: Boolean,
    onRetry: () -> Unit,
    onChooseTag: (() -> Unit)?,
    onShowRulesInfo: (() -> Unit)?,
) {
    val isFull = mode == RouteMode.FULL
    val scheme = MaterialTheme.colorScheme
    val entryStatus = remember(mode, modeState, hasTargetNode) {
        modeEntryStatus(mode, modeState, hasTargetNode)
    }
    val canRetry = !busy && (hasTargetNode || modeState !is ModeState.Idle)
    val showQuickTag = isFull &&
        onChooseTag != null &&
        modeState is ModeState.Blocked &&
        modeState.code == "NO_PROXY_EGRESS"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(if (isFull) "proxy_mode_card_full" else "proxy_mode_card_rules")
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusGlyph(entryStatus.availability, size = 16.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (isFull) "全代理" else "按规则分流",
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                        maxLines = 1,
                    )
                    Text(
                        text = modeStateLabel(modeState),
                        style = MaterialTheme.typography.labelSmall,
                        color = when (modeState) {
                            is ModeState.Ready -> AIBrowserTheme.colors.ready
                            is ModeState.Blocked -> scheme.error
                            is ModeState.Starting -> scheme.primary
                            else -> scheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
                val portLine = when (modeState) {
                    is ModeState.Ready -> "本机  127.0.0.1:${modeState.port}"
                    ModeState.Starting -> "正在分配本机端口…"
                    ModeState.Paused -> "转发已暂停"
                    ModeState.Idle -> "未启动"
                    is ModeState.Blocked -> "端口未开放"
                }
                Text(
                    text = portLine,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = if (modeState is ModeState.Ready) FontFamily.Monospace else FontFamily.Default,
                    ),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(if (isFull) "proxy_port_full" else "proxy_port_rules"),
                )
            }

            if (onShowRulesInfo != null && modeState !is ModeState.Blocked) {
                TextButton(
                    onClick = onShowRulesInfo,
                    modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("规则", style = MaterialTheme.typography.labelMedium)
                }
            }

            IconButton(
                onClick = onRetry,
                enabled = canRetry,
                modifier = Modifier.testTag(if (isFull) "proxy_retry_full" else "proxy_retry_rules"),
            ) {
                Icon(
                    imageVector = AppIcons.Refresh,
                    contentDescription = if (isFull) "重试全代理" else "重试分流",
                    tint = if (canRetry) scheme.onSurfaceVariant else scheme.onSurfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        if (modeState is ModeState.Blocked) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = scheme.errorContainer,
                contentColor = scheme.onErrorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 10.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag(if (isFull) "proxy_error_full" else "proxy_error_rules"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = modeErrorDescription(modeState.code, mode, targetNode),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (showQuickTag && onChooseTag != null) {
                        FilledTonalButton(
                            onClick = onChooseTag,
                            enabled = !busy,
                            modifier = Modifier
                                .heightIn(min = AIBrowserDimens.MinTouchTarget)
                                .testTag("proxy_full_blocked_choose_tag"),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                        ) {
                            Icon(AppIcons.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("选择出口标签")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportSection(
    pasteText: String,
    onPasteTextChange: (String) -> Unit,
    clipboardFeedback: String?,
    busy: Boolean,
    onPasteFromClipboard: () -> Unit,
    onSubmitText: () -> Unit,
    onImportFile: () -> Unit,
    onScanQr: () -> Unit,
    onImportQr: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(title = "导入配置")
        GroupedSurface(modifier = Modifier.testTag("proxy_import_card")) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            ) {
                val fontScale = LocalDensity.current.fontScale
                val fourAcross = maxWidth >= 380.dp && fontScale <= 1.2f

                if (!fourAcross) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ImportActionTile(
                                icon = AppIcons.QrScanner,
                                label = "相机扫码",
                                emphasized = true,
                                horizontal = true,
                                enabled = !busy,
                                onClick = onScanQr,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("proxy_scan_qr_button"),
                            )
                            ImportActionTile(
                                icon = AppIcons.QrImage,
                                label = "二维码图片",
                                emphasized = false,
                                horizontal = true,
                                enabled = !busy,
                                onClick = onImportQr,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("proxy_import_qr_button"),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ImportActionTile(
                                icon = AppIcons.FileOpen,
                                label = "导入文件",
                                emphasized = false,
                                horizontal = true,
                                enabled = !busy,
                                onClick = onImportFile,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("proxy_import_file_button"),
                            )
                            ImportActionTile(
                                icon = AppIcons.Paste,
                                label = "剪贴板",
                                contentDesc = "从剪贴板粘贴",
                                emphasized = false,
                                horizontal = true,
                                enabled = !busy,
                                onClick = onPasteFromClipboard,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("proxy_paste_clipboard_button"),
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ImportActionTile(
                            icon = AppIcons.QrScanner,
                            label = "相机扫码",
                            emphasized = true,
                            horizontal = false,
                            enabled = !busy,
                            onClick = onScanQr,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("proxy_scan_qr_button"),
                        )
                        ImportActionTile(
                            icon = AppIcons.QrImage,
                            label = "二维码图片",
                            emphasized = false,
                            horizontal = false,
                            enabled = !busy,
                            onClick = onImportQr,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("proxy_import_qr_button"),
                        )
                        ImportActionTile(
                            icon = AppIcons.FileOpen,
                            label = "导入文件",
                            emphasized = false,
                            horizontal = false,
                            enabled = !busy,
                            onClick = onImportFile,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("proxy_import_file_button"),
                        )
                        ImportActionTile(
                            icon = AppIcons.Paste,
                            label = "剪贴板",
                            contentDesc = "从剪贴板粘贴",
                            emphasized = false,
                            horizontal = false,
                            enabled = !busy,
                            onClick = onPasteFromClipboard,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("proxy_paste_clipboard_button"),
                        )
                    }
                }
            }

            InsetDivider(startIndent = 0.dp)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = pasteText,
                    onValueChange = onPasteTextChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("proxy_import_text_input"),
                    enabled = !busy,
                    minLines = 1,
                    maxLines = 4,
                    shape = MaterialTheme.shapes.medium,
                    label = { Text("粘贴配置文本或订阅地址") },
                    placeholder = { Text("分享链接、订阅 URL 或 Xray JSON") },
                    trailingIcon = if (pasteText.isNotEmpty() && !busy) {
                        {
                            IconButton(
                                onClick = { onPasteTextChange("") },
                                modifier = Modifier.testTag("proxy_import_clear_button"),
                            ) {
                                Icon(AppIcons.Close, contentDescription = "清空输入内容")
                            }
                        }
                    } else {
                        null
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = clipboardFeedback ?: "支持分享链接、订阅与 JSON",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = onSubmitText,
                        enabled = !busy && pasteText.isNotBlank(),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .heightIn(min = AIBrowserDimens.MinTouchTarget)
                            .testTag("proxy_import_submit_button"),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        Text("导入文本")
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportActionTile(
    icon: ImageVector,
    label: String,
    emphasized: Boolean,
    horizontal: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDesc: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (emphasized) scheme.primaryContainer else scheme.surfaceContainerLow
    val fg = if (emphasized) scheme.onPrimaryContainer else scheme.onSurface
    val activeFg = if (enabled) fg else fg.copy(alpha = 0.4f)

    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.then(
            if (contentDesc != null) Modifier.semantics { contentDescription = contentDesc } else Modifier,
        ),
        shape = MaterialTheme.shapes.medium,
        color = bg,
        contentColor = fg,
    ) {
        if (horizontal) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = AIBrowserDimens.MinTouchTarget)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = activeFg,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = activeFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = activeFg,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = activeFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SubscriptionRow(
    subscription: SubscriptionSummary,
    nodeCount: Int,
    affectedProfileCount: Int,
    index: Int,
    total: Int,
    busy: Boolean,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    val lastSync = remember(subscription.lastSuccessMs) { formatSubscriptionTimestamp(subscription.lastSuccessMs) }
    val scheme = MaterialTheme.colorScheme
    val shape = groupedItemShape(index, total)
    val subtitle = buildList {
        add("$nodeCount 个节点")
        if (affectedProfileCount > 0) add("$affectedProfileCount 个账号固定")
        add(lastSync)
    }.joinToString(" · ")

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("proxy_subscription_${subscription.id}"),
        shape = shape,
        color = AIBrowserTheme.colors.card,
        contentColor = scheme.onSurface,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = subscription.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !busy,
                    modifier = Modifier.testTag("proxy_sub_refresh_${subscription.id}"),
                ) {
                    Icon(
                        imageVector = AppIcons.Refresh,
                        contentDescription = "刷新订阅：${subscription.label}",
                        tint = scheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onRemove,
                    enabled = !busy,
                    modifier = Modifier.testTag("proxy_sub_remove_${subscription.id}"),
                ) {
                    Icon(
                        imageVector = AppIcons.Delete,
                        contentDescription = "删除订阅：${subscription.label}",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (index < total - 1) {
                InsetDivider(startIndent = 16.dp)
            }
        }
    }
}

@Composable
private fun NodesHeader(
    totalCount: Int,
    visibleCount: Int,
    isFiltered: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    activeFilter: NodeListFilter,
    onFilterSelect: (NodeListFilter) -> Unit,
    canLocateSelected: Boolean,
    onLocateSelected: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionLabel(
            title = "代理节点",
            countText = if (isFiltered) "$visibleCount / $totalCount" else "$totalCount",
            trailing = if (canLocateSelected) {
                {
                    TextButton(
                        onClick = onLocateSelected,
                        modifier = Modifier
                            .heightIn(min = AIBrowserDimens.MinTouchTarget)
                            .testTag("proxy_locate_selected_button"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(AppIcons.Locate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("定位")
                    }
                }
            } else {
                null
            },
        )

        if (totalCount > 4 || isFiltered) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_node_search_input"),
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                placeholder = { Text("搜索节点、协议或订阅") },
                leadingIcon = {
                    Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(onClick = { onSearchQueryChange("") }) {
                            Icon(AppIcons.Close, contentDescription = "清空筛选关键词")
                        }
                    }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NodeListFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = activeFilter == filter,
                        onClick = { onFilterSelect(filter) },
                        modifier = Modifier
                            .heightIn(min = AIBrowserDimens.MinTouchTarget)
                            .testTag("proxy_filter_${filter.name.lowercase()}"),
                        label = { Text(filter.label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EndpointLines(node: NodeSummary, load: suspend (String) -> List<NodeEndpoint>, expanded: Boolean = false) {
    var result by remember(node.id, node.contentVersion) { mutableStateOf<List<NodeEndpoint>?>(null) }
    LaunchedEffect(node.id, node.contentVersion) { result = load(node.id) }
    val endpoints = result ?: return
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    if (expanded && endpoints.size > 1) {
        Text("配置的服务器（${endpoints.size}）", style = style, color = color)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
            items(endpoints.size) { index ->
                val endpoint = endpoints[index]
                Text(listOfNotNull(endpoint.address, endpoint.transport).joinToString(" · "), style = style, color = color)
            }
        }
    } else {
        val line = when (endpoints.size) {
            0 -> "服务器地址不可用"
            1 -> listOfNotNull("服务器  ${endpoints[0].address}", endpoints[0].transport).joinToString(" · ")
            else -> "服务器  ${endpoints[0].address} 等 ${endpoints.size} 项"
        }
        Text(line, style = style, color = color, maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun NodeRow(
    node: NodeSummary,
    index: Int,
    total: Int,
    isDefault: Boolean,
    isRunning: Boolean,
    runningState: ProxyState,
    pinnedProfileCount: Int,
    sourceLabel: String?,
    fullTagNeedsAttention: Boolean,
    busy: Boolean,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onSelect: () -> Unit,
    onQuickChooseTag: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    val shape = groupedItemShape(index, total)
    val bg: Color = when {
        isDefault -> scheme.primaryContainer.copy(alpha = if (colors.isDark) 0.42f else 0.55f)
        isRunning -> scheme.secondaryContainer.copy(alpha = if (colors.isDark) 0.36f else 0.48f)
        else -> colors.card
    }
    val runningBadgeBg: Color
    val runningBadgeFg: Color
    when {
        runningState.full is ModeState.Ready || runningState.rules is ModeState.Ready -> {
            runningBadgeBg = colors.readyContainer
            runningBadgeFg = colors.onReadyContainer
        }
        runningState.full is ModeState.Blocked && runningState.rules is ModeState.Blocked -> {
            runningBadgeBg = scheme.errorContainer
            runningBadgeFg = scheme.onErrorContainer
        }
        else -> {
            runningBadgeBg = scheme.secondaryContainer
            runningBadgeFg = scheme.onSecondaryContainer
        }
    }

    val metaLine = buildList {
        add(nodeTypeLabel(node.upstreamType))
        if (sourceLabel != null) add(sourceLabel)
        if (pinnedProfileCount > 0) add("$pinnedProfileCount 个账号固定")
        when {
            fullTagNeedsAttention -> add("需指定全代理出口")
            node.fullOutboundTag != null -> add("出口：${node.fullOutboundTag}")
        }
    }.joinToString(" · ")

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .selectable(
                selected = isDefault,
                enabled = !busy,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .testTag("proxy_node_${node.id}"),
        shape = shape,
        color = bg,
        contentColor = scheme.onSurface,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RadioButton(selected = isDefault, onClick = null)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = node.label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isDefault || isRunning) FontWeight.SemiBold else FontWeight.Normal,
                            color = scheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (isDefault) {
                            CompactTagBadge("默认", scheme.primaryContainer, scheme.onPrimaryContainer)
                        }
                        if (isRunning) {
                            CompactTagBadge("运行中", runningBadgeBg, runningBadgeFg)
                        }
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (fullTagNeedsAttention) scheme.error else scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    EndpointLines(node, loadEndpoints)
                }
                if (fullTagNeedsAttention) {
                    TextButton(
                        onClick = onQuickChooseTag,
                        enabled = !busy,
                        modifier = Modifier
                            .heightIn(min = AIBrowserDimens.MinTouchTarget)
                            .testTag("proxy_node_tag_${node.id}"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("选出口", color = scheme.error)
                    }
                }
                IconButton(
                    onClick = onOpenMenu,
                    enabled = !busy,
                ) {
                    Icon(
                        imageVector = AppIcons.MoreVert,
                        contentDescription = "节点操作：${node.label}",
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (index < total - 1) {
                InsetDivider(startIndent = 52.dp)
            }
        }
    }
}

@Composable
private fun NodeActionSheet(
    node: NodeSummary,
    sourceLabel: String?,
    isDefault: Boolean,
    isRunning: Boolean,
    pinnedProfiles: List<AccountProfile>,
    showChooseTag: Boolean,
    busy: Boolean,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onDismiss: () -> Unit,
    onChooseTag: () -> Unit,
    onRemove: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val meta = buildList {
        add(nodeTypeLabel(node.upstreamType))
        add(sourceLabel ?: "手动导入")
        node.fullOutboundTag?.let { add("全代理出口：$it") }
    }.joinToString(" · ")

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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isDefault) {
                        CompactTagBadge("默认", scheme.primaryContainer, scheme.onPrimaryContainer)
                    }
                    if (isRunning) {
                        CompactTagBadge(
                            "运行中",
                            AIBrowserTheme.colors.readyContainer,
                            AIBrowserTheme.colors.onReadyContainer,
                        )
                    }
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                EndpointLines(node, loadEndpoints, expanded = true)
                if (pinnedProfiles.isNotEmpty()) {
                    val names = pinnedProfiles.take(4).joinToString("、") { it.name }
                    val suffix = if (pinnedProfiles.size > 4) " 等 ${pinnedProfiles.size} 个账号" else ""
                    Text(
                        text = "固定使用此节点的账号：$names$suffix",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            InsetDivider(startIndent = 0.dp)
            if (showChooseTag) {
                SheetActionRow(
                    icon = AppIcons.Tune,
                    label = if (node.fullOutboundTag != null) "更换全代理出口" else "选择全代理出口",
                    subtitle = node.fullOutboundTag?.let { "当前：$it" },
                    enabled = !busy,
                    onClick = onChooseTag,
                    modifier = Modifier.testTag("proxy_node_tag_${node.id}"),
                )
            }
            SheetActionRow(
                icon = AppIcons.Delete,
                label = "删除节点",
                subtitle = if (pinnedProfiles.isNotEmpty()) "需先选择 ${pinnedProfiles.size} 个固定账号的迁移目标" else null,
                destructive = true,
                enabled = !busy,
                onClick = onRemove,
                modifier = Modifier.testTag("proxy_node_remove_${node.id}"),
            )
        }
    }
}

@Composable
private fun DeleteNodeConfirmDialog(
    node: NodeSummary,
    isDefault: Boolean,
    isRunning: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val body = when {
        isDefault && isRunning -> "「${node.label}」是当前全局默认且正在运行的节点，删除后会断开正在使用的连接并清除默认设置。"
        isRunning -> "「${node.label}」正在运行中，删除后会断开当前连接。"
        isDefault -> "「${node.label}」是当前全局默认节点，删除后跟随默认代理的账号将暂无默认节点。"
        else -> "确定删除代理节点「${node.label}」？"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除代理节点？", style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .heightIn(min = AIBrowserDimens.MinTouchTarget)
                    .testTag("proxy_delete_node_confirm"),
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

@Composable
private fun RebindAndDeleteNodeSheet(
    deletingNode: NodeSummary,
    affectedProfiles: List<AccountProfile>,
    allNodes: List<NodeSummary>,
    subscriptions: List<SubscriptionSummary>,
    defaultNodeId: String?,
    isRunning: Boolean,
    busy: Boolean,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onDismiss: () -> Unit,
    onConfirm: (replacementNodeId: String?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors

    var searchQuery by rememberSaveable(deletingNode.id) { mutableStateOf("") }
    var targetKind by rememberSaveable(deletingNode.id) { mutableStateOf("NONE") } // NONE, DEFAULT, NODE
    var targetNodeId by rememberSaveable(deletingNode.id) { mutableStateOf<String?>(null) }
    var showAllAffected by remember(deletingNode.id) { mutableStateOf(false) }
    val endpointCache = remember { mutableStateMapOf<String, List<NodeEndpoint>>() }

    val subscriptionLabelById = remember(subscriptions) {
        subscriptions.associate { it.id to it.label }
    }
    val otherNodes = remember(allNodes, deletingNode.id) {
        allNodes.filter { it.id != deletingNode.id }
    }
    val remainingDefaultNode = remember(otherNodes, defaultNodeId, deletingNode.id) {
        if (defaultNodeId == null || defaultNodeId == deletingNode.id) null
        else otherNodes.firstOrNull { it.id == defaultNodeId }
    }
    val filteredOtherNodes = remember(otherNodes, searchQuery, subscriptionLabelById) {
        filterPickerNodes(otherNodes, searchQuery, PickerSourceFilter.ALL, subscriptionLabelById)
    }
    val selectedReplacementNode = remember(otherNodes, targetKind, targetNodeId) {
        if (targetKind == "NODE") otherNodes.firstOrNull { it.id == targetNodeId } else null
    }
    val canConfirm = !busy && (targetKind == "DEFAULT" || (targetKind == "NODE" && selectedReplacementNode != null))

    val defaultOptionSubtitle = when {
        remainingDefaultNode != null -> "将跟随当前默认：${remainingDefaultNode.label} · ${nodeTypeLabel(remainingDefaultNode.upstreamType)}"
        defaultNodeId == deletingNode.id -> "此节点同时为全局默认，删除后将变为未设置"
        else -> "当前未设置全局默认代理，迁移后需重新设置"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.card,
        contentColor = scheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = "删除节点并迁移账号",
                    style = MaterialTheme.typography.titleMedium,
                )
                val statusHint = when {
                    isRunning && defaultNodeId == deletingNode.id -> "「${deletingNode.label}」（全局默认 · 运行中）"
                    isRunning -> "「${deletingNode.label}」（当前运行中）"
                    defaultNodeId == deletingNode.id -> "「${deletingNode.label}」（全局默认）"
                    else -> "「${deletingNode.label}」"
                }
                Text(
                    text = statusHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = colors.warningContainer,
                contentColor = colors.onWarningContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("rebind_delete_affected_profiles"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "以下 ${affectedProfiles.size} 个账号固定使用了此节点：",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val shown = if (showAllAffected) affectedProfiles else affectedProfiles.take(5)
                    Text(
                        text = shown.joinToString("、") { it.name } +
                            if (!showAllAffected && affectedProfiles.size > 5) " 等" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (affectedProfiles.size > 5) {
                        TextButton(
                            onClick = { showAllAffected = !showAllAffected },
                            colors = ButtonDefaults.textButtonColors(contentColor = colors.onWarningContainer),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                        ) {
                            Text(if (showAllAffected) "收起" else "展开全部 ${affectedProfiles.size} 个账号")
                        }
                    }
                }
            }

            if (otherNodes.size > 4 || searchQuery.isNotBlank()) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("rebind_delete_search_input"),
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    placeholder = { Text("搜索替代节点名称、协议或订阅") },
                    leadingIcon = {
                        Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(AppIcons.Close, contentDescription = "清空搜索关键词")
                            }
                        }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
            }

            InsetDivider(startIndent = 0.dp)

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .selectableGroup()
                    .testTag("rebind_delete_options_list"),
            ) {
                item(key = "rebind_follow_default", contentType = "follow_default") {
                    FollowDefaultOptionRow(
                        title = "改回跟随默认代理",
                        subtitle = defaultOptionSubtitle,
                        defaultNode = remainingDefaultNode,
                        selected = targetKind == "DEFAULT",
                        enabled = !busy,
                        endpointCache = endpointCache,
                        loadEndpoints = loadEndpoints,
                        onSelect = {
                            targetKind = "DEFAULT"
                            targetNodeId = null
                        },
                        testTag = "rebind_delete_option_default",
                    )
                    InsetDivider(startIndent = 0.dp)
                }

                if (otherNodes.isNotEmpty()) {
                    item(key = "rebind_nodes_header", contentType = "section_header") {
                        Text(
                            text = "批量改绑到其他节点（${filteredOtherNodes.size}）",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }

                if (otherNodes.isNotEmpty() && filteredOtherNodes.isEmpty()) {
                    item(key = "rebind_filtered_empty", contentType = "empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "没有匹配的替代节点",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { searchQuery = "" }) {
                                Text("清除搜索")
                            }
                        }
                    }
                } else {
                    itemsIndexed(
                        items = filteredOtherNodes,
                        key = { _, candidate -> candidate.id },
                        contentType = { _, _ -> "rebind_node" },
                    ) { index, candidate ->
                        ProxyPickerNodeRow(
                            node = candidate,
                            selected = targetKind == "NODE" && targetNodeId == candidate.id,
                            isGlobalDefault = candidate.id == defaultNodeId,
                            sourceLabel = candidate.sourceId?.let { subscriptionLabelById[it] ?: "订阅" },
                            enabled = !busy,
                            endpointCache = endpointCache,
                            loadEndpoints = loadEndpoints,
                            onSelect = {
                                targetKind = "NODE"
                                targetNodeId = candidate.id
                            },
                            testTag = "rebind_delete_option_${candidate.id}",
                        )
                        if (index < filteredOtherNodes.lastIndex) {
                            InsetDivider(startIndent = 56.dp)
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.75.dp, color = colors.divider)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val summaryText = when {
                    targetKind == "DEFAULT" -> "将把 ${affectedProfiles.size} 个账号改为跟随默认代理，然后删除此节点。"
                    selectedReplacementNode != null -> "将把 ${affectedProfiles.size} 个账号批量改绑到「${selectedReplacementNode.label}」，然后删除此节点。"
                    else -> "请先在上方选择迁移目标，或取消删除。"
                }
                Text(
                    text = summaryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        enabled = !busy,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = AIBrowserDimens.MinTouchTarget)
                            .testTag("rebind_delete_cancel"),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text("取消")
                    }
                    Button(
                        onClick = {
                            if (targetKind == "DEFAULT") onConfirm(null)
                            else if (selectedReplacementNode != null) onConfirm(selectedReplacementNode.id)
                        },
                        enabled = canConfirm,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = scheme.error,
                            contentColor = scheme.onError,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = AIBrowserDimens.MinTouchTarget)
                            .testTag("rebind_delete_confirm"),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Text("迁移并删除")
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoveSubscriptionDialog(
    subscription: SubscriptionSummary,
    nodeCount: Int,
    affectedProfiles: List<Pair<AccountProfile, NodeSummary>>,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移除订阅「${subscription.label}」？", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "将移除订阅内的 $nodeCount 个节点。如果全局默认节点来自此订阅，会保留一份手动配置。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
                if (affectedProfiles.isNotEmpty()) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colors.warningContainer,
                        contentColor = colors.onWarningContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("proxy_sub_remove_affected_profiles"),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "影响 ${affectedProfiles.size} 个固定了此订阅节点的账号：",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            affectedProfiles.take(8).forEach { (profile, node) ->
                                Text(
                                    text = "• ${profile.name}（${node.label}）",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (affectedProfiles.size > 8) {
                                Text(
                                    text = "…等共 ${affectedProfiles.size} 个账号",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Text(
                                text = "这些账号需要重新选择代理节点后才能继续浏览。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = scheme.error,
                    contentColor = scheme.onError,
                ),
                modifier = Modifier
                    .heightIn(min = AIBrowserDimens.MinTouchTarget)
                    .testTag("proxy_sub_remove_confirm"),
            ) {
                Text("移除订阅")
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

@Composable
private fun RulesInfoSheet(
    rulesSource: RulesSourceInfo,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AIBrowserTheme.colors.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "分流规则说明",
                style = MaterialTheme.typography.titleMedium,
            )
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("proxy_rules_source_strip"),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = rulesSource.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = rulesSource.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = "全代理与规则分流使用各自独立的本机回环端口，互不影响且不会跨模式回退。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun EmptyNodesSurface() {
    GroupedSurface(modifier = Modifier.testTag("proxy_nodes_empty_card")) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("还没有代理节点", style = MaterialTheme.typography.titleSmall)
            Text(
                text = "可通过上方扫码、选文件或粘贴链接导入",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FilteredEmptyNodesSurface(onClearFilter: () -> Unit) {
    GroupedSurface {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("没有匹配的节点", style = MaterialTheme.typography.titleSmall)
            OutlinedButton(
                onClick = onClearFilter,
                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
            ) {
                Text("清除筛选")
            }
        }
    }
}

private fun readClipboardPlainText(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    val clip = clipboard.primaryClip ?: return null
    if (clip.itemCount <= 0) return null
    return clip.getItemAt(0)
        ?.coerceToText(context)
        ?.toString()
        ?.takeIf { it.isNotEmpty() }
}
