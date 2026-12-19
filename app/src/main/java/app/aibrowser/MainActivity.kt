package app.aibrowser

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.aibrowser.browser.ProfileFiles
import app.aibrowser.imports.*
import app.aibrowser.model.*
import app.aibrowser.proxy.config.ConfigImporter
import app.aibrowser.proxy.config.ParsedImport
import app.aibrowser.ui.components.ResolvedProfileProxy
import app.aibrowser.ui.components.resolveProfileProxy
import app.aibrowser.ui.entry.EntryEditorScreen
import app.aibrowser.ui.home.LauncherScreen
import app.aibrowser.ui.home.isRetryableProxyError
import app.aibrowser.ui.home.proxyErrorMessage
import app.aibrowser.ui.profiles.ProfilesScreen
import app.aibrowser.ui.proxy.ProxyScreen
import app.aibrowser.ui.theme.AIBrowserTheme
import com.google.zxing.client.android.Intents
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

private enum class Page { HOME, EDIT, PROFILES, PROXY }
private data class Confirmation(val title: String, val body: String, val result: CompletableDeferred<Boolean>)
private data class Tags(val nodeId: String, val choices: List<String>)

class MainActivity : ComponentActivity() {
    companion object {
        internal const val ACTION_SHOW_LIBRARY = "app.aibrowser.SHOW_LIBRARY"
    }

    private val graph get() = application as AIBrowserApplication
    private val visibility = Binder()
    private var sequence = 0L
    private var showLibrary by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            // Launchers may push a second MainActivity above the background browser task.
            finish()
            return
        }
        setContent { AIBrowserTheme { Library() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_SHOW_LIBRARY) showLibrary = true
    }

    override fun onStart() {
        super.onStart()
        graph.coordinator.reportVisible(visibility, ++sequence, true)
        graph.coordinator.ensureStarted()
    }
    override fun onStop() {
        graph.coordinator.reportVisible(visibility, ++sequence, false)
        super.onStop()
    }

    @Composable
    private fun Library() {
        val store = graph.store
        val configs = graph.configRepository
        val coordinator = graph.coordinator
        val downloader = remember { SubscriptionDownload(store, configs, coordinator) }
        val entries by store.entries.collectAsState()
        val profiles by store.profiles.collectAsState()
        val nodes by store.nodes.collectAsState()
        val subscriptions by store.subscriptions.collectAsState()
        val proxy by coordinator.state.collectAsState()
        val defaultNodeId by coordinator.defaultNodeId.collectAsState()
        val minimizedEntryId by coordinator.minimizedEntryId.collectAsState()
        val scope = rememberCoroutineScope()
        val notices = remember { SnackbarHostState() }
        var page by rememberSaveable { mutableStateOf(Page.HOME) }
        var editId by rememberSaveable { mutableStateOf<String?>(null) }
        val drafts = rememberSaveableStateHolder()
        val proxyDraft = remember { mutableStateOf("") }
        val draftKey = if (page == Page.EDIT) "edit:$editId" else page.name
        LaunchedEffect(showLibrary) {
            if (showLibrary) {
                // Keep interrupted drafts for the next visit to that screen.
                page = Page.HOME
                showLibrary = false
            }
        }
        var openingEntryId by rememberSaveable { mutableStateOf<String?>(null) }
        var profilePickerTargetId by rememberSaveable { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var confirmation by remember { mutableStateOf<Confirmation?>(null) }
        var tags by remember { mutableStateOf<Tags?>(null) }
        fun notify(
            text: String,
            actionLabel: String? = null,
            onAction: (() -> Unit)? = null,
        ) {
            scope.launch {
                notices.currentSnackbarData?.dismiss()
                val res = notices.showSnackbar(
                    message = text,
                    actionLabel = actionLabel,
                    withDismissAction = actionLabel == null,
                    duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                )
                if (res == SnackbarResult.ActionPerformed) onAction?.invoke()
            }
        }
        fun runAction(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            scope.launch {
                try { block() }
                catch (cancel: CancellationException) { throw cancel }
                catch (e: Exception) { notify(humanError(e)) }
                finally { busy = false; confirmation = null }
            }
        }
        suspend fun confirm(title: String, body: String): Boolean {
            val answer = CompletableDeferred<Boolean>()
            confirmation = Confirmation(title, body, answer)
            return try { answer.await() } finally { confirmation = null }
        }
        suspend fun refresh(id: String) {
            val result = downloader.refresh(id) { host, direct ->
                confirm(if (direct) "直接获取订阅？" else "订阅服务已重定向",
                    if (direct) "本次将直接连接 " + host + " 获取配置。"
                    else "通过全代理连接新的订阅服务 " + host + "？")
            }
            if (coordinator.state.value.targetNodeId == null && coordinator.defaultNodeId.value == null &&
                store.readSettings().selectedNodeId == null
            ) {
                store.nodes.value.firstOrNull { it.sourceId == id }?.let { coordinator.select(it.id) }
            }
            notify(if (result.report.issues.any { it.code == "FULL_OUTBOUND_TAG_INVALID" })
                "原全代理出口已失效，请重新选择；规则端单独启用。"
            else reportText(result.report) + if (result.keptSelectedSnapshot) " · 已保留当前节点" else "")
        }
        suspend fun importParsed(data: ParsedImport) {
            val report = configs.importParsed(data)
            if (data.nodes.isNotEmpty() && coordinator.defaultNodeId.value == null &&
                store.readSettings().selectedNodeId == null && coordinator.state.value.targetNodeId == null
            ) {
                store.nodes.value.firstOrNull()?.let { coordinator.select(it.id) }
            }
            for (url in data.subscriptionUrls) {
                val sub = configs.registerSubscription(url)
                // Registration is local; the downloader asks before first direct network access.
                refresh(sub.id)
            }
            if (data.subscriptionUrls.isEmpty()) notify(reportText(report))
        }
        fun importText(text: String) = runAction {
            importParsed(withContext(Dispatchers.Default) { ConfigImporter.parse(text) })
        }
        val camera = rememberLauncherForActivityResult(ScanContract()) { result ->
            result.contents?.let(::importText)
        }
        val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runAction {
                val parsed = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { ConfigImporter.parse(it) }
                        ?: throw ImportFailure("INVALID_INPUT")
                }
                importParsed(parsed)
            }
        }
        val qr = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) runAction {
                val parsed = withContext(Dispatchers.IO) { ConfigImporter.parse(readQr(contentResolver, uri)) }
                importParsed(parsed)
            }
        }
        LaunchedEffect(store) {
            try {
                store.initialize()
                for (profile in store.deletingProfiles()) {
                    withContext(Dispatchers.IO) { ProfileFiles.clear(this@MainActivity, profile.storageKey) }
                    store.finishDeleteProfile(profile.id)
                }
            } catch (e: Exception) { notify(humanError(e)) }
        }
        var previousEntry by rememberSaveable { mutableStateOf<String?>(null) }
        var restoreEntry by rememberSaveable { mutableStateOf<String?>(null) }
        val browser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                result.data?.getStringExtra("closed_lease")?.let(coordinator::end)
            }
            val recovered = result.data?.getStringExtra("recover_entry")
            if (result.resultCode == RESULT_FIRST_USER && recovered != null && recovered == previousEntry) {
                restoreEntry = recovered
            }
            previousEntry = null
        }
        suspend fun acquireAfterHandoff(id: String): BrowserLaunch {
            // A closing Gecko process can briefly own the previous Profile's directory lock.
            val deadline = android.os.SystemClock.elapsedRealtime() + 12_000
            while (true) {
                try { return coordinator.acquire(id) }
                catch (e: Exception) {
                    if (e.message != "PROFILE_BUSY" || android.os.SystemClock.elapsedRealtime() >= deadline) throw e
                    delay(150)
                }
            }
        }
        fun openSnapshot(launch: BrowserLaunch, name: String?) {
            previousEntry = launch.lease.entryId
            try {
                browser.launch(Intent().setClassName(this@MainActivity, "app.aibrowser.browser.BrowserActivity")
                    .putExtra("launch", launch).putExtra("profileName", name))
            } catch (e: Exception) {
                previousEntry = null
                throw e
            }
        }
        fun openEntry(id: String) {
            if (busy) return
            val item = store.entries.value.firstOrNull { it.entry.id == id } ?: return
            if (item.profile.state == ProfileState.DELETING) {
                notify("账号「${item.profile.name}」正在清理删除")
                return
            }
            val resolved = resolveProfileProxy(
                item.profile.pinnedNodeId,
                coordinator.defaultNodeId.value,
                store.nodes.value.associateBy { it.id },
            )
            when (resolved) {
                is ResolvedProfileProxy.PinnedMissing -> {
                    notify("账号「${item.profile.name}」的固定代理已缺失", actionLabel = "去修改") {
                        profilePickerTargetId = item.profile.id
                        page = Page.PROFILES
                    }
                    return
                }
                is ResolvedProfileProxy.InheritUnset -> {
                    page = Page.PROXY
                    notify("请先导入或选择默认代理配置")
                    return
                }
                is ResolvedProfileProxy.InheritReady,
                is ResolvedProfileProxy.PinnedReady,
                -> Unit
            }
            val targetNodeId = resolved.effectiveNodeId
            busy = true
            openingEntryId = id
            scope.launch {
                try {
                    val launch = acquireAfterHandoff(id)
                    openSnapshot(launch, item.profile.name)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    val code = e.message
                    when {
                        code == "BROWSER_OPEN" -> {
                            val background = store.entries.value.firstOrNull { it.entry.id == coordinator.minimizedEntryId.value }
                            if (background == null) notify(humanError(e))
                            else notify("请先关闭后台应用「${background.entry.title}」再切换", actionLabel = "恢复") {
                                if (coordinator.minimizedEntryId.value == background.entry.id) openEntry(background.entry.id)
                            }
                        }
                        code == "NO_PROXY_EGRESS" && targetNodeId != null -> {
                            notify(humanError(e), actionLabel = "选出口") {
                                runAction {
                                    val available = configs.fullOutboundCandidates(targetNodeId)
                                    if (available.isEmpty()) page = Page.PROXY
                                    else tags = Tags(targetNodeId, available)
                                }
                            }
                        }
                        code == "NO_NODE" && item.profile.pinnedNodeId != null -> {
                            notify("账号「${item.profile.name}」的固定代理不可用", actionLabel = "去修改") {
                                profilePickerTargetId = item.profile.id
                                page = Page.PROFILES
                            }
                        }
                        isRetryableProxyError(code) -> {
                            notify(humanError(e), actionLabel = "重试") { openEntry(id) }
                        }
                        else -> {
                            notify(humanError(e), actionLabel = "代理设置") { page = Page.PROXY }
                        }
                    }
                } finally {
                    openingEntryId = null
                    busy = false
                    confirmation = null
                }
            }
        }
        LaunchedEffect(restoreEntry) {
            val id = restoreEntry ?: return@LaunchedEffect
            openingEntryId = id
            try {
                val item = store.readEntry(id) ?: throw ImportFailure("INVALID_INPUT")
                coordinator.ensureStarted()
                val restored = withTimeoutOrNull(20_000) {
                    acquireAfterHandoff(id)
                } ?: throw ImportFailure("PROFILE_BUSY")
                openSnapshot(restored, item.profile.name)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                notify(humanError(e))
            } finally {
                openingEntryId = null
                restoreEntry = null
            }
        }
        val home = {
            drafts.removeState(draftKey)
            if (page == Page.PROXY) proxyDraft.value = ""
            page = Page.HOME
        }
        BackHandler(enabled = page != Page.HOME && confirmation == null && tags == null) { home() }
        Box(Modifier.fillMaxSize()) {
            when (page) {
                Page.HOME -> LauncherScreen(
                    entries = entries,
                    proxy = proxy,
                    nodes = nodes,
                    defaultNodeId = defaultNodeId,
                    openingEntryId = openingEntryId,
                    minimizedEntryId = minimizedEntryId,
                    onOpen = ::openEntry,
                    onRetryMode = { coordinator.retry(it) },
                    onRetryBlocked = {
                        val fullState = proxy.full
                        if (fullState is ModeState.Blocked && isRetryableProxyError(fullState.code)) {
                            coordinator.retry(RouteMode.FULL)
                        }
                        val rulesState = proxy.rules
                        if (rulesState is ModeState.Blocked && isRetryableProxyError(rulesState.code)) {
                            coordinator.retry(RouteMode.RULES)
                        }
                    },
                    onFixProfileProxy = { profileId ->
                        profilePickerTargetId = profileId
                        page = Page.PROFILES
                    },
                    onAdd = { editId = null; page = Page.EDIT },
                    onEdit = { editId = it; page = Page.EDIT },
                    onRemove = { id -> runAction { store.deleteEntry(id) } },
                    onProfiles = { page = Page.PROFILES },
                    onProxy = { page = Page.PROXY },
                )
                Page.EDIT -> drafts.SaveableStateProvider(draftKey) { EntryEditorScreen(
                    entry = entries.firstOrNull { it.entry.id == editId }?.entry,
                    profiles = profiles,
                    nodes = nodes,
                    defaultNodeId = defaultNodeId,
                    onBack = home,
                    onSave = { title, url, profileId, mode -> runAction {
                        val id = editId
                        if (id == null) store.createEntry(title, url, profileId, mode)
                        else store.updateEntry(id, title, url, profileId, mode)
                        home()
                    } },
                    onCreateProfile = { runAction { store.createProfile(it) } },
                ) }
                Page.PROFILES -> drafts.SaveableStateProvider(draftKey) { ProfilesScreen(
                    profiles = profiles,
                    entries = entries,
                    nodes = nodes,
                    subscriptions = subscriptions,
                    defaultNodeId = defaultNodeId,
                    busy = busy,
                    initialProxyPickerProfileId = profilePickerTargetId,
                    onConsumeInitialProxyPicker = { profilePickerTargetId = null },
                    loadEndpoints = configs::endpoints,
                    onBack = home,
                    onCreate = { runAction { store.createProfile(it) } },
                    onRename = { id, name -> runAction { store.renameProfile(id, name) } },
                    onSetProxy = { profileId, nodeId -> runAction {
                        store.setProfileProxy(profileId, nodeId)
                        notify(if (nodeId == null) "已改为跟随默认代理" else "已固定代理节点")
                    } },
                    onClear = { id -> runAction {
                        val p = profiles.first { it.id == id }
                        withContext(Dispatchers.IO) { ProfileFiles.clear(this@MainActivity, p.storageKey) }
                        notify("已清除该 Profile 的浏览数据")
                    } },
                    onDelete = { id -> runAction { graph.deleteProfile(id) } },
                    onOpenProxy = { drafts.removeState(draftKey); page = Page.PROXY },
                ) }
                Page.PROXY -> drafts.SaveableStateProvider(draftKey) { ProxyScreen(
                    pasteDraft = proxyDraft,
                    state = proxy,
                    defaultNodeId = defaultNodeId,
                    nodes = nodes,
                    subscriptions = subscriptions,
                    profiles = profiles,
                    busy = busy,
                    loadEndpoints = configs::endpoints,
                    onBack = home,
                    onImportText = ::importText,
                    onScanQr = {
                        if (packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
                            camera.launch(ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt("将配置二维码置于取景框中")
                                .setOrientationLocked(false)
                                .setBeepEnabled(false)
                                .setBarcodeImageEnabled(false)
                                .addExtra(Intents.Scan.SHOW_MISSING_CAMERA_PERMISSION_DIALOG, true)
                                .addExtra(Intents.Scan.MISSING_CAMERA_PERMISSION_DIALOG_MESSAGE,
                                    "请允许使用相机，或返回后选择「二维码图片」导入。"))
                        } else notify("未检测到相机，可选择「二维码图片」导入")
                    },
                    onImportFile = { file.launch(arrayOf("*/*")) },
                    onImportQr = { qr.launch(arrayOf("image/*")) },
                    onSelect = { coordinator.select(it) },
                    onRetry = { coordinator.retry(it) },
                    onRefresh = { runAction { refresh(it) } },
                    onChooseTag = { id -> runAction {
                        val available = configs.fullOutboundCandidates(id)
                        if (available.isEmpty()) notify("这条配置没有可选择的代理出口")
                        else tags = Tags(id, available)
                    } },
                    onRemoveNode = { id -> runAction {
                        if (store.deleteNode(id, allowSelected = true)) notify("已删除代理节点")
                    } },
                    onRebindAndRemoveNode = { id, replacementId -> runAction {
                        val affectedCount = store.profiles.value.count { it.pinnedNodeId == id }
                        val replacementLabel = replacementId?.let { r ->
                            store.nodes.value.firstOrNull { it.id == r }?.label
                        }
                        if (store.rebindAndDeleteNode(id, replacementId, allowSelected = true)) {
                            notify(
                                when {
                                    affectedCount == 0 -> "已删除代理节点"
                                    replacementId == null -> "已删除节点，${affectedCount} 个账号已改为跟随默认代理"
                                    else -> "已删除节点，${affectedCount} 个账号已改绑到「${replacementLabel ?: "新节点"}」"
                                },
                            )
                        }
                    } },
                    onRemoveSubscription = { id -> runAction {
                        val res = store.deleteSubscription(id)
                        if (res.deleted) {
                            notify(
                                if (res.keptSelectedSnapshot) "已移除订阅，全局默认节点已保留为手动配置"
                                else "已移除订阅",
                            )
                        }
                    } },
                ) }
            }
            SnackbarHost(notices, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 8.dp))
        }
        confirmation?.let { c -> AlertDialog(onDismissRequest = { c.result.complete(false) },
            title = { Text(c.title) }, text = { Text(c.body) },
            confirmButton = { TextButton(onClick = { c.result.complete(true) }) { Text("继续") } },
            dismissButton = { TextButton(onClick = { c.result.complete(false) }) { Text("取消") } }) }
        tags?.let { t -> AlertDialog(onDismissRequest = { tags = null }, title = { Text("全代理出口") },
            text = { LazyColumn { items(t.choices) { tag ->
                TextButton(onClick = {
                    tags = null
                    runAction {
                        store.setFullOutboundTag(t.nodeId, tag)
                        if (coordinator.state.value.targetNodeId == t.nodeId) coordinator.retry(RouteMode.FULL)
                    }
                }) { Text(tag) }
            } } }, confirmButton = { TextButton(onClick = { tags = null }) { Text("关闭") } }) }
    }
}

private fun reportText(report: ImportReport): String {
    val first = report.issues.firstOrNull()
    return "新增 " + report.inserted + " · 已存在 " + report.unchanged +
        if (first == null) "" else " · " + report.issues.size + " 项失败（" +
            (first.row?.let { "第 " + it + " 行，" } ?: "") + first.code + "）"
}

private fun humanError(error: Exception): String = when (val code = error.message) {
    "PROFILE_IN_USE" -> "仍有入口使用这个 Profile，请先更换账号或移除这些入口。"
    "BROWSER_OPEN" -> "请先打开当前浏览入口，在菜单中关闭后再切换。"
    "PROFILE_BUSY" -> "请从浏览器菜单关闭当前会话，等待浏览器退出后重试。"
    "PROFILE_NOT_FOUND" -> "该账号 Profile 已不存在。"
    "NODE_ACTIVE", "NODE_IN_USE" -> "仍有账号固定使用此节点，请先迁移后再删除。"
    "NODE_NOT_FOUND" -> "目标代理节点已不存在。"
    "FENCE_UNAVAILABLE" -> "此设备尚未通过浏览器网络隔离检查。"
    "INVALID_INPUT", "INVALID_URL" -> "请检查名称、网址或配置格式。"
    "FULL_UNAVAILABLE" -> "全代理端口尚未就绪，订阅未更新。"
    "CANCELLED" -> "已取消"
    "NO_NODE", "NO_PROXY_EGRESS", "CORE_FAILED", "PORT_BUSY", "KEY_UNAVAILABLE",
    "UNSUPPORTED_ROUTE", "CONFIG_TOO_LARGE", "CONFIG_TRANSFER_FAILED", "STALE_LEASE",
    -> proxyErrorMessage(code)
    else -> "操作未完成" + (code?.takeIf { it.matches(Regex("[A-Z_0-9]{2,48}")) }?.let { " · " + it } ?: "")
}
