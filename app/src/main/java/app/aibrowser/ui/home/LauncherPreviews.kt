package app.aibrowser.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.aibrowser.model.AccountProfile
import app.aibrowser.model.AppEntry
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ModeState
import app.aibrowser.model.ProxyState
import app.aibrowser.model.RouteMode
import app.aibrowser.ui.theme.AIBrowserTheme

private val Work = AccountProfile(id = "p1", name = "工作", storageKey = "k1")
private val Personal = AccountProfile(id = "p2", name = "个人", storageKey = "k2")

private fun sample(id: String, title: String, url: String, profile: AccountProfile, mode: RouteMode) =
    EntryWithProfile(AppEntry(id, title, url, profile.id, mode, sortOrder = id.hashCode().toLong()), profile)

private val Templates = listOf(
    sample("e1", "GPT", "https://chatgpt.com/", AccountProfile("p0", "GPT", "k0"), RouteMode.FULL),
    sample("e2", "Gemini", "https://gemini.google.com/", AccountProfile("p3", "Gemini", "k3"), RouteMode.FULL),
)

private val Library = listOf(
    sample("e1", "ChatGPT", "https://chatgpt.com/", Work, RouteMode.FULL),
    sample("e2", "Gemini", "https://gemini.google.com/", Work, RouteMode.FULL),
    sample("e3", "Claude", "https://claude.ai/", Personal, RouteMode.FULL),
    sample("e4", "DeepSeek", "https://chat.deepseek.com/", Work, RouteMode.RULES),
    sample("e5", "Grok", "https://grok.com/", Personal, RouteMode.RULES),
    sample("e6", "Perplexity", "https://www.perplexity.ai/", Work, RouteMode.FULL),
    sample("e7", "Kimi", "https://kimi.moonshot.cn/", Personal, RouteMode.RULES),
    sample("e8", "豆包", "https://www.doubao.com/chat/", Personal, RouteMode.RULES),
)

private fun proxy(full: ModeState, rules: ModeState, target: String? = "node-1") =
    ProxyState(targetNodeId = target, selectionId = "sel", full = full, rules = rules)

private val Ready1 = ModeState.Ready(epoch = "a", port = 20808)
private val Ready2 = ModeState.Ready(epoch = "b", port = 20809)

@Composable
private fun Sample(entries: List<EntryWithProfile>, state: ProxyState, dark: Boolean = false) {
    AIBrowserTheme(darkTheme = dark) {
        LauncherScreen(
            entries = entries,
            proxy = state,
            nodes = listOf(NodeSummary("node-1", null, "东京", 5, null)),
            defaultNodeId = state.targetNodeId,
            openingEntryId = null,
            minimizedEntryId = if (state.full is ModeState.Ready) "e1" else null,
            onRetryMode = {},
            onRetryBlocked = {},
            onFixProfileProxy = {},
            onOpen = {},
            onAdd = {},
            onEdit = {},
            onRemove = {},
            onProfiles = {},
            onProxy = {},
        )
    }
}

@Preview(name = "360dp 浅色 · 首次打开", widthDp = 360, heightDp = 780, locale = "zh-rCN")
@Composable
private fun LauncherFirstRunPreview() =
    Sample(Templates, proxy(ModeState.Idle, ModeState.Idle, target = null))

@Preview(name = "360dp 浅色 · 双端就绪", widthDp = 360, heightDp = 780, locale = "zh-rCN")
@Composable
private fun LauncherReadyPreview() =
    Sample(Library, proxy(Ready1, Ready2))

@Preview(name = "360dp 深色 · 规则故障", widthDp = 360, heightDp = 780, locale = "zh-rCN")
@Composable
private fun LauncherDarkRulesDownPreview() =
    Sample(Library, proxy(Ready1, ModeState.Blocked("PORT_BUSY")), dark = true)

@Preview(name = "360dp 200% 大字号", widthDp = 360, heightDp = 780, fontScale = 2f, locale = "zh-rCN")
@Composable
private fun LauncherLargeFontPreview() =
    Sample(Library, proxy(Ready1, ModeState.Paused))

@Preview(name = "空列表", widthDp = 360, heightDp = 780, locale = "zh-rCN")
@Composable
private fun LauncherEmptyPreview() =
    Sample(emptyList(), proxy(Ready1, Ready2))

@Preview(name = "平板 840dp 浅色", widthDp = 840, heightDp = 600, locale = "zh-rCN")
@Composable
private fun LauncherTabletPreview() =
    Sample(Library, proxy(Ready1, Ready2))
