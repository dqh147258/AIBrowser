@file:OptIn(ExperimentalMaterial3Api::class)

package app.aibrowser.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.aibrowser.model.AccountProfile
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.SubscriptionSummary
import app.aibrowser.proxy.config.NodeEndpoint
import app.aibrowser.ui.proxy.nodeTypeLabel
import app.aibrowser.ui.theme.AIBrowserDimens
import app.aibrowser.ui.theme.AIBrowserTheme
import java.util.Locale
import kotlinx.coroutines.launch

@Immutable
internal sealed interface ResolvedProfileProxy {
    data class InheritReady(val node: NodeSummary) : ResolvedProfileProxy
    data class InheritUnset(val danglingDefaultId: String? = null) : ResolvedProfileProxy
    data class PinnedReady(val node: NodeSummary) : ResolvedProfileProxy
    data class PinnedMissing(val missingNodeId: String) : ResolvedProfileProxy

    val effectiveNode: NodeSummary?
        get() = when (this) {
            is InheritReady -> node
            is PinnedReady -> node
            is InheritUnset, is PinnedMissing -> null
        }

    val effectiveNodeId: String?
        get() = effectiveNode?.id

    val isPinned: Boolean
        get() = this is PinnedReady || this is PinnedMissing

    val isMissing: Boolean
        get() = this is PinnedMissing
}

internal fun resolveProfileProxy(
    pinnedNodeId: String?,
    defaultNodeId: String?,
    nodesById: Map<String, NodeSummary>,
): ResolvedProfileProxy = when {
    pinnedNodeId != null -> {
        val node = nodesById[pinnedNodeId]
        if (node != null) ResolvedProfileProxy.PinnedReady(node)
        else ResolvedProfileProxy.PinnedMissing(pinnedNodeId)
    }
    defaultNodeId != null -> {
        val node = nodesById[defaultNodeId]
        if (node != null) ResolvedProfileProxy.InheritReady(node)
        else ResolvedProfileProxy.InheritUnset(danglingDefaultId = defaultNodeId)
    }
    else -> ResolvedProfileProxy.InheritUnset(danglingDefaultId = null)
}

internal fun ResolvedProfileProxy.bindingSummary(): String = when (this) {
    is ResolvedProfileProxy.InheritReady -> "跟随默认 · ${node.label}"
    is ResolvedProfileProxy.InheritUnset -> if (danglingDefaultId != null) {
        "跟随默认 · 默认节点不可用"
    } else {
        "跟随默认 · 未设置默认代理"
    }
    is ResolvedProfileProxy.PinnedReady -> "固定代理 · ${node.label}"
    is ResolvedProfileProxy.PinnedMissing -> "固定代理已缺失 · 请重新选择"
}

internal fun ResolvedProfileProxy.compactTargetLabel(): String = when (this) {
    is ResolvedProfileProxy.InheritReady -> "跟随默认（${node.label}）"
    is ResolvedProfileProxy.InheritUnset -> if (danglingDefaultId != null) "默认节点不可用" else "跟随默认（未设置）"
    is ResolvedProfileProxy.PinnedReady -> "固定：${node.label}"
    is ResolvedProfileProxy.PinnedMissing -> "固定代理已缺失"
}

internal fun ResolvedProfileProxy.editorTargetLabel(): String = when (this) {
    is ResolvedProfileProxy.InheritReady -> "默认 · ${node.label}"
    is ResolvedProfileProxy.InheritUnset -> if (danglingDefaultId != null) "默认节点不可用" else "跟随默认（未设置）"
    is ResolvedProfileProxy.PinnedReady -> "固定 · ${node.label}"
    is ResolvedProfileProxy.PinnedMissing -> "固定代理已缺失"
}

@Composable
internal fun CompactTagBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
        )
    }
}

internal fun endpointCacheKey(node: NodeSummary): String = "${node.id}:${node.contentVersion}"

internal fun formatEndpointAnnotated(endpoints: List<NodeEndpoint>): AnnotatedString = buildAnnotatedString {
    when (endpoints.size) {
        0 -> append("服务器地址不可用")
        1 -> {
            val ep = endpoints[0]
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                append(ep.address)
            }
            ep.transport?.takeIf { it.isNotBlank() }?.let {
                append(" · ")
                append(it)
            }
        }
        else -> {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                append(endpoints[0].address)
            }
            append(" 等 ${endpoints.size} 项")
        }
    }
}

@Composable
internal fun LazyNodeEndpointText(
    node: NodeSummary,
    cache: MutableMap<String, List<NodeEndpoint>>,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    modifier: Modifier = Modifier,
) {
    val key = endpointCacheKey(node)
    val cached = cache[key]
    LaunchedEffect(key) {
        if (!cache.containsKey(key)) {
            cache[key] = loadEndpoints(node.id)
        }
    }
    val endpoints = cached ?: return
    val text = remember(endpoints) { formatEndpointAnnotated(endpoints) }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

internal enum class PickerSourceFilter(val label: String) {
    ALL("全部"),
    MANUAL("手动"),
    SUBSCRIPTION("订阅"),
}

internal fun filterPickerNodes(
    nodes: List<NodeSummary>,
    query: String,
    filter: PickerSourceFilter,
    subscriptionLabelById: Map<String, String>,
): List<NodeSummary> {
    val needle = query.trim().lowercase(Locale.ROOT)
    return nodes.filter { node ->
        val matchesFilter = when (filter) {
            PickerSourceFilter.ALL -> true
            PickerSourceFilter.MANUAL -> node.sourceId == null
            PickerSourceFilter.SUBSCRIPTION -> node.sourceId != null
        }
        if (!matchesFilter) return@filter false
        if (needle.isEmpty()) return@filter true
        val typeText = nodeTypeLabel(node.upstreamType).lowercase(Locale.ROOT)
        val sourceText = node.sourceId?.let { subscriptionLabelById[it] ?: "订阅" }?.lowercase(Locale.ROOT).orEmpty()
        val tagText = node.fullOutboundTag?.lowercase(Locale.ROOT).orEmpty()
        node.label.lowercase(Locale.ROOT).contains(needle) ||
            typeText.contains(needle) ||
            sourceText.contains(needle) ||
            tagText.contains(needle)
    }
}

@Composable
internal fun ProxyPickerNodeRow(
    node: NodeSummary,
    selected: Boolean,
    isGlobalDefault: Boolean,
    sourceLabel: String?,
    enabled: Boolean,
    endpointCache: MutableMap<String, List<NodeEndpoint>>,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onSelect: () -> Unit,
    testTag: String,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    val rowBg = if (selected) {
        scheme.primaryContainer.copy(alpha = if (colors.isDark) 0.40f else 0.52f)
    } else {
        Color.Transparent
    }
    val meta = remember(node.upstreamType, sourceLabel, node.fullOutboundTag) {
        buildList {
            add(nodeTypeLabel(node.upstreamType))
            add(sourceLabel ?: "手动")
            node.fullOutboundTag?.let { add("出口：$it") }
        }.joinToString(" · ")
    }

    Surface(
        color = rowBg,
        contentColor = scheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = node.label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = scheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isGlobalDefault) {
                        CompactTagBadge(
                            text = "全局默认",
                            containerColor = scheme.secondaryContainer,
                            contentColor = scheme.onSecondaryContainer,
                        )
                    }
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                LazyNodeEndpointText(
                    node = node,
                    cache = endpointCache,
                    loadEndpoints = loadEndpoints,
                )
            }
            if (selected) {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun FollowDefaultOptionRow(
    title: String,
    subtitle: String,
    defaultNode: NodeSummary?,
    selected: Boolean,
    enabled: Boolean,
    endpointCache: MutableMap<String, List<NodeEndpoint>>,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onSelect: () -> Unit,
    testTag: String,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = AIBrowserTheme.colors
    val rowBg = if (selected) {
        scheme.primaryContainer.copy(alpha = if (colors.isDark) 0.40f else 0.52f)
    } else {
        Color.Transparent
    }
    Surface(
        color = rowBg,
        contentColor = scheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    CompactTagBadge(
                        text = "默认",
                        containerColor = scheme.primaryContainer,
                        contentColor = scheme.onPrimaryContainer,
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (defaultNode != null) {
                    LazyNodeEndpointText(
                        node = defaultNode,
                        cache = endpointCache,
                        loadEndpoints = loadEndpoints,
                    )
                }
            }
            if (selected) {
                Icon(
                    imageVector = AppIcons.Check,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun ProfileProxyPickerSheet(
    profile: AccountProfile,
    nodes: List<NodeSummary>,
    subscriptions: List<SubscriptionSummary>,
    defaultNodeId: String?,
    busy: Boolean,
    loadEndpoints: suspend (String) -> List<NodeEndpoint>,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit,
    onOpenProxy: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reducedMotion = AIBrowserTheme.reducedMotion

    var searchQuery by rememberSaveable(profile.id) { mutableStateOf("") }
    var activeFilterName by rememberSaveable(profile.id) { mutableStateOf(PickerSourceFilter.ALL.name) }
    val endpointCache = remember { mutableStateMapOf<String, List<NodeEndpoint>>() }

    val activeFilter = remember(activeFilterName) {
        PickerSourceFilter.entries.firstOrNull { it.name == activeFilterName } ?: PickerSourceFilter.ALL
    }
    val subscriptionLabelById = remember(subscriptions) {
        subscriptions.associate { it.id to it.label }
    }
    val defaultNode = remember(nodes, defaultNodeId) {
        defaultNodeId?.let { id -> nodes.firstOrNull { it.id == id } }
    }
    val isMissingPinned = remember(profile.pinnedNodeId, nodes) {
        val pinned = profile.pinnedNodeId
        pinned != null && nodes.none { it.id == pinned }
    }
    val isFiltered = searchQuery.isNotBlank() || activeFilter != PickerSourceFilter.ALL
    val showFollowDefault = remember(searchQuery, activeFilter) {
        if (activeFilter != PickerSourceFilter.ALL) return@remember false
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        q.isEmpty() || "跟随默认代理".contains(q) || "default".contains(q)
    }
    val filteredNodes = remember(nodes, searchQuery, activeFilter, subscriptionLabelById) {
        filterPickerNodes(nodes, searchQuery, activeFilter, subscriptionLabelById)
    }
    val selectedNodeIndex = remember(filteredNodes, profile.pinnedNodeId) {
        val pinned = profile.pinnedNodeId ?: return@remember -1
        filteredNodes.indexOfFirst { it.id == pinned }
    }
    val nodeStartIndex = (if (showFollowDefault) 1 else 0) + 1

    val defaultSubtitle = when {
        defaultNode != null -> "当前：${defaultNode.label} · ${nodeTypeLabel(defaultNode.upstreamType)}"
        defaultNodeId != null -> "当前默认节点不可用"
        else -> "当前未设置全局默认代理"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = AIBrowserTheme.colors.card,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "选择代理节点",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "账号「${profile.name}」",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (nodes.isEmpty()) {
                    TextButton(
                        onClick = {
                            onDismiss()
                            onOpenProxy()
                        },
                        modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                    ) {
                        Text("导入代理")
                    }
                } else if (selectedNodeIndex >= 0 && filteredNodes.size > 8) {
                    TextButton(
                        onClick = {
                            val target = nodeStartIndex + selectedNodeIndex
                            scope.launch {
                                if (reducedMotion) listState.scrollToItem(target)
                                else listState.animateScrollToItem(target)
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = AIBrowserDimens.MinTouchTarget)
                            .testTag("profile_proxy_locate_selected"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(AppIcons.Locate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("定位")
                    }
                }
            }

            if (isMissingPinned) {
                InlineAlertBanner(
                    icon = AppIcons.Warning,
                    text = "原固定节点已缺失，请改为跟随默认或重新选择一个节点。",
                    isError = true,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            if (nodes.size > 4 || isFiltered) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_proxy_search_input"),
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        placeholder = { Text("搜索节点名称、协议或订阅") },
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
                    if (subscriptions.isNotEmpty() && (nodes.size > 6 || activeFilter != PickerSourceFilter.ALL)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PickerSourceFilter.entries.forEach { filter ->
                                FilterChip(
                                    selected = activeFilter == filter,
                                    onClick = { activeFilterName = filter.name },
                                    modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                                    label = { Text(filter.label) },
                                )
                            }
                        }
                    }
                }
            }

            InsetDivider(startIndent = 0.dp)

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .selectableGroup()
                    .testTag("profile_proxy_picker_list"),
            ) {
                if (showFollowDefault) {
                    item(key = "follow_default", contentType = "follow_default") {
                        FollowDefaultOptionRow(
                            title = "跟随默认代理",
                            subtitle = defaultSubtitle,
                            defaultNode = defaultNode,
                            selected = profile.pinnedNodeId == null,
                            enabled = !busy,
                            endpointCache = endpointCache,
                            loadEndpoints = loadEndpoints,
                            onSelect = { onSelect(null) },
                            testTag = "profile_proxy_option_default",
                        )
                        InsetDivider(startIndent = 0.dp)
                    }
                }

                item(key = "fixed_header", contentType = "section_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "固定使用指定节点",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (isFiltered) "${filteredNodes.size} / ${nodes.size}" else "${nodes.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        )
                    }
                }

                if (nodes.isEmpty()) {
                    item(key = "empty_nodes", contentType = "empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "还没有导入代理节点",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FilledTonalButton(
                                onClick = {
                                    onDismiss()
                                    onOpenProxy()
                                },
                                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                            ) {
                                Text("前往代理页导入")
                            }
                        }
                    }
                } else if (filteredNodes.isEmpty()) {
                    item(key = "filtered_empty", contentType = "filtered_empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "没有匹配的代理节点",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = {
                                    searchQuery = ""
                                    activeFilterName = PickerSourceFilter.ALL.name
                                },
                                modifier = Modifier.heightIn(min = AIBrowserDimens.MinTouchTarget),
                            ) {
                                Text("清除筛选")
                            }
                        }
                    }
                } else {
                    itemsIndexed(
                        items = filteredNodes,
                        key = { _, node -> node.id },
                        contentType = { _, _ -> "picker_node" },
                    ) { index, node ->
                        ProxyPickerNodeRow(
                            node = node,
                            selected = profile.pinnedNodeId == node.id,
                            isGlobalDefault = node.id == defaultNodeId,
                            sourceLabel = node.sourceId?.let { subscriptionLabelById[it] ?: "订阅" },
                            enabled = !busy,
                            endpointCache = endpointCache,
                            loadEndpoints = loadEndpoints,
                            onSelect = { onSelect(node.id) },
                            testTag = "profile_proxy_option_${node.id}",
                        )
                        if (index < filteredNodes.lastIndex) {
                            InsetDivider(startIndent = 56.dp)
                        }
                    }
                }
            }
        }
    }
}
