package app.aibrowser.integration

import android.app.ActivityManager
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aibrowser.AIBrowserApplication
import app.aibrowser.MainActivity
import app.aibrowser.browser.BrowserActivity
import app.aibrowser.browser.ResumeBrowserActivity
import app.aibrowser.model.BrowserLaunch
import app.aibrowser.model.ModeState
import app.aibrowser.model.ProfileState
import app.aibrowser.model.RouteMode
import app.aibrowser.proxy.config.ConfigImporter
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/** A local origin reachable only by presenting its domain to our SOCKS test upstream. */
@RunWith(AndroidJUnit4::class)
class BrowserFlowTest {
    @Test fun actualEngineUsesSelectedPortAndKeepsTwoProfilesSeparate() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val app = instrument.targetContext.applicationContext as AIBrowserApplication
        val store = app.store
        val core = app.coordinator
        val owner = Binder()
        var visibilitySequence = 0L
        val run = UUID.randomUUID().toString().take(8)
        val host = "site-$run.localhost"
        val previous = store.readSettings().selectedNodeId
        val first = store.createProfile("QA $run A")
        val second = store.createProfile("QA $run B")
        val unused = store.createProfile("QA $run C")
        val created = mutableListOf<String>()
        var selected: String? = null
        var fixed: String? = null
        var active: BrowserLaunch? = null
        suspend fun deleteAfterExit(profileId: String) {
            withTimeoutOrNull(25_000) {
                while (true) {
                    try {
                        app.deleteProfile(profileId)
                        break
                    } catch (error: Exception) {
                        if (error.message != "PROFILE_BUSY") throw error
                        delay(200)
                    }
                }
            } ?: error("Browser still owns profile resources after 25s for test $run")
        }
        TestUpstream(host).use { defaultServer ->
            val pinnedServer = TestUpstream(host)
            var failure: Throwable? = null
            try {
                val main = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(main)
                // Wait for the real launcher window before stacking the first browser over it.
                awaitNode("账号 Profile 管理")
                core.reportVisible(owner, ++visibilitySequence, true)
                val label = "QA-$run"
                // Gecko treats .localhost as a secure context. WHITE normally routes it directly.
                fun fixture(name: String, port: Int) = """
                    {
                      "remarks": "$name",
                      "outbounds": [
                        {"tag": "blocked", "protocol": "blackhole"},
                        {"tag": "proxy", "protocol": "socks", "settings": {
                          "servers": [{"address": "127.0.0.1", "port": $port}]
                        }}
                      ],
                      "routing": {"domainStrategy": "AsIs", "rules": [
                        {"type": "field", "domain": ["full:$host"], "outboundTag": "proxy"}
                      ]}
                    }
                """.trimIndent()
                assertEquals(1, app.configRepository.importParsed(ConfigImporter.parse(fixture(label, defaultServer.port))).inserted)
                selected = store.nodes.value.single { it.label == label }.id
                val pinnedLabel = "Pinned-$run"
                assertEquals(1, app.configRepository.importParsed(ConfigImporter.parse(fixture(pinnedLabel, pinnedServer.port))).inserted)
                fixed = store.nodes.value.single { it.label == pinnedLabel }.id
                store.setProfileProxy(second.id, fixed)
                suspend fun visit(profile: String, mode: RouteMode, marker: String, expectedCookie: Boolean) {
                    val server = if (profile == second.id) pinnedServer else defaultServer
                    val other = if (profile == second.id) defaultServer else pinnedServer
                    val entry = store.createEntry("QA $marker", "http://$host/$marker", profile, mode)
                    created += entry.id
                    // Previous instance and Gecko children must actually terminate before the next grant.
                    val launch = withTimeout(25_000) {
                        var result: BrowserLaunch? = null
                        while (result == null) {
                            try { result = core.acquire(entry.id) }
                            catch (error: Exception) {
                                if (error.message != "PROFILE_BUSY") throw error
                                delay(200)
                            }
                        }
                        result
                    }
                    active = launch
                    app.startActivity(Intent().setClassName(app, "app.aibrowser.browser.BrowserActivity")
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("launch", launch))
                    val expectedDefault = if (marker == "pinned-only") null else selected
                    assertEquals("Opening a Profile must preserve the global default", expectedDefault, store.readSettings().selectedNodeId)
                    if (marker == "offline") {
                        withTimeout(25_000) { while (pinnedServer.refused.get() == 0) delay(100) }
                        delay(2_000)
                        assertFalse("Failed pinned Profile leaked to default", defaultServer.requests.any { it.path == "/offline" })
                        core.end(launch.lease.nonce)
                        active = null
                        return
                    }
                    val request = withTimeoutOrNull(55_000) {
                        while (server.requests.none { it.path == "/$marker" }) delay(100)
                        server.requests.first { it.path == "/$marker" }
                    } ?: error("No $mode fixture request arrived at $marker")
                    assertFalse("Wrong upstream received /$marker", other.requests.any { it.path == "/$marker" })
                    assertEquals("HTTP cookie at $marker", expectedCookie, "qa_account=first" in request.cookie)
                    if (marker == "pinned-only") {
                        core.end(launch.lease.nonce)
                        active = null
                        return
                    }
                    val prefix = "/observed/$marker/"
                    val checked = withTimeoutOrNull(25_000) {
                        while (server.requests.none { it.path.startsWith(prefix) }) delay(100)
                        server.requests.first { it.path.startsWith(prefix) }
                    } ?: error("No browser storage observation at $marker ($mode)")
                    val fields = checked.path.removePrefix(prefix).split('/')
                    assertEquals("$marker storage probe: ${checked.path}", "ok", fields.firstOrNull())
                    assertEquals("$marker browser observation field count", 10, fields.size)
                    assertEquals("$marker localhost secure context", "secure", fields[1])
                    assertEquals("$marker WebRTC disabled", "undefined", fields[2])
                    assertEquals("$marker HttpOnly cookie hidden from JavaScript", "cookie-hidden", fields[3])
                    assertEquals("$marker localStorage", if (expectedCookie) "account-local" else "empty", fields[4])
                    assertEquals("$marker IndexedDB", if (expectedCookie) "account-db" else "empty", fields[5])
                    assertEquals("$marker Service Worker registration", if (expectedCookie) "active" else "missing", fields[6])
                    assertEquals("$marker CacheStorage", if (expectedCookie) "account-worker" else "empty", fields[7])
                    assertEquals(
                        "$marker running Service Worker reading CacheStorage",
                        if (marker == "separate") "no-worker" else "account-worker",
                        fields[8],
                    )
                    assertEquals("Fresh HTTP resource is fetched once per Profile", if (marker == "write") 1 else 2,
                        (defaultServer.requests + pinnedServer.requests).count { it.path == "/qa-cacheable" })
                    assertEquals("No-store resource reaches the proxy on every visit",
                        when (marker) { "write" -> 1; "separate" -> 2; else -> 3 },
                        (defaultServer.requests + pinnedServer.requests).count { it.path == "/qa-no-store" })
                    if (marker == "write") assertTrue("First Profile loaded its worker script through SOCKS",
                        server.requests.any { it.path == "/qa-storage-worker.js" })
                    if (marker == "shared") {
                        val manager = checkNotNull(app.getSystemService(ActivityManager::class.java))
                        val task = checkNotNull(manager.appTasks.singleOrNull {
                            it.taskInfo?.topActivity?.className == BrowserActivity::class.java.name
                        }) { "Expected one existing browser task before Home" }
                        fun browserPid() = manager.runningAppProcesses?.singleOrNull {
                            it.uid == Process.myUid() && it.processName == "${app.packageName}:browser"
                        }?.pid
                        val originalPid = checkNotNull(browserPid()) { "Browser PID missing before Home" }
                        val document = UUID.fromString(fields[9]).toString()
                        val heartbeatPrefix = "/heartbeat/shared/"
                        val originalHeartbeat = withTimeoutOrNull(10_000) {
                            while (server.requests.none { it.path.startsWith(heartbeatPrefix) }) delay(100)
                            server.requests.first { it.path.startsWith(heartbeatPrefix) }
                        } ?: error("No baseline request from the shared document")
                        assertTrue("Baseline heartbeat belongs to the observed document",
                            originalHeartbeat.path.startsWith("$heartbeatPrefix$document/"))
                        val priorFull = (core.state.value.full as ModeState.Ready).epoch
                        val priorRules = (core.state.value.rules as ModeState.Ready).epoch
                        assertEquals("Initial shared document GET count", 1, server.requests.count { it.path == "/shared" })

                        // This token only drives startup and cold switches. The real Activities own visibility here.
                        core.reportVisible(owner, ++visibilitySequence, false)
                        ParcelFileDescriptor.AutoCloseInputStream(
                            instrument.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME"),
                        ).use { it.readBytes() }
                        delay(1_200) // Exceed the launcher's visibility grace period.
                        val backgroundCount = server.requests.count { it.path.startsWith(heartbeatPrefix) }
                        val nextHeartbeat = withTimeoutOrNull(25_000) {
                            while (server.requests.count { it.path.startsWith(heartbeatPrefix) } <= backgroundCount) delay(100)
                            server.requests.last { it.path.startsWith(heartbeatPrefix) }
                        } ?: error("No proxied heartbeat from the background document")
                        assertEquals("Background document identity", heartbeatPrefix + document, nextHeartbeat.path.substringBeforeLast('/'))
                        assertEquals("Full proxy epoch on Home", priorFull, (core.state.value.full as ModeState.Ready).epoch)
                        assertEquals("Rules proxy epoch on Home", priorRules, (core.state.value.rules as ModeState.Ready).epoch)
                        task.moveToFront()
                        withTimeout(20_000) {
                            while (server.requests.last { it.path.startsWith(heartbeatPrefix) } == nextHeartbeat) delay(100)
                        }
                        assertEquals("Browser PID after Home", originalPid, browserPid())
                        assertEquals("Shared document GET count after Home", 1, server.requests.count { it.path == "/shared" })
                        assertNull("Home is not an explicit minimize", core.minimizedEntryId.value)

                        val card = "${entry.title}，账号 Profile：${first.name}，"
                        suspend fun minimize() {
                            click("浏览器菜单")
                            click("最小化")
                            withTimeout(5_000) { core.minimizedEntryId.first { it == entry.id } }
                            awaitNode(card, minimized = true)
                        }
                        suspend fun verifyLiveDocument() {
                            val baseline = server.requests.last { it.path.startsWith(heartbeatPrefix) }
                            withTimeout(15_000) {
                                while (server.requests.last { it.path.startsWith(heartbeatPrefix) } == baseline) delay(100)
                            }
                            assertEquals(originalPid, browserPid())
                            assertEquals(launch, core.acquire(entry.id))
                            assertEquals("Restore must not reload the start URL", 1, server.requests.count { it.path == "/shared" })
                            assertTrue(server.requests.last { it.path.startsWith(heartbeatPrefix) }.path.startsWith("$heartbeatPrefix$document/"))
                        }
                        minimize()
                        verifyLiveDocument()
                        awaitNode(card, minimized = true, performClick = true)
                        withTimeout(10_000) { core.minimizedEntryId.first { it == null } }
                        verifyLiveDocument()

                        minimize()
                        click("账号 Profile 管理")
                        awaitNode("新建")
                        val error = runCatching { app.deleteProfile(unused.id) }.exceptionOrNull()
                        assertEquals("PROFILE_BUSY", error?.message)
                        assertEquals(ProfileState.ACTIVE, store.profiles.value.single { it.id == unused.id }.state)
                        app.startActivity(Intent(app, ResumeBrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        withTimeout(10_000) { core.minimizedEntryId.first { it == null } }
                        verifyLiveDocument()
                        minimize()
                        assertEquals(originalPid, browserPid())
                        Process.killProcess(originalPid)
                        withTimeout(10_000) { core.minimizedEntryId.first { it == null } }

                        awaitNode(card, minimized = false)
                        val requestsBeforeColdStart = server.requests.count { it.path == "/shared" }
                        awaitNode(card, minimized = false, performClick = true)
                        withTimeout(40_000) {
                            while (server.requests.count { it.path == "/shared" } <= requestsBeforeColdStart) delay(100)
                        }
                        assertNotEquals("A dead session must open cold", originalPid, checkNotNull(browserPid()))
                        click("浏览器菜单")
                        click("关闭")
                        withTimeout(10_000) { while (browserPid() != null) delay(100) }
                        assertNull(core.minimizedEntryId.value)
                        awaitNode(card, minimized = false)
                        deleteAfterExit(unused.id)
                        assertFalse(store.profiles.value.any { it.id == unused.id })
                    }
                    core.end(launch.lease.nonce)
                    active = null
                }

                core.select(null)
                visit(second.id, RouteMode.FULL, "pinned-only", false)
                core.select(selected)
                val result = withTimeoutOrNull(45_000) {
                    core.state.first {
                        it.targetNodeId == selected &&
                            ((it.full is ModeState.Ready && it.rules is ModeState.Ready) ||
                                it.full is ModeState.Blocked || it.rules is ModeState.Blocked)
                    }
                }
                val observed = result ?: core.state.value
                assertTrue("Proxy readiness FULL=" + observed.full + ", RULES=" + observed.rules,
                    observed.targetNodeId == selected && observed.full is ModeState.Ready && observed.rules is ModeState.Ready)


                visit(first.id, RouteMode.FULL, "write", false)
                visit(second.id, RouteMode.FULL, "separate", false)
                visit(first.id, RouteMode.RULES, "shared", true)
                pinnedServer.offline = true
                visit(second.id, RouteMode.FULL, "offline", false)
            } catch (error: Throwable) {
                failure = error
                throw error
            } finally {
                active?.let { core.end(it.lease.nonce) }
                core.select(previous)
                withTimeoutOrNull(10_000) { core.state.first { it.targetNodeId == previous } }
                core.reportVisible(owner, ++visibilitySequence, false)
                created.forEach { store.deleteEntry(it) }
                pinnedServer.close()
                try {
                    for (profile in listOf(first, second, unused)) {
                        if (store.profiles.value.any { it.id == profile.id }) deleteAfterExit(profile.id)
                    }
                    fixed?.let { store.deleteNode(it, allowSelected = true) }
                    selected?.let { store.deleteNode(it, allowSelected = true) }
                } catch (cleanup: Exception) {
                    failure?.addSuppressed(cleanup) ?: throw cleanup
                }
            }
        }
        Unit
    }

    private suspend fun click(label: String) = awaitNode(label, performClick = true)

    private suspend fun awaitNode(label: String, minimized: Boolean? = null, performClick: Boolean = false) {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val automation = instrument.uiAutomation
        fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            if (node == null) return null
            if (matches(node)) return node
            for (index in 0 until node.childCount) {
                find(node.getChild(index), matches)?.let { return it }
            }
            return null
        }
        var window = "no active window"
        var observation = "no match"
        var lastMatch = "never matched"
        var scrolls = 0
        withTimeoutOrNull(20_000) {
            var scroll = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            while (true) {
                delay(200)
                // Compose reuses virtual nodes as the grid scrolls and updates their actions in place.
                if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
                val root = automation.rootInActiveWindow
                window = if (root == null) "no active window" else "${root.packageName}/${root.className} #${root.windowId}"
                if (root == null || root.packageName?.toString() != instrument.targetContext.packageName) continue
                if (Build.VERSION.SDK_INT < 34 && !root.refresh()) continue
                val match = find(root) { it.text?.contains(label) == true || it.contentDescription?.contains(label) == true }
                if (match == null) {
                    observation = "label absent"
                    if (minimized == null) continue
                    val grid = find(root) { it.isScrollable } ?: continue
                    if (grid.actionList.none { it.id == scroll }) {
                        scroll = if (scroll == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
                            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        } else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    }
                    val accepted = grid.performAction(scroll)
                    observation = "label absent, scroll=$scroll accepted=$accepted"
                    scrolls++
                    continue
                }
                if (!performClick && minimized == null) break
                observation = "no clickable ancestor"
                val button = generateSequence(match) { it.parent }.firstOrNull { it.isClickable } ?: continue
                if (Build.VERSION.SDK_INT < 34 && !button.refresh()) continue
                observation = "found clickable node"
                if (minimized != null) {
                    val action = button.actionList.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_CLICK }
                    val state = if (Build.VERSION.SDK_INT >= 30) button.stateDescription else null
                    lastMatch = "action=${action?.label} state=$state"
                    if (action?.label?.toString() != (if (minimized) "恢复" else "打开")) continue
                    if (Build.VERSION.SDK_INT >= 30 && state?.contains("已最小化") != minimized) continue
                }
                if (!performClick || button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) break
                observation = "click rejected"
            }
        } ?: error("Could not ${if (performClick) "click" else "find"} $label (minimized=$minimized). " +
            "Window=$window, $observation, $lastMatch, scroll attempts=$scrolls")
    }

    private data class OriginRequest(val path: String, val cookie: String)

    private class TestUpstream(private val host: String) : Closeable {
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newFixedThreadPool(6)
        val requests = ConcurrentLinkedQueue<OriginRequest>()
        @Volatile var offline = false
        val refused = java.util.concurrent.atomic.AtomicInteger()
        val port: Int get() = server.localPort
        private val accept = Thread {
            try {
                while (!server.isClosed) {
                    val socket = server.accept()
                    pool.execute { socket.use { runCatching { handle(it) } } }
                }
            } catch (_: java.io.IOException) { }
        }.apply { isDaemon = true; start() }

        private fun handle(socket: Socket) {
            socket.soTimeout = 8_000
            val input = DataInputStream(socket.getInputStream().buffered())
            val out = socket.getOutputStream()
            require(input.readUnsignedByte() == 5)
            input.readFully(ByteArray(input.readUnsignedByte()))
            out.write(byteArrayOf(5, 0))
            require(input.readUnsignedByte() == 5 && input.readUnsignedByte() == 1)
            input.readUnsignedByte()
            require(input.readUnsignedByte() == 3)
            val name = ByteArray(input.readUnsignedByte()).also(input::readFully).decodeToString()
            val port = input.readUnsignedShort()
            if (offline && name == host) refused.incrementAndGet()
            if (offline || name != host || port != 80) {
                out.write(byteArrayOf(5, 2, 0, 1, 0, 0, 0, 0, 0, 0))
                return
            }
            out.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 80))
            val reader = input.bufferedReader(Charsets.US_ASCII)
            val path = reader.readLine().split(' ')[1]
            var cookie = ""
            repeat(80) {
                val header = reader.readLine() ?: return
                if (header.isEmpty()) {
                    requests += OriginRequest(path, cookie)
                    val marker = path.removePrefix("/")
                    val body = when (marker) {
                        "write", "separate", "shared" -> STORAGE_PAGE
                        "qa-storage-worker.js" -> STORAGE_WORKER
                        else -> "OK"
                    }
                    val contentType = if (marker == "qa-storage-worker.js") "text/javascript" else "text/html"
                    val setCookie = if (marker == "write") "Set-Cookie: qa_account=first; Max-Age=86400; Path=/; HttpOnly\r\n" else ""
                    val cacheControl = if (marker == "qa-cacheable") "private, max-age=86400" else "no-store"
                    val bytes = body.toByteArray()
                    out.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nCache-Control: $cacheControl\r\n" +
                        "Content-Type: $contentType; charset=UTF-8\r\n" + setCookie + "Content-Length: " + bytes.size + "\r\n\r\n").toByteArray())
                    out.write(bytes)
                    out.flush()
                    return
                }
                if (header.startsWith("Cookie:", true)) cookie = header.substringAfter(':').trim()
            }
        }
        override fun close() {
            server.close()
            pool.shutdownNow()
            accept.join(1000)
        }
    }
    private companion object {
        val STORAGE_PAGE = """
            <!doctype html><title>Local storage test</title>
            <script>
            const visit = location.pathname.slice(1);
            const cacheKey = '/qa-cached-account';
            document.documentElement.dataset.documentMarker = crypto.randomUUID();

            if (visit === 'shared') {
                let sequence = 0;
                let pending = false;
                setInterval(async () => {
                    if (pending) return;
                    pending = true;
                    const marker = document.documentElement.dataset.documentMarker;
                    try {
                        await fetch('/heartbeat/shared/' + marker + '/' + ++sequence,
                            {cache: 'no-store', signal: AbortSignal.timeout(1200)});
                    } catch (_) {
                        // Requests made while the bridge is suspended are expected to fail.
                    } finally {
                        pending = false;
                    }
                }, 350);
            }

            function openDatabase() {
                return new Promise((resolve, reject) => {
                    const request = indexedDB.open('qa-profile', 1);
                    request.onupgradeneeded = () => request.result.createObjectStore('account');
                    request.onsuccess = () => resolve(request.result);
                    request.onerror = () => reject(request.error);
                });
            }

            function transact(database, mode, action) {
                return new Promise((resolve, reject) => {
                    const transaction = database.transaction('account', mode);
                    const request = action(transaction.objectStore('account'));
                    transaction.oncomplete = () => resolve(request.result);
                    transaction.onabort = () => reject(transaction.error);
                    transaction.onerror = () => reject(transaction.error);
                });
            }

            function workerCache(registration, write) {
                return new Promise((resolve, reject) => {
                    const channel = new MessageChannel();
                    const timeout = setTimeout(() => {
                        channel.port1.close();
                        reject(new Error('WorkerTimeout'));
                    }, 8000);
                    channel.port1.onmessage = ({data}) => {
                        clearTimeout(timeout);
                        channel.port1.close();
                        if (data.error) reject(new Error(data.error));
                        else resolve(data.value);
                    };
                    registration.active.postMessage({write}, [channel.port2]);
                });
            }

            function observe(fields) {
                return fetch('/observed/' + visit + '/' + fields.map(encodeURIComponent).join('/'));
            }

            (async () => {
                let step = 'secure-context';
                try {
                    if (!isSecureContext) throw new Error('InsecureContext');
                    const cookie = document.cookie.includes('qa_account=') ? 'cookie-readable' : 'cookie-hidden';
                    const local = localStorage.getItem('account') || 'empty';

                    step = 'http-cache';
                    for (const path of ['/qa-cacheable', '/qa-no-store']) {
                        if (await (await fetch(path)).text() !== 'OK') throw new Error('BadResource');
                    }

                    step = 'indexed-db';
                    const database = await openDatabase();
                    let indexed;
                    try {
                        indexed = (await transact(database, 'readonly', store => store.get('marker'))) || 'empty';
                        if (visit === 'write') {
                            await transact(database, 'readwrite', store => store.put('account-db', 'marker'));
                            localStorage.setItem('account', 'account-local');
                        }
                    } finally {
                        database.close();
                    }

                    step = 'cache-storage';
                    const cache = await caches.match(cacheKey);
                    const cached = cache ? await cache.text() : 'empty';
                    step = 'service-worker-registration';
                    let registration = await navigator.serviceWorker.getRegistration('/');
                    const existingWorker = registration?.active ? 'active' : 'missing';
                    if (visit === 'write') {
                        await navigator.serviceWorker.register('/qa-storage-worker.js');
                        registration = await navigator.serviceWorker.ready;
                    }
                    step = 'service-worker-cache';
                    const workerValue = registration?.active
                        ? await workerCache(registration, visit === 'write')
                        : 'no-worker';
                    await observe(['ok', 'secure', typeof RTCPeerConnection, cookie, local, indexed,
                        existingWorker, cached, workerValue, document.documentElement.dataset.documentMarker]);
                } catch (error) {
                    await observe(['error', step, error.name || 'Error']);
                }
            })();
            </script>
        """.trimIndent()

        val STORAGE_WORKER = """
            self.addEventListener('install', event => event.waitUntil(self.skipWaiting()));
            self.addEventListener('activate', event => event.waitUntil(self.clients.claim()));
            self.addEventListener('message', event => {
                event.waitUntil((async () => {
                    try {
                        const cache = await caches.open('qa-profile-cache');
                        if (event.data.write) {
                            await cache.put('/qa-cached-account', new Response('account-worker'));
                        }
                        const response = await cache.match('/qa-cached-account');
                        event.ports[0].postMessage({value: response ? await response.text() : 'empty'});
                    } catch (error) {
                        event.ports[0].postMessage({error: error.name});
                    }
                })());
            });
        """.trimIndent()
    }

}
