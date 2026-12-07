package app.aibrowser.ui.proxy

import app.aibrowser.model.ModeState
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.RouteMode
import app.aibrowser.proxy.config.upstream.enums.EConfigType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal const val BUILTIN_RULES_SOURCE_LABEL: String = "v2rayNG WHITE 2.3.15 / geo 202612062204"
internal const val CUSTOM_SCHEMA_SOURCE_LABEL: String = "自定义完整配置（保留原 JSON 路由）"

internal enum class NodeListFilter(val label: String) {
    ALL("全部"),
    MANUAL("手动"),
    SUBSCRIPTION("订阅"),
    CUSTOM("自定义 JSON"),
}

internal data class RulesSourceInfo(
    val title: String,
    val detail: String,
    val isCustomSchema: Boolean,
)

internal fun isCustomSchema(upstreamType: Int): Boolean =
    upstreamType == EConfigType.CUSTOM.value

internal fun nodeTypeLabel(upstreamType: Int): String = when (EConfigType.fromInt(upstreamType)) {
    EConfigType.VMESS -> "VMess"
    EConfigType.CUSTOM -> "自定义 JSON"
    EConfigType.SHADOWSOCKS -> "Shadowsocks"
    EConfigType.SOCKS -> "SOCKS"
    EConfigType.VLESS -> "VLESS"
    EConfigType.TROJAN -> "Trojan"
    EConfigType.WIREGUARD -> "WireGuard"
    EConfigType.HYSTERIA2 -> "Hysteria2"
    EConfigType.HYSTERIA -> "Hysteria"
    EConfigType.HTTP -> "HTTP"
    EConfigType.POLICYGROUP -> "策略组"
    EConfigType.PROXYCHAIN -> "代理链"
    null -> "协议 #$upstreamType"
}

internal fun supportsFullOutboundTagSelection(
    node: NodeSummary,
    isSelected: Boolean,
    fullState: ModeState,
): Boolean {
    if (isCustomSchema(node.upstreamType)) return true
    if (node.upstreamType == EConfigType.POLICYGROUP.value) return true
    if (node.upstreamType == EConfigType.PROXYCHAIN.value) return true
    if (node.fullOutboundTag != null) return true
    return isSelected && fullState is ModeState.Blocked && fullState.code == "NO_PROXY_EGRESS"
}

internal fun rulesSourceInfo(targetNode: NodeSummary?): RulesSourceInfo = when {
    targetNode == null -> RulesSourceInfo(
        title = BUILTIN_RULES_SOURCE_LABEL,
        detail = "普通节点默认使用内置分流规则；自定义完整 JSON 配置将保留原有路由与出站。",
        isCustomSchema = false,
    )

    isCustomSchema(targetNode.upstreamType) -> RulesSourceInfo(
        title = CUSTOM_SCHEMA_SOURCE_LABEL,
        detail = "规则分流保留自定义 JSON 中的路由顺序与出站；全代理仅经所选出口标签转发。",
        isCustomSchema = true,
    )

    else -> RulesSourceInfo(
        title = BUILTIN_RULES_SOURCE_LABEL,
        detail = "首次匹配：阻断 UDP/443 → Google 代理 → 私有地址与国内域名/IP 直连 → 其余默认代理。全代理不应用分流例外。",
        isCustomSchema = false,
    )
}

internal fun modeErrorDescription(
    code: String,
    mode: RouteMode,
    targetNode: NodeSummary?,
): String = when (code) {
    "NO_NODE" -> "尚未选择节点，请在下方选择或导入配置。"
    "INVALID_INPUT" -> "配置格式无效，请检查后重新导入。"
    "IMPORT_LIMIT" -> "导入内容超出限制（上限 8 MiB / 10,000 条）。"
    "CONFIG_TOO_LARGE" -> "编译后的配置超过 16 MiB 上限。"
    "CONFIG_TRANSFER_FAILED" -> "配置传输中断，请重试。"
    "KEY_UNAVAILABLE" -> "加密密钥不可用，请重新导入配置。"
    "NO_PROXY_EGRESS" -> if (mode == RouteMode.FULL && targetNode != null) {
        if (targetNode.fullOutboundTag != null) {
            "全代理出口「${targetNode.fullOutboundTag}」已失效，请重新选择。"
        } else {
            "存在多个可选出站，请指定全代理出口标签。"
        }
    } else {
        "未找到可用的代理出站。"
    }
    "UNSUPPORTED_ROUTE" -> "包含该模式暂不支持的路由或外部数据配置。"
    "PORT_BUSY" -> "本机端口被占用，请重试重新分配。"
    "CORE_FAILED" -> "代理核心启动失败，请重试或切换节点。"
    "FENCE_UNAVAILABLE" -> "浏览器网络隔离门控不可用。"
    "STALE_LEASE" -> "会话授权已过期，请返回重试。"
    "PROFILE_BUSY" -> "目标账号 Profile 正忙，请稍后重试。"
    "SITE_LOGIN_REFUSED" -> "网站拒绝当前出口登录，建议改用全代理或切换节点。"
    else -> "启动受阻（$code），请检查配置或重试。"
}

private val subscriptionTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.getDefault())

internal fun formatSubscriptionTimestamp(lastSuccessMs: Long?): String {
    if (lastSuccessMs == null || lastSuccessMs <= 0L) return "未同步"
    return runCatching {
        Instant.ofEpochMilli(lastSuccessMs)
            .atZone(ZoneId.systemDefault())
            .format(subscriptionTimeFormatter)
    }.getOrDefault("已同步")
}

internal fun filterNodes(
    nodes: List<NodeSummary>,
    query: String,
    filter: NodeListFilter,
    subscriptionLabelById: Map<String, String>,
): List<NodeSummary> {
    val trimmedQuery = query.trim()
    if (trimmedQuery.isEmpty() && filter == NodeListFilter.ALL) return nodes
    return nodes.filter { node ->
        val matchesCategory = when (filter) {
            NodeListFilter.ALL -> true
            NodeListFilter.MANUAL -> node.sourceId == null
            NodeListFilter.SUBSCRIPTION -> node.sourceId != null
            NodeListFilter.CUSTOM -> isCustomSchema(node.upstreamType)
        }
        if (!matchesCategory) {
            false
        } else if (trimmedQuery.isEmpty()) {
            true
        } else {
            node.label.contains(trimmedQuery, ignoreCase = true) ||
                nodeTypeLabel(node.upstreamType).contains(trimmedQuery, ignoreCase = true) ||
                (node.fullOutboundTag?.contains(trimmedQuery, ignoreCase = true) == true) ||
                (node.sourceId?.let { subscriptionLabelById[it] }?.contains(trimmedQuery, ignoreCase = true) == true)
        }
    }
}
