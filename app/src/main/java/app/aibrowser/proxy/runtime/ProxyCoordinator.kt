package app.aibrowser.proxy.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import android.os.Process
import android.system.Os
import app.aibrowser.model.BrowserLaunch
import app.aibrowser.model.BrowserLease
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.ModeState
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProxyState
import app.aibrowser.model.RouteMode
import app.aibrowser.proxy.config.ConfigRepository
import app.aibrowser.store.LibraryStore
import app.aibrowser.store.StoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.Socket
import java.util.UUID
import java.util.WeakHashMap

/**
 * The browser integration supplies this only after verifying its process and network boundary.
 * Implementations must account for the browser's associated Gecko processes and storage lock.
 */
interface BrowserFenceVerifier {
    fun recognizesBrowser(launch: BrowserLaunch, uid: Int, pid: Int): Boolean
    fun permitsPeer(launch: BrowserLaunch, browserPid: Int, uid: Int, pid: Int): Boolean
    fun confirmsPolicy(launch: BrowserLaunch, browserPid: Int, digest: String): Boolean
    fun hasExited(launch: BrowserLaunch, browserPid: Int?): Boolean
}

class ProxyCoordinator(
    context: Context,
    private val store: LibraryStore,
    private val fence: BrowserFenceVerifier? = null,
) {
    private val context = context.applicationContext
    private val config = ConfigRepository(store)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val events = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val mutableState = MutableStateFlow(ProxyState(null, id(), ModeState.Idle, ModeState.Idle))
    val state: StateFlow<ProxyState> = mutableState.asStateFlow()
    private val mutableDefaultNodeId = MutableStateFlow<String?>(null)
    val defaultNodeId: StateFlow<String?> = mutableDefaultNodeId.asStateFlow()
    private val mutableMinimizedEntryId = MutableStateFlow<String?>(null)
    val minimizedEntryId: StateFlow<String?> = mutableMinimizedEntryId.asStateFlow()
    private val runs = mutableMapOf<RouteMode, ModeRun>()
    private val modeJobs = mutableMapOf<RouteMode, Job>()
    private val bridge = UnixSocksBridge()
    private var bridgeGrant: BridgeGrant? = null
    private var bridgeRevision = 0L
    private val localVisibility = WeakHashMap<IBinder, Visibility>()
    private var browser: BrowserSession? = null
    private var activeAcquire: AcquireRequest? = null
    private var pinnedOverride: PinnedOverride? = null
    private var defaultNodeIdValue: String? = null
    private var defaultSelectionId: String = mutableState.value.selectionId
    private var defaultCommitted = false
    private var defaultNodeExisted = false
    private var pause: Job? = null
    private var foreground = false
    private var initialized = false
    private val connectivity = this.context.getSystemService(ConnectivityManager::class.java)
    private var network: Network? = connectivity?.activeNetwork

    init {
        installed = this
        scope.launch {
            for (event in events) {
                try {
                    event()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    stopModes()
                    failActiveAcquire("CORE_FAILED")
                    val current = mutableState.value
                    if (current.targetNodeId != null) {
                        mutableState.value = current.copy(full = ModeState.Blocked("CORE_FAILED"), rules = ModeState.Blocked("CORE_FAILED"))
                    }
                }
            }
        }
        scope.launch {
            store.nodes.drop(1).collect { enqueue { reconcileStoreChanges() } }
        }
        scope.launch {
            store.profiles.drop(1).collect { enqueue { reconcileStoreChanges() } }
        }
        scope.launch {
            store.entries.drop(1).collect { enqueue { reconcileStoreChanges() } }
        }
        connectivity?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(available: Network) = enqueue {
                if (network != available) {
                    network = available
                    restartForNetwork()
                }
            }

            override fun onLost(lost: Network) = enqueue {
                if (network == lost) {
                    network = null
                    restartForNetwork()
                }
            }
        })
    }

    fun ensureStarted() = enqueue {
        initialize(activateDefault = pinnedOverride == null)
        if (pinnedOverride == null && defaultNodeIdValue != null && mutableState.value.targetNodeId != defaultNodeIdValue) {
            restoreGlobalDefault()
        } else if (foreground) {
            startPausedModes()
        }
    }

    fun select(nodeId: String?) = enqueue { selectTarget(nodeId) }

    suspend fun reloadChangedNode(nodeId: String) = exchange {
        if (mutableState.value.targetNodeId == nodeId) {
            pauseModes(failAcquire = !foreground)
            if (foreground) startPausedModes()
        }
    }

    fun retry(mode: RouteMode) = enqueue {
        if (!foreground || mutableState.value.targetNodeId == null) return@enqueue
        val pinned = pinnedOverride
        if (pinned != null && !pinned.reusedDefault && pinned.mode != mode) return@enqueue
        stopMode(mode)
        startMode(mode)
    }

    fun reportVisible(clientBinder: IBinder, seq: Long, visible: Boolean) = enqueue {
        val previous = localVisibility[clientBinder]
        if (previous == null || seq > previous.seq) {
            localVisibility[clientBinder] = Visibility(seq, visible)
            updateVisibility()
        }
    }

    suspend fun acquire(entryId: String): BrowserLaunch {
        if (fence == null) throw RuntimeFailure("FENCE_UNAVAILABLE")
        val token = AcquireToken()
        var granted = false
        try {
            var request = when (val prepared = exchange { prepareAcquire(token, entryId) }) {
                is AcquireStep.Granted -> {
                    granted = true
                    return prepared.launch
                }
                is AcquireStep.Wait -> prepared.request
            }
            while (true) {
                request.ready.await()
                when (val step = exchange { completeAcquire(token, request) }) {
                    is AcquireStep.Granted -> {
                        granted = true
                        return step.launch
                    }
                    is AcquireStep.Wait -> request = step.request
                }
            }
        } finally {
            if (!granted) {
                withContext(NonCancellable) {
                    exchange { cleanupAbortedAcquire(token) }
                }
            }
        }
    }

    fun end(leaseNonce: String) = enqueue {
        browser?.takeIf { it.launch.lease.nonce == leaseNonce }?.let { endBrowser(it) }
    }

    // Serialize deletion with lease acquisition, including the previous process's shutdown.
    internal suspend fun withBrowserIdle(block: suspend () -> Unit) = exchange {
        if (activeAcquire != null) throw RuntimeFailure("PROFILE_BUSY")
        browser?.let { session ->
            if (!session.ending || fence?.hasExited(session.launch, session.pid) != true) {
                throw RuntimeFailure("PROFILE_BUSY")
            }
            forgetBrowser(session)
        }
        withContext(Dispatchers.IO) { block() }
    }

    suspend fun <T> withFullTunnel(host: String, port: Int, block: (Socket) -> T): T {
        val request = Socks5.domainRequest(host, port)
        val run = exchange {
            if (pinnedOverride != null || activeAcquire?.isPinned == true) throw RuntimeFailure("FULL_UNAVAILABLE")
            val current = mutableState.value
            val target = current.targetNodeId
            if (target == null || target != defaultNodeIdValue || current.selectionId != defaultSelectionId) {
                throw RuntimeFailure("FULL_UNAVAILABLE")
            }
            val summary = store.readNodeSummary(target) ?: throw RuntimeFailure("NO_NODE")
            runs[RouteMode.FULL]?.takeIf {
                modeState(RouteMode.FULL) is ModeState.Ready && runMatches(it, summary, current.selectionId, RouteMode.FULL)
            } ?: throw RuntimeFailure((modeState(RouteMode.FULL) as? ModeState.Blocked)?.code ?: "CORE_FAILED")
        }
        return run.tunnel(request, block)
    }

    internal suspend fun registerBrowser(nonce: String, callback: IBrowserEvents, uid: Int, pid: Int): Boolean = exchange {
        val client = callback.asBinder()
        val session = browser?.takeIf { it.launch.lease.nonce == nonce && !it.ending } ?: return@exchange false
        val current = mutableState.value
        if (current.targetNodeId != session.nodeId || current.selectionId != session.selectionId || !isSessionBindingValid(session)) {
            endBrowser(session)
            return@exchange false
        }
        if (uid != Process.myUid() || pid == Process.myPid() ||
            fence?.recognizesBrowser(session.launch, uid, pid) != true
        ) return@exchange false
        if (session.client != null) return@exchange session.client == client && session.pid == pid
        val death = IBinder.DeathRecipient { enqueue { if (browser === session) browserDied(session) } }
        try {
            client.linkToDeath(death, 0)
        } catch (_: Exception) {
            return@exchange false
        }
        session.client = client
        session.callback = callback
        session.death = death
        session.pid = pid
        updateVisibility()
        val mode = session.launch.lease.mode
        if (!refreshBridge(mode)) {
            when (val state = modeState(mode)) {
                is ModeState.Blocked -> notifyBrowser(session, "BLOCKED", state.code)
                ModeState.Starting -> notifyBrowser(session, "STARTING")
                ModeState.Paused -> notifyBrowser(session, "PAUSED")
                else -> Unit
            }
        }
        true
    }

    internal suspend fun confirmFence(nonce: String, digest: String, proof: String, uid: Int, pid: Int): Boolean = exchange {
        val session = matchingBrowser(nonce, uid, pid) ?: return@exchange false
        if (!isSessionBindingValid(session)) {
            endBrowser(session)
            return@exchange false
        }
        val current = mutableState.value
        val grant = bridgeGrant
        if (proof.isEmpty() || session.proof != proof ||
            grant == null || grant.nonce != nonce ||
            grant.nodeId != session.nodeId || grant.selectionId != session.selectionId ||
            current.targetNodeId != session.nodeId || current.selectionId != session.selectionId ||
            modeState(session.launch.lease.mode) !is ModeState.Ready ||
            fence?.confirmsPolicy(session.launch, pid, digest) != true
        ) {
            session.digest = null
            closeBridge()
            notifyBrowser(session, "BLOCKED", "FENCE_UNAVAILABLE")
            return@exchange false
        }
        session.proof = null
        session.digest = digest
        refreshBridge(session.launch.lease.mode)
    }

    internal fun retryBrowser(nonce: String, uid: Int, pid: Int) = enqueue {
        val session = matchingBrowser(nonce, uid, pid) ?: return@enqueue
        val current = mutableState.value
        if (current.targetNodeId != session.nodeId || current.selectionId != session.selectionId) return@enqueue
        if (!isSessionBindingValid(session)) {
            endBrowser(session)
            return@enqueue
        }
        val mode = session.launch.lease.mode
        if (foreground && modeState(mode) is ModeState.Blocked) {
            stopMode(mode)
            startMode(mode)
        }
    }

    internal fun setBrowserMinimized(nonce: String, minimized: Boolean, uid: Int, pid: Int) = enqueue {
        val session = matchingBrowser(nonce, uid, pid) ?: return@enqueue
        mutableMinimizedEntryId.value = if (minimized) session.launch.lease.entryId else null
    }

    internal suspend fun endBrowser(nonce: String, uid: Int, pid: Int) = exchange {
        matchingBrowser(nonce, uid, pid)?.let { endBrowser(it) }
    }

    private fun matchingBrowser(nonce: String, uid: Int, pid: Int): BrowserSession? =
        browser?.takeIf {
            uid == Process.myUid() && !it.ending && it.launch.lease.nonce == nonce && it.pid == pid && it.client?.isBinderAlive == true
        }

    private suspend fun prepareAcquire(token: AcquireToken, entryId: String): AcquireStep {
        val verifier = fence ?: throw RuntimeFailure("FENCE_UNAVAILABLE")
        initialize(activateDefault = false)
        val binding = store.readEntryWithBinding(entryId, defaultNodeIdValue) ?: throw RuntimeFailure("INVALID_INPUT")
        val snapshot = binding.item
        val entry = snapshot.entry
        val isPinned = binding.isPinned
        val resolvedNodeId = binding.resolvedNodeId ?: throw RuntimeFailure("NO_NODE")
        val nodeSummary = binding.node ?: throw RuntimeFailure("NO_NODE")
        if (!foreground) {
            val blocked = if (mutableState.value.targetNodeId == resolvedNodeId) {
                (modeState(entry.mode) as? ModeState.Blocked)?.code
            } else {
                null
            }
            throw RuntimeFailure(blocked ?: "CORE_FAILED")
        }
        if (activeAcquire != null) throw RuntimeFailure("PROFILE_BUSY")

        // Reattach a launcher task recreated while its browser session was in the background.
        val old = browser
        if (old != null) {
            if (!old.ending && old.client?.isBinderAlive == true && isSessionBindingValid(old)) {
                if (old.launch.lease.entryId == entryId) return AcquireStep.Granted(old.launch)
                throw RuntimeFailure("BROWSER_OPEN")
            }
            revokeBrowser(old)
            if (!verifier.hasExited(old.launch, old.pid)) {
                if (old.pinned && pinnedOverride?.selectionId == old.selectionId) {
                    pinnedOverride = null
                    restoreGlobalDefault()
                }
                updateVisibility()
                throw RuntimeFailure("PROFILE_BUSY")
            }
            forgetBrowser(old)
            updateVisibility()
        }

        val current = mutableState.value
        val mode = entry.mode
        val usesDefaultRuntime = !isPinned || (
            pinnedOverride == null &&
                resolvedNodeId == defaultNodeIdValue &&
                current.targetNodeId == resolvedNodeId &&
                current.selectionId == defaultSelectionId
            )

        if (usesDefaultRuntime) {
            if (!isPinned && (pinnedOverride != null || current.targetNodeId != resolvedNodeId || current.selectionId != defaultSelectionId)) {
                pinnedOverride = null
                restoreGlobalDefault()
            }
            val runtimeSelectionId = defaultSelectionId
            val currentMode = modeState(mode)
            if (currentMode is ModeState.Blocked) throw RuntimeFailure(currentMode.code)
            if (!isPinned && currentMode == ModeState.Idle) throw RuntimeFailure("CORE_FAILED")
            if (isPinned) {
                pinnedOverride = PinnedOverride(resolvedNodeId, runtimeSelectionId, mode, reusedDefault = true, acquireToken = token)
            }
            when (currentMode) {
                is ModeState.Ready -> {
                    if (runMatches(runs[mode], nodeSummary, runtimeSelectionId, mode)) {
                        val launch = issueBrowserSession(token, snapshot, resolvedNodeId, runtimeSelectionId, nodeSummary.label, pinned = isPinned)
                        return AcquireStep.Granted(launch)
                    }
                    stopMode(mode)
                    startMode(mode)
                }
                ModeState.Starting -> Unit
                ModeState.Paused -> if (isPinned) startMode(mode) else startPausedModes()
                ModeState.Idle -> startMode(mode)
                is ModeState.Blocked -> throw RuntimeFailure(currentMode.code)
            }
            val request = AcquireRequest(token, entryId, snapshot.profile.id, mode, resolvedNodeId, runtimeSelectionId, isPinned)
            activeAcquire = request
            return AcquireStep.Wait(request)
        }

        // Switch runtime core temporarily to the pinned node without touching persisted global default.
        stopModes()
        val runtimeSelectionId = id()
        pinnedOverride = PinnedOverride(resolvedNodeId, runtimeSelectionId, mode, reusedDefault = false, acquireToken = token)
        mutableState.value = ProxyState(resolvedNodeId, runtimeSelectionId, ModeState.Idle, ModeState.Idle)
        val request = AcquireRequest(token, entryId, snapshot.profile.id, mode, resolvedNodeId, runtimeSelectionId, isPinned = true)
        activeAcquire = request
        startMode(mode)
        return AcquireStep.Wait(request)
    }

    private suspend fun completeAcquire(token: AcquireToken, request: AcquireRequest): AcquireStep {
        if (fence == null) throw RuntimeFailure("FENCE_UNAVAILABLE")
        if (activeAcquire !== request || request.token !== token) throw RuntimeFailure("CORE_FAILED")
        if (browser != null) throw RuntimeFailure("PROFILE_BUSY")
        if (!foreground) throw RuntimeFailure("CORE_FAILED")

        val binding = store.readEntryWithBinding(request.entryId, defaultNodeIdValue) ?: throw RuntimeFailure("INVALID_INPUT")
        val latest = binding.item
        if (binding.isPinned && binding.node == null) throw RuntimeFailure("NO_NODE")
        val latestNodeId = binding.resolvedNodeId ?: throw RuntimeFailure("NO_NODE")
        if (latest.profile.id != request.profileId ||
            latest.entry.mode != request.mode ||
            binding.isPinned != request.isPinned ||
            latestNodeId != request.nodeId
        ) {
            throw RuntimeFailure("ROUTE_CHANGED")
        }
        val nodeSummary = binding.node ?: throw RuntimeFailure("NO_NODE")

        val current = mutableState.value
        val validTarget = current.targetNodeId == request.nodeId &&
            current.selectionId == request.selectionId &&
            if (request.isPinned) {
                pinnedOverride?.nodeId == request.nodeId && pinnedOverride?.selectionId == request.selectionId
            } else {
                pinnedOverride == null && defaultNodeIdValue == request.nodeId && defaultSelectionId == request.selectionId
            }
        if (!validTarget) throw RuntimeFailure("ROUTE_CHANGED")

        return when (val currentMode = modeState(request.mode)) {
            is ModeState.Ready -> {
                if (!runMatches(runs[request.mode], nodeSummary, request.selectionId, request.mode)) {
                    stopMode(request.mode)
                    startMode(request.mode)
                    request.ready = CompletableDeferred()
                    return AcquireStep.Wait(request)
                }
                val launch = issueBrowserSession(token, latest, request.nodeId, request.selectionId, nodeSummary.label, pinned = request.isPinned)
                activeAcquire = null
                AcquireStep.Granted(launch)
            }
            ModeState.Starting -> {
                request.ready = CompletableDeferred()
                AcquireStep.Wait(request)
            }
            is ModeState.Blocked -> throw RuntimeFailure(currentMode.code)
            ModeState.Paused, ModeState.Idle -> throw RuntimeFailure("CORE_FAILED")
        }
    }

    private fun issueBrowserSession(
        token: AcquireToken,
        snapshot: EntryWithProfile,
        nodeId: String,
        selectionId: String,
        nodeLabel: String,
        pinned: Boolean,
    ): BrowserLaunch {
        val entry = snapshot.entry
        val nonce = id()
        val directory = File(context.noBackupFilesDir, "s")
        if (!directory.isDirectory && !directory.mkdir()) throw RuntimeFailure("FENCE_UNAVAILABLE")
        Os.chmod(directory.absolutePath, 0b111000000)
        val path = File(directory, nonce.replace("-", "").take(24)).absolutePath
        if (path.toByteArray(Charsets.UTF_8).size + 1 > 108) throw RuntimeFailure("FENCE_UNAVAILABLE")
        val launch = BrowserLaunch(
            BrowserLease(nonce, entry.id, snapshot.profile.id, entry.mode),
            path,
            snapshot.profile.storageKey,
            entry.url,
            nodeLabel,
        )
        val session = BrowserSession(launch, nodeId, selectionId, pinned, token)
        browser = session
        scope.launch {
            delay(15_000)
            enqueue { if (browser === session && session.client == null && !session.ending) endBrowser(session) }
        }
        return launch
    }

    private suspend fun cleanupAbortedAcquire(token: AcquireToken) {
        if (activeAcquire?.token === token) activeAcquire = null
        browser?.takeIf { it.acquireToken === token }?.let { endBrowser(it) }
        if (pinnedOverride?.acquireToken === token && browser == null) {
            pinnedOverride = null
            restoreGlobalDefault()
        }
    }

    private fun notifyAcquireReady(run: ModeRun) {
        val request = activeAcquire ?: return
        if (request.nodeId == run.nodeId && request.selectionId == run.selectionId && request.mode == run.mode) {
            request.ready.complete(Unit)
        }
    }

    private fun notifyAcquireFailed(run: ModeRun, code: String) {
        val request = activeAcquire ?: return
        if (request.nodeId == run.nodeId && request.selectionId == run.selectionId && request.mode == run.mode) {
            request.ready.completeExceptionally(RuntimeFailure(code))
        }
    }

    private fun failActiveAcquire(code: String) {
        activeAcquire?.ready?.completeExceptionally(RuntimeFailure(code))
    }

    private suspend fun reconcileStoreChanges() {
        if (!initialized) return

        activeAcquire?.let { request ->
            val binding = store.readEntryWithBinding(request.entryId, defaultNodeIdValue)
            when {
                binding == null -> failActiveAcquire("INVALID_INPUT")
                binding.isPinned && binding.node == null -> failActiveAcquire("NO_NODE")
                binding.item.profile.id != request.profileId ||
                    binding.item.entry.mode != request.mode ||
                    binding.isPinned != request.isPinned ||
                    binding.resolvedNodeId != request.nodeId -> failActiveAcquire("ROUTE_CHANGED")
                binding.node == null -> failActiveAcquire("NO_NODE")
            }
        }

        browser?.takeIf { !it.ending }?.let { session ->
            if (!isSessionBindingValid(session)) {
                endBrowser(session)
            }
        }

        val defaultId = defaultNodeIdValue
        if (defaultId != null && defaultNodeExisted && store.readNodeSummary(defaultId) == null) {
            defaultNodeExisted = false
            store.cancelNodeSelection(defaultSelectionId)
            val persisted = store.readSettings().selectedNodeId
            if (persisted == null) {
                defaultNodeIdValue = null
                defaultSelectionId = id()
                defaultCommitted = false
                mutableDefaultNodeId.value = null
                if (pinnedOverride == null) {
                    stopModes()
                    mutableState.value = ProxyState(null, defaultSelectionId, ModeState.Idle, ModeState.Idle)
                }
            } else if (pinnedOverride == null && mutableState.value.targetNodeId == defaultId) {
                stopModes()
                val blocked = ModeState.Blocked("NO_NODE")
                mutableState.value = ProxyState(defaultId, defaultSelectionId, blocked, blocked)
            }
        }

        val pinned = pinnedOverride
        if (pinned != null && store.readNodeSummary(pinned.nodeId) == null) {
            if (activeAcquire == null && (browser == null || browser?.ending == true)) {
                pinnedOverride = null
                restoreGlobalDefault()
            }
        }

    }

    private suspend fun isSessionBindingValid(session: BrowserSession): Boolean {
        val binding = store.readEntryWithBinding(session.launch.lease.entryId, defaultNodeIdValue) ?: return false
        if (binding.item.profile.id != session.launch.lease.profileId) return false
        if (binding.item.entry.mode != session.launch.lease.mode) return false
        if (binding.node == null) return false
        return binding.isPinned == session.pinned && binding.resolvedNodeId == session.nodeId
    }

    private fun runMatches(run: ModeRun?, node: NodeSummary, selectionId: String, mode: RouteMode): Boolean =
        run != null &&
            run.nodeId == node.id &&
            run.selectionId == selectionId &&
            run.endpoint != null &&
            run.contentVersion == node.contentVersion &&
            (mode != RouteMode.FULL || run.fullOutboundTag == node.fullOutboundTag)

    private suspend fun initialize(activateDefault: Boolean = true) {
        if (initialized) return
        initialized = true
        val persisted = store.readSettings().selectedNodeId
        if (persisted != null) {
            if (activateDefault) {
                selectTarget(persisted)
            } else {
                defaultNodeIdValue = persisted
                defaultSelectionId = id()
                defaultCommitted = true
                defaultNodeExisted = true
                mutableDefaultNodeId.value = persisted
            }
        }
    }

    private suspend fun selectTarget(nodeId: String?) {
        val wasInitialized = initialized
        initialized = true
        if (wasInitialized && defaultNodeIdValue == nodeId) {
            if (pinnedOverride != null || mutableState.value.targetNodeId == nodeId) return
        }
        val previousDefaultSelection = defaultSelectionId
        store.cancelNodeSelection(previousDefaultSelection)
        val selection = id()
        defaultNodeIdValue = nodeId
        defaultSelectionId = selection
        defaultCommitted = false
        mutableDefaultNodeId.value = nodeId
        val exists = if (nodeId != null) store.beginNodeSelection(nodeId, selection) else false
        defaultNodeExisted = exists

        // Prevent changes to the global default from switching an active pinned session or acquire.
        if (pinnedOverride != null) return

        failActiveAcquire(if (nodeId == null) "NO_NODE" else "ROUTE_CHANGED")
        browser?.let { endBrowser(it, restoreDefault = false) }
        stopModes()
        if (nodeId == null) {
            mutableState.value = ProxyState(null, selection, ModeState.Idle, ModeState.Idle)
            return
        }
        if (!exists) {
            val blocked = ModeState.Blocked("NO_NODE")
            mutableState.value = ProxyState(nodeId, selection, blocked, blocked)
            return
        }
        val paused = ModeState.Paused
        mutableState.value = ProxyState(nodeId, selection, paused, paused)
        if (foreground) startPausedModes()
    }

    private suspend fun restoreGlobalDefault() {
        val defaultId = defaultNodeIdValue
        if (defaultId == null) {
            stopModes()
            mutableState.value = ProxyState(null, defaultSelectionId, ModeState.Idle, ModeState.Idle)
            return
        }
        val current = mutableState.value
        if (current.targetNodeId == defaultId && current.selectionId == defaultSelectionId) {
            val full = if (current.full == ModeState.Idle) ModeState.Paused else current.full
            val rules = if (current.rules == ModeState.Idle) ModeState.Paused else current.rules
            if (full != current.full || rules != current.rules) {
                mutableState.value = current.copy(full = full, rules = rules)
            }
            if (foreground) startPausedModes()
            return
        }
        stopModes()
        val exists = if (!defaultCommitted) {
            store.beginNodeSelection(defaultId, defaultSelectionId)
        } else {
            store.readNodeSummary(defaultId) != null
        }
        if (!exists) {
            val blocked = ModeState.Blocked("NO_NODE")
            mutableState.value = ProxyState(defaultId, defaultSelectionId, blocked, blocked)
            return
        }
        mutableState.value = ProxyState(defaultId, defaultSelectionId, ModeState.Paused, ModeState.Paused)
        if (foreground) startPausedModes()
    }

    private fun startPausedModes() {
        if (mutableState.value.targetNodeId == null) return
        for (mode in RouteMode.entries) {
            if (modeState(mode) == ModeState.Paused) startMode(mode)
        }
    }

    private fun startMode(mode: RouteMode, attempt: Int = 0) {
        val current = mutableState.value
        val node = current.targetNodeId ?: return
        val run = ModeRun(context, config, node, current.selectionId, mode, id(), attempt) { failed ->
            enqueue { modeFailed(failed, "CORE_FAILED") }
        }
        runs[mode] = run
        setModeState(mode, ModeState.Starting)
        modeJobs[mode] = scope.launch(Dispatchers.IO) {
            try {
                val endpoint = run.start()
                enqueue { modeReady(run, endpoint.port) }
                while (true) {
                    delay(HEALTH_CHECK_MS)
                    run.checkHealthy()
                }
            } catch (_: TimeoutCancellationException) {
                enqueue { modeFailed(run, "CORE_FAILED") }
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeFailure) {
                enqueue { modeFailed(run, error.code) }
            } catch (error: StoreException) {
                enqueue { modeFailed(run, error.code) }
            } catch (_: Exception) {
                enqueue { modeFailed(run, "CORE_FAILED") }
            }
        }
    }

    private suspend fun modeReady(run: ModeRun, port: Int) {
        if (runs[run.mode] !== run || !foreground) return
        val current = mutableState.value
        val target = current.targetNodeId ?: return
        if (run.nodeId != target || run.selectionId != current.selectionId) return
        val summary = store.readNodeSummary(target)
        if (summary == null) {
            modeFailed(run, "NO_NODE")
            return
        }
        if (run.contentVersion != summary.contentVersion ||
            (run.mode == RouteMode.FULL && run.fullOutboundTag != summary.fullOutboundTag)
        ) {
            stopMode(run.mode)
            startMode(run.mode)
            return
        }
        val commitsGlobalDefault = target == defaultNodeIdValue &&
            run.selectionId == defaultSelectionId &&
            !defaultCommitted
        if (commitsGlobalDefault) {
            try {
                if (!store.commitSelectedNode(target, run.selectionId)) {
                    modeFailed(run, "NO_NODE")
                    return
                }
                defaultCommitted = true
            } catch (error: StoreException) {
                modeFailed(run, error.code)
                return
            }
        }
        setModeState(run.mode, ModeState.Ready(run.epoch, port))
        notifyAcquireReady(run)
        val activeSession = browser?.takeIf { !it.ending && it.launch.lease.mode == run.mode }
        if (activeSession != null && !isSessionBindingValid(activeSession)) {
            endBrowser(activeSession)
            return
        }
        refreshBridge(run.mode)
    }

    private fun modeFailed(run: ModeRun, code: String) {
        if (runs[run.mode] !== run) return
        val current = mutableState.value
        if (run.nodeId != current.targetNodeId || run.selectionId != current.selectionId) return
        stopMode(run.mode)
        if (code == "PORT_BUSY" && run.portAttempt < 3 && foreground) {
            startMode(run.mode, run.portAttempt + 1)
        } else {
            setModeState(run.mode, ModeState.Blocked(code))
            notifyAcquireFailed(run, code)
        }
    }

    private fun stopMode(mode: RouteMode) {
        if (bridgeGrant?.mode == mode) closeBridge()
        modeJobs.remove(mode)?.cancel()
        runs.remove(mode)?.close()
    }

    private fun stopModes() {
        closeBridge()
        RouteMode.entries.forEach(::stopMode)
    }

    private fun pauseModes(failAcquire: Boolean = true) {
        if (mutableState.value.targetNodeId == null) return
        stopModes()
        val current = mutableState.value
        val pinned = pinnedOverride
        mutableState.value = if (pinned != null && !pinned.reusedDefault) {
            when (pinned.mode) {
                RouteMode.FULL -> current.copy(full = ModeState.Paused, rules = ModeState.Idle)
                RouteMode.RULES -> current.copy(full = ModeState.Idle, rules = ModeState.Paused)
            }
        } else {
            current.copy(full = ModeState.Paused, rules = ModeState.Paused)
        }
        if (failAcquire) failActiveAcquire("CORE_FAILED")
        browser?.takeIf {
            !it.ending && it.nodeId == current.targetNodeId && it.selectionId == current.selectionId
        }?.let { notifyBrowser(it, "PAUSED") }
    }

    private fun restartForNetwork() {
        if (!foreground || mutableState.value.targetNodeId == null) return
        pauseModes(failAcquire = false)
        startPausedModes()
    }

    private fun needsProxy(): Boolean =
        localVisibility.values.any { it.visible } || browser?.ending == false

    private suspend fun updateVisibility() {
        if (needsProxy()) {
            pause?.cancel()
            pause = null
            if (!foreground) {
                foreground = true
                initialize(activateDefault = pinnedOverride == null)
                if (pinnedOverride == null && defaultNodeIdValue != null && mutableState.value.targetNodeId != defaultNodeIdValue) {
                    restoreGlobalDefault()
                } else {
                    startPausedModes()
                }
            }
        } else if (foreground && pause == null) {
            pause = scope.launch {
                delay(500)
                enqueue {
                    pause = null
                    if (!needsProxy()) {
                        foreground = false
                        pauseModes(failAcquire = true)
                    }
                }
            }
        }
    }

    private fun refreshBridge(mode: RouteMode): Boolean {
        val session = browser?.takeIf { it.launch.lease.mode == mode && !it.ending } ?: return false
        val pid = session.pid ?: return false
        val current = mutableState.value
        if (current.targetNodeId != session.nodeId || current.selectionId != session.selectionId) {
            closeBridge()
            return false
        }
        val run = runs[mode] ?: return false
        if (run.nodeId != session.nodeId || run.selectionId != session.selectionId) {
            closeBridge()
            return false
        }
        val endpoint = run.endpoint ?: return false
        if (!foreground || modeState(mode) !is ModeState.Ready || session.client?.isBinderAlive != true) return false
        val grant = BridgeGrant(session.launch.lease.nonce, run.selectionId, mode, run.epoch, run.nodeId)
        val digest = session.digest
        if (digest != null && fence?.confirmsPolicy(session.launch, pid, digest) != true) {
            closeBridge()
            session.digest = null
            session.proof = null
            notifyBrowser(session, "BLOCKED", "FENCE_UNAVAILABLE")
            return false
        }
        closeBridge()
        val revision = bridgeRevision
        return try {
            bridge.open(
                session.launch.socketPath,
                grant,
                if (digest == null) null else endpoint,
                { uid, peer -> !session.ending && session.client?.isBinderAlive == true && fence?.permitsPeer(session.launch, pid, uid, peer) == true },
                { failed -> enqueue {
                    if (bridgeRevision == revision && bridgeGrant == failed) {
                        closeBridge()
                        notifyBrowser(session, "BLOCKED", "FENCE_UNAVAILABLE")
                    }
                } },
                { grant, proof -> enqueue {
                    if (bridgeRevision == revision && bridgeGrant == grant && browser === session) {
                        session.proof = proof
                    }
                } },
            )
            bridgeGrant = grant
            notifyBrowser(session, if (digest == null) "CHECKING" else "READY", epoch = run.epoch)
            true
        } catch (_: Exception) {
            notifyBrowser(session, "BLOCKED", "FENCE_UNAVAILABLE")
            false
        }
    }

    private fun closeBridge() {
        bridgeRevision++
        browser?.proof = null
        bridgeGrant = null
        bridge.close()
    }

    private fun revokeBrowser(session: BrowserSession) {
        mutableMinimizedEntryId.value = null
        if (!session.ending) runCatching { session.callback?.onEnded() }
        session.ending = true
        session.digest = null
        closeBridge()
    }

    private suspend fun endBrowser(session: BrowserSession, restoreDefault: Boolean = true) {
        revokeBrowser(session)
        if (fence?.hasExited(session.launch, session.pid) == true) forgetBrowser(session)
        if (restoreDefault && session.pinned && pinnedOverride?.selectionId == session.selectionId) {
            pinnedOverride = null
            restoreGlobalDefault()
        }
        updateVisibility()
    }

    private suspend fun browserDied(session: BrowserSession) {
        endBrowser(session)
    }

    private fun forgetBrowser(session: BrowserSession) {
        val death = session.death
        if (death != null) runCatching { session.client?.unlinkToDeath(death, 0) }
        if (browser === session) browser = null
    }

    private fun modeState(mode: RouteMode): ModeState =
        if (mode == RouteMode.FULL) mutableState.value.full else mutableState.value.rules

    private fun setModeState(mode: RouteMode, state: ModeState) {
        val current = mutableState.value
        val next = if (mode == RouteMode.FULL) current.copy(full = state) else current.copy(rules = state)
        mutableState.value = next
        val session = browser?.takeIf {
            it.launch.lease.mode == mode &&
                !it.ending &&
                it.nodeId == next.targetNodeId &&
                it.selectionId == next.selectionId
        } ?: return
        when (state) {
            is ModeState.Blocked -> notifyBrowser(session, "BLOCKED", state.code)
            ModeState.Starting -> notifyBrowser(session, "STARTING")
            else -> Unit
        }
    }

    private fun notifyBrowser(session: BrowserSession, phase: String, code: String = "", epoch: String = "") {
        runCatching { session.callback?.onNetworkState(phase, code, epoch) }
    }

    private fun enqueue(block: suspend () -> Unit) {
        events.trySend(block)
    }

    private suspend fun <T> exchange(block: suspend () -> T): T {
        val done = CompletableDeferred<T>()
        enqueue {
            if (done.isActive) {
                try {
                    done.complete(block())
                } catch (error: Exception) {
                    done.completeExceptionally(error)
                }
            }
        }
        return try {
            done.await()
        } finally {
            done.cancel()
        }
    }

    private class AcquireToken

    private sealed interface AcquireStep {
        data class Granted(val launch: BrowserLaunch) : AcquireStep
        data class Wait(val request: AcquireRequest) : AcquireStep
    }

    private class AcquireRequest(
        val token: AcquireToken,
        val entryId: String,
        val profileId: String,
        val mode: RouteMode,
        val nodeId: String,
        val selectionId: String,
        val isPinned: Boolean,
    ) {
        var ready = CompletableDeferred<Unit>()
    }

    private data class PinnedOverride(
        val nodeId: String,
        val selectionId: String,
        val mode: RouteMode,
        val reusedDefault: Boolean,
        val acquireToken: AcquireToken,
    )

    private class BrowserSession(
        val launch: BrowserLaunch,
        val nodeId: String,
        val selectionId: String,
        val pinned: Boolean,
        val acquireToken: AcquireToken,
    ) {
        @Volatile var client: IBinder? = null
        var callback: IBrowserEvents? = null
        var death: IBinder.DeathRecipient? = null
        var pid: Int? = null
        var digest: String? = null
        var proof: String? = null
        @Volatile var ending = false
    }

    private data class Visibility(val seq: Long, val visible: Boolean)

    internal companion object {
        private const val HEALTH_CHECK_MS = 2_000L
        @Volatile var installed: ProxyCoordinator? = null
            private set

        private fun id(): String = UUID.randomUUID().toString()
    }
}
