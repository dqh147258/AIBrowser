package app.aibrowser.browser

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.Process
import app.aibrowser.model.BrowserLaunch
import app.aibrowser.proxy.runtime.BrowserCoordinatorService
import app.aibrowser.proxy.runtime.IBrowserCoordinator
import app.aibrowser.proxy.runtime.IBrowserEvents
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.ContentDelegate
import org.mozilla.geckoview.GeckoSession.NavigationDelegate
import org.mozilla.geckoview.GeckoSession.PermissionDelegate
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse

internal class BrowserSessionHost(
    private val context: Context,
    val launch: BrowserLaunch,
    private val profileName: String?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pages = mutableListOf<Page>()
    private val formPrompts = BrowserFormPrompts()
    private val downloads = BrowserDownloads(scope, ::message)
    private val documents = BrowserDocuments(context, scope) { activity }
    private var activity: BrowserActivity? = null
    private var profile: ProfileHandle? = null
    private var config: File? = null
    private var runtime: GeckoRuntime? = null
    private var probe: GeckoSession? = null
    private var checkTimeout: Job? = null
    private var coordinator: IBrowserCoordinator? = null
    private var visible = false
    private var registered = false
    private var bound = false
    private var started = false
    private var ended = false
    private var terminal = false
    private var seq = 0L
    private var epoch = ""
    private var proofAccepted = false
    private var phase = "STARTING"
    private var code = ""
    private var notice = ""

    private val callback = object : IBrowserEvents.Stub() {
        override fun onNetworkState(phase: String, code: String, epoch: String) {
            scope.launch { networkChanged(phase, code, epoch) }
        }

        override fun onEnded() {
            scope.launch { end(notify = false) }
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (ended || terminal) return
            val remote = IBrowserCoordinator.Stub.asInterface(service)
            coordinator = remote
            scope.launch {
                registered = remoteCall { remote.registerBrowser(launch.lease.nonce, callback) } == true
                if (ended) return@launch
                if (!registered) fail("STALE_LEASE") else reportVisibility()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) = fail("STALE_LEASE")
        override fun onBindingDied(name: ComponentName) = fail("STALE_LEASE")
        override fun onNullBinding(name: ComponentName) = fail("STALE_LEASE")
    }

    fun attach(window: BrowserActivity) {
        activity = window
        runtime?.configurationChanged(window.resources.configuration)
        display()
        if (started) return
        started = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    profile = ProfileFiles.open(context, launch.storageKey)
                    config = BrowserPolicy.write(context, launch)
                }
                if (ended) return@launch
                bound = context.bindService(
                    Intent(context, BrowserCoordinatorService::class.java),
                    connection,
                    Context.BIND_AUTO_CREATE,
                )
                if (!bound) fail("STALE_LEASE")
            } catch (error: BrowserFailure) {
                fail(error.code)
            } catch (_: Exception) {
                fail("FENCE_UNAVAILABLE")
            }
        }
    }

    fun detach(window: BrowserActivity) {
        if (activity !== window) return
        formPrompts.cancelForActivity(window)
        downloads.cancel()
        window.detachGecko()
        activity = null
    }

    fun setVisible(window: BrowserActivity, shown: Boolean) {
        if (activity !== window || ended) return
        visible = shown
        if (!shown) cancelPageInteractions()
        reportVisibility()
        if (shown) deliverDocuments()
    }

    private fun reportVisibility() {
        val remote = coordinator ?: return
        if (!registered || ended) return
        val sequence = ++seq
        val shown = visible
        scope.launch {
            if (remoteCall { remote.reportVisible(launch.lease.nonce, callback.asBinder(), sequence, shown); true } != true) {
                fail("STALE_LEASE")
            }
        }
    }

    fun retry() {
        if (terminal || phase != "BLOCKED" || code == "FENCE_UNAVAILABLE") return
        val remote = coordinator ?: return
        scope.launch { remoteCall { remote.retry(launch.lease.nonce) } }
    }

    fun navigatesBack(): Boolean {
        val page = pages.lastOrNull() ?: return false
        if (ready && page.fullscreen) {
            page.session.exitFullScreen()
            return true
        }
        if (pages.size > 1) {
            removePopup(page.session)
            return true
        }
        if (!ready || !page.canGoBack) return false
        page.session.goBack()
        return true
    }

    private fun cancelPageInteractions() {
        formPrompts.cancel()
        downloads.cancel()
    }

    fun selectedDocuments(requestCode: Int, resultCode: Int, data: Intent?) {
        documents.completeFromPicker(requestCode, resultCode, data)
        deliverDocuments()
    }

    fun end(notify: Boolean = true) {
        if (ended) return
        ended = true
        cancelPageInteractions()
        documents.cancel()
        closeProbe()
        if (notify) {
            val remote = coordinator
            if (remote != null) scope.launch { remoteCall { remote.end(launch.lease.nonce) } }
        }
        activity?.detachGecko()
        activity?.finish()
        for (page in pages.asReversed()) {
            runCatching { page.session.flushSessionState() }
            runCatching { page.session.close() }
        }
        pages.clear()
        if (bound) runCatching { context.unbindService(connection) }
        val engine = runtime
        scope.launch(Dispatchers.IO) {
            runCatching { profile?.let { deleteTree(it.uploads) } }
        }
        if (engine == null) {
            runCatching { profile?.close() }
            Process.killProcess(Process.myPid())
            return
        }
        engine.setDelegate(::finishEngineProcess)
        runCatching { engine.shutdown() }
        scope.launch {
            delay(4_000)
            finishEngineProcess()
        }
    }

    private fun finishEngineProcess() {
        retireGeckoCrashHelper(context)
        Process.killProcess(Process.myPid())
    }

    private fun networkChanged(next: String, error: String, nextEpoch: String) {
        if (ended || terminal) return
        if (next != "READY") cancelPageInteractions()
        when (next) {
            "CHECKING" -> {
                if (nextEpoch.isEmpty() || (phase == next && nextEpoch == epoch && probe != null)) return
                phase = next
                code = ""
                epoch = nextEpoch
                proofAccepted = false
                startProbe(nextEpoch)
            }
            "READY", "PAUSED", "BLOCKED", "STARTING" -> {
                phase = next
                code = error
                if (next != "READY") {
                    closeProbe()
                } else {
                    epoch = nextEpoch
                    if (proofAccepted) beginWebPage()
                }
            }
            else -> return
        }
        display()
        deliverDocuments()
    }

    private fun startProbe(checkEpoch: String) {
        closeProbe()
        try {
            val directory = checkNotNull(profile)
            val policyFile = checkNotNull(config)
            val digest = BrowserPolicy.readDigest(context, launch) ?: throw BrowserFailure("FENCE_UNAVAILABLE")
            val engine = runtime ?: GeckoRuntime.create(
                context,
                GeckoRuntimeSettings.Builder()
                    .arguments(arrayOf("-profile", directory.directory.path))
                    .configFilePath(policyFile.path)
                    .isolatedProcessEnabled(true)
                    .appZygoteProcessEnabled(false)
                    .remoteDebuggingEnabled(false)
                    .consoleOutput(false)
                    .debugLogging(false)
                    .loginAutofillEnabled(false)
                    .extensionsWebAPIEnabled(false)
                    .build(),
            ).also {
                it.setActivityDelegate { GeckoResult.fromValue(null) }
                it.setServiceWorkerDelegate { GeckoResult.fromValue(null) }
                runtime = it
            }
            val session = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(true).build())
            probe = session
            var submitted = false
            session.navigationDelegate = object : NavigationDelegate {
                override fun onLoadRequest(s: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> =
                    if (s === probe && (request.uri == BrowserPolicy.PROBE_URL || request.uri == "about:blank")) {
                        GeckoResult.allow()
                    } else {
                        GeckoResult.deny()
                    }
            }
            session.contentDelegate = object : ContentDelegate {
                override fun onTitleChange(s: GeckoSession, title: String?) {
                    if (s !== probe || submitted || checkEpoch != epoch || title == null || !isUuid(title)) return
                    val remote = coordinator ?: return
                    submitted = true
                    scope.launch {
                        val confirmed = remoteCall { remote.confirmFence(launch.lease.nonce, digest, title) } == true
                        if (ended || terminal) return@launch
                        if (!confirmed) {
                            if (s === probe && phase == "CHECKING" && checkEpoch == epoch) {
                                fail("FENCE_UNAVAILABLE")
                            }
                            return@launch
                        }
                        proofAccepted = true
                        if (s === probe) closeProbe()
                        if (ready) beginWebPage()
                        display()
                    }
                }
            }
            session.open(engine)
            activity?.attachGecko(session)
            session.loadUri(BrowserPolicy.PROBE_URL)
            checkTimeout = scope.launch {
                delay(20_000)
                if (!proofAccepted && phase == "CHECKING" && epoch == checkEpoch) fail("FENCE_UNAVAILABLE")
            }
        } catch (_: Exception) {
            fail("FENCE_UNAVAILABLE")
        } catch (_: LinkageError) {
            fail("FENCE_UNAVAILABLE")
        }
    }

    private fun closeProbe() {
        checkTimeout?.cancel()
        checkTimeout = null
        probe?.let { session ->
            activity?.detachGecko(session)
            runCatching { session.close() }
        }
        probe = null
    }

    private fun beginWebPage() {
        if (!ready || pages.isNotEmpty()) return
        val engine = runtime ?: return fail("FENCE_UNAVAILABLE")
        val page = createPage()
        pages.add(page)
        page.origin = origin(launch.startUrl)
        page.session.open(engine)
        display()
        page.session.loadUri(launch.startUrl)
    }

    fun reloadPage() {
        if (visible && ready) pages.lastOrNull()?.session?.reload()
    }

    private fun createPage(): Page {
        val session = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(false).build())
        val page = Page(session)
        session.navigationDelegate = object : NavigationDelegate {
            override fun onLoadRequest(s: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> =
                allowNavigation(request.uri)

            override fun onSubframeLoadRequest(s: GeckoSession, request: NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny> =
                allowNavigation(request.uri, isSubframe = true)

            override fun onLocationChange(
                s: GeckoSession,
                url: String?,
                permissions: List<PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean,
            ) {
                if (url != null) {
                    if (page.lastUrl != null && page.lastUrl != url) {
                        formPrompts.cancel(s)
                        documents.cancel(s)
                    }
                    page.lastUrl = url
                    if (BrowserPolicy.isRemoteUrl(url)) page.origin = origin(url)
                }
                if (pages.lastOrNull() === page) display()
            }

            override fun onCanGoBack(s: GeckoSession, canGoBack: Boolean) {
                page.canGoBack = canGoBack
            }

            override fun onNewSession(s: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                if (!ready || pages.lastOrNull()?.session !== s || !safePage(uri) || pages.size >= 4) {
                    return GeckoResult.fromValue(null)
                }
                formPrompts.cancel(s)
                val popup = createPage()
                popup.origin = origin(uri)
                pages.add(popup)
                activity?.postUi { display() }
                return GeckoResult.fromValue(popup.session)
            }

            override fun onLoadError(s: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String> {
                val detail = if (error.category == WebRequestError.ERROR_CATEGORY_SECURITY) {
                    "无法验证网站的安全连接"
                } else {
                    "网页请求未完成"
                }
                if (ready && pages.lastOrNull() === page) message(detail)
                val localPage = "<!doctype html><meta charset=utf-8><title>$detail</title><p>$detail</p>"
                return GeckoResult.fromValue("data:text/html;charset=utf-8,${Uri.encode(localPage)}")
            }
        }
        session.contentDelegate = object : ContentDelegate {
            override fun onFullScreen(s: GeckoSession, fullScreen: Boolean) {
                page.fullscreen = fullScreen
                if (pages.lastOrNull() === page) display()
            }

            override fun onCloseRequest(s: GeckoSession) { removePopup(s) }
            override fun onExternalResponse(s: GeckoSession, response: WebResponse) {
                val window = activity
                if (window == null || !ready || !visible || pages.lastOrNull() !== page) {
                    runCatching { response.body?.close() }
                    return
                }
                val source = page.lastUrl
                downloads.offer(window, response) {
                    ready && visible && activity === window && pages.lastOrNull() === page && source == page.lastUrl
                }
            }
            override fun onCrash(s: GeckoSession) = fail("BROWSER_STOPPED")
            override fun onKill(s: GeckoSession) = fail("BROWSER_STOPPED")
        }
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(s: GeckoSession, url: String) {
                formPrompts.cancel(s)
                page.progress = 0
                if (pages.lastOrNull() === page) display()
            }
            override fun onProgressChange(s: GeckoSession, progress: Int) {
                page.progress = progress
                if (pages.lastOrNull() === page) activity?.pageProgress(if (ready) progress else null)
            }
            override fun onPageStop(s: GeckoSession, success: Boolean) {
                page.progress = null
                if (pages.lastOrNull() === page) {
                    if (success) notice = ""
                    display()
                }
            }
        }
        session.permissionDelegate = object : PermissionDelegate {
            override fun onAndroidPermissionsRequest(s: GeckoSession, permissions: Array<out String>?, callback: PermissionDelegate.Callback) {
                callback.reject()
            }

            override fun onMediaPermissionRequest(
                s: GeckoSession,
                uri: String,
                video: Array<out PermissionDelegate.MediaSource>?,
                audio: Array<out PermissionDelegate.MediaSource>?,
                callback: PermissionDelegate.MediaCallback,
            ) {
                callback.reject()
            }

            override fun onContentPermissionRequest(
                s: GeckoSession,
                permission: PermissionDelegate.ContentPermission,
            ): GeckoResult<Int> {
                val allow = ready && BrowserPolicy.isRemoteUrl(permission.uri) &&
                    permission.permission in setOf(
                        PermissionDelegate.PERMISSION_PERSISTENT_STORAGE,
                        PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                    )
                return GeckoResult.fromValue(
                    if (allow) PermissionDelegate.ContentPermission.VALUE_ALLOW
                    else PermissionDelegate.ContentPermission.VALUE_DENY,
                )
            }
        }
        fun promptWindow() = activity?.takeIf { visible && ready && pages.lastOrNull() === page }

        session.promptDelegate = object : PromptDelegate {
            override fun onAlertPrompt(s: GeckoSession, prompt: PromptDelegate.AlertPrompt) =
                formPrompts.onAlertPrompt(promptWindow(), s, page.origin, prompt)

            override fun onButtonPrompt(s: GeckoSession, prompt: PromptDelegate.ButtonPrompt) =
                formPrompts.onButtonPrompt(promptWindow(), s, page.origin, prompt)

            override fun onTextPrompt(s: GeckoSession, prompt: PromptDelegate.TextPrompt) =
                formPrompts.onTextPrompt(promptWindow(), s, page.origin, prompt)

            override fun onChoicePrompt(s: GeckoSession, prompt: PromptDelegate.ChoicePrompt) =
                formPrompts.onChoicePrompt(promptWindow(), s, page.origin, prompt)

            override fun onPopupPrompt(s: GeckoSession, prompt: PromptDelegate.PopupPrompt): GeckoResult<PromptDelegate.PromptResponse> =
                GeckoResult.fromValue(prompt.confirm(if (ready && prompt.targetUri?.let(::safePage) == true) AllowOrDeny.ALLOW else AllowOrDeny.DENY))

            override fun onRedirectPrompt(s: GeckoSession, prompt: PromptDelegate.RedirectPrompt): GeckoResult<PromptDelegate.PromptResponse> =
                GeckoResult.fromValue(prompt.confirm(if (ready && prompt.targetUri?.let(::safePage) == true) AllowOrDeny.ALLOW else AllowOrDeny.DENY))

            override fun onRepostConfirmPrompt(s: GeckoSession, prompt: PromptDelegate.RepostConfirmPrompt): GeckoResult<PromptDelegate.PromptResponse> =
                GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))

            override fun onFilePrompt(s: GeckoSession, prompt: PromptDelegate.FilePrompt): GeckoResult<PromptDelegate.PromptResponse> =
                if (ready && pages.lastOrNull()?.session === s) documents.request(s, prompt)
                else GeckoResult.fromValue(prompt.dismiss())

            override fun onFolderUploadPrompt(s: GeckoSession, prompt: PromptDelegate.FolderUploadPrompt): GeckoResult<PromptDelegate.PromptResponse> =
                GeckoResult.fromValue(prompt.dismiss())

            override fun onWebAuthnRelatedOriginPrompt(
                s: GeckoSession,
                prompt: PromptDelegate.WebAuthnRelatedOriginPrompt,
            ): GeckoResult<PromptDelegate.PromptResponse> = GeckoResult.fromValue(prompt.confirm(AllowOrDeny.DENY))
        }
        return page
    }

    private fun allowNavigation(uri: String, isSubframe: Boolean = false): GeckoResult<AllowOrDeny> {
        val localFrame = isSubframe && (uri == "about:srcdoc" || uri.startsWith("data:") ||
            (uri.startsWith("blob:") && BrowserPolicy.isRemoteUrl(uri.removePrefix("blob:"))))
        return if (ready && (safePage(uri) || localFrame)) GeckoResult.allow() else GeckoResult.deny()
    }

    private fun safePage(uri: String) = uri == "about:blank" || BrowserPolicy.isRemoteUrl(uri)

    private fun removePopup(session: GeckoSession) {
        if (pages.firstOrNull()?.session === session) return
        val popup = pages.firstOrNull { it.session === session } ?: return
        formPrompts.cancel(session)
        documents.cancel(session)
        activity?.detachGecko(session)
        pages.remove(popup)
        runCatching { session.close() }
        display()
    }

    private fun deliverDocuments() {
        val uploadRoot = profile?.uploads ?: return
        val session = pages.lastOrNull()?.session ?: return
        if (visible && ready) {
            documents.deliver(uploadRoot, session) { visible && ready && pages.lastOrNull()?.session === session }
        }
    }

    private fun fail(error: String) {
        if (ended || terminal) return
        val mustRevoke = proofAccepted
        terminal = true
        cancelPageInteractions()
        proofAccepted = false
        phase = "BLOCKED"
        code = error
        closeProbe()
        documents.cancel()
        display()
        if (mustRevoke) {
            val remote = coordinator
            if (remote != null) scope.launch { remoteCall { remote.end(launch.lease.nonce) } }
        }
    }

    private fun message(value: String) {
        notice = value
        display()
    }

    private fun display() {
        val window = activity ?: return
        val page = pages.lastOrNull()
        (page?.session ?: probe)?.let(window::attachGecko)
        window.render(
            title = page?.origin ?: origin(launch.startUrl),
            profileName = profileName,
            nodeLabel = launch.nodeLabel,
            mode = launch.lease.mode,
            mask = !ready || page == null,
            phase = phase,
            code = code,
            notice = notice,
            retryable = !terminal && phase == "BLOCKED" && code != "FENCE_UNAVAILABLE",
        )
        window.setSiteFullscreen(ready && page?.fullscreen == true)
        window.pageProgress(if (ready) page?.progress else null)
    }

    private val ready: Boolean get() = phase == "READY" && proofAccepted && !terminal && !ended

    private suspend fun <T> remoteCall(call: () -> T): T? = withContext(Dispatchers.IO) {
        runCatching(call).getOrNull()
    }

    private class Page(val session: GeckoSession) {
        var origin = ""
        var progress: Int? = null
        var fullscreen = false
        var canGoBack = false
        var lastUrl: String? = null
    }

    private fun origin(raw: String): String {
        if (!BrowserPolicy.isRemoteUrl(raw)) return "浏览器"
        val url = Uri.parse(raw)
        val host = url.host ?: return "浏览器"
        val port = url.port.takeIf { it != -1 }?.let { ":$it" }.orEmpty()
        return "${url.scheme}://$host$port"
    }
}
