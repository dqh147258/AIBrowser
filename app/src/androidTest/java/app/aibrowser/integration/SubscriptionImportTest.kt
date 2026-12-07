package app.aibrowser.integration

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aibrowser.AIBrowserApplication
import app.aibrowser.imports.ImportFailure
import app.aibrowser.imports.SubscriptionDownload
import app.aibrowser.proxy.config.ConfigRepository
import app.aibrowser.store.LibraryStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class SubscriptionImportTest {
    @Test fun bootstrapAsksBeforeConnectingAndCommitsOnlyParsedContent() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AIBrowserApplication
        // The fixture uses a separate SQLite database and never contacts an external service.
        val db = "subscription-test-" + UUID.randomUUID() + ".db"
        val store = LibraryStore(app, db)
        val repo = ConfigRepository(store)
        val downloader = SubscriptionDownload(store, repo, app.coordinator)
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val sub = repo.registerSubscription("http://127.0.0.1:" + server.localPort + "/subscription")
            try {
                var prompts = 0
                try {
                    downloader.refresh(sub.id) { _, direct -> prompts++; assertTrue(direct); false }
                    fail("Direct bootstrap must be cancellable")
                } catch (error: ImportFailure) { assertEquals("CANCELLED", error.code) }
                assertEquals(1, prompts)
                assertTrue(store.nodes.value.isEmpty())
                val worker = thread(isDaemon = true) {
                    server.accept().use { socket ->
                        val headers = socket.getInputStream().bufferedReader()
                        check(headers.readLine().startsWith("GET /subscription "))
                        while (!headers.readLine().isNullOrEmpty()) { }
                        val body = "socks://example.invalid:9000#Fixture"
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.length +
                            "\r\nConnection: close\r\n\r\n" + body).toByteArray())
                    }
                }
                val result = downloader.refresh(sub.id) { authority, direct ->
                    assertTrue(direct)
                    assertEquals("127.0.0.1:" + server.localPort, authority)
                    true
                }
                worker.join(5000)
                assertEquals(1, result.report.inserted)
                assertEquals(sub.id, store.nodes.value.single().sourceId)
            } finally {
                store.close()
                app.deleteDatabase(db)
            }
        }
        Unit
    }
}
