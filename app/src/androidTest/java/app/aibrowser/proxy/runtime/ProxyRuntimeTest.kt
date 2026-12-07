package app.aibrowser.proxy.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aibrowser.model.RouteMode
import app.aibrowser.proxy.config.CompileResult
import app.aibrowser.proxy.config.ConfigCompiler
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ProxyRuntimeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun twoNativeModesRejectWrongCredentialsAndStoppingOneLeavesOtherUsable() {
        BoundMode(RouteMode.FULL).use { full ->
            BoundMode(RouteMode.RULES).use { rules ->
                val first = full.start(ordinary = true)
                val second = rules.start(ordinary = true)
                assertNotEquals(first.binding.port, second.binding.port)
                authenticate(first)
                authenticate(second)
                Socket().use { raw ->
                    val wrong = ModeEndpoint(first.binding.port, second.binding.user, second.binding.secret, first.publicKeyFingerprint)
                    assertTrue(runCatching { wrong.authenticate(raw) { true } }.isFailure)
                }
                Socket().use { raw ->
                    val wrongPin = ModeEndpoint(first.binding.port, first.binding.user, first.binding.secret, second.publicKeyFingerprint)
                    assertTrue(runCatching { wrongPin.authenticate(raw) { true } }.isFailure)
                }
                rules.stop()
                assertFalse(rules.isRunning())
                assertTrue(full.isRunning())
                authenticate(first)
            }
        }
    }

    @Test
    fun realBinderAcceptsLargeAndBoundaryConfigsAndRejectsLengthAndUtf8Errors() {
        BoundMode(RouteMode.RULES).use { rules ->
            authenticate(rules.start(length = 1024 * 1024 + 37))
            authenticate(rules.start(length = MAX_MODE_CONFIG_BYTES))
            val identity = identity()
            val bytes = rules.config(identity)
            assertEquals("CONFIG_TOO_LARGE", rules.transfer(bytes, MAX_MODE_CONFIG_BYTES + 1).code)
            assertEquals("CONFIG_TRANSFER_FAILED", rules.transfer(bytes, bytes.size + 1).code)
            assertEquals("CONFIG_TRANSFER_FAILED", rules.transfer(bytes, bytes.size - 1).code)
            assertEquals("CONFIG_TRANSFER_FAILED", rules.transfer(bytes + byteArrayOf(0xff.toByte())).code)
            assertEquals("CONFIG_TRANSFER_FAILED", rules.transfer(bytes + byteArrayOf('{'.code.toByte())).code)
        }
    }

    @Test
    fun unixChallengeIsLocalAndClosingItRevokesHandshakeAndPath() {
        val path = File(context.noBackupFilesDir, "t" + UUID.randomUUID().toString().take(12))
        val bridge = UnixSocksBridge()
        val grant = BridgeGrant("test", "selection", RouteMode.FULL, "epoch")
        val proof = CompletableFuture<String>()
        try {
            bridge.open(path.absolutePath, grant, null, { uid, pid -> uid == Process.myUid() && pid == Process.myPid() },
                { proof.completeExceptionally(IllegalStateException()) },
                { key, token -> if (key == grant) proof.complete(token) })
            localSocket(path).use { local ->
                val input = local.inputStream
                val output = local.outputStream
                output.write(byteArrayOf(5, 1, 0))
                assertArrayEquals(byteArrayOf(5, 0), ByteArray(2).also { java.io.DataInputStream(input).readFully(it) })
                val reply = Socks5.connect(input, output, Socks5.domainRequest(UnixSocksBridge.SELF_CHECK_HOST, 80))
                assertArrayEquals(Socks5.success, reply)
                output.write("GET /probe HTTP/1.1\r\nHost: self-check.aibrowser.invalid\r\n\r\n".toByteArray())
                val response = input.readBytes().toString(Charsets.US_ASCII)
                assertTrue(response.startsWith("HTTP/1.1 200 OK\r\n"))
                assertTrue(response.contains("<title>" + proof.get(3, TimeUnit.SECONDS) + "</title>"))
            }
            localSocket(path).use { waiting ->
                waiting.outputStream.write(byteArrayOf(5, 1, 0))
                assertEquals(5, waiting.inputStream.read())
                assertEquals(0, waiting.inputStream.read())
                bridge.close()
                val read = runCatching { waiting.inputStream.read() }
                assertTrue(read.isFailure || read.getOrNull() == -1)
            }
            assertFalse(path.exists())
        } finally {
            bridge.close()
        }
    }

    private fun localSocket(path: File): LocalSocket = LocalSocket().apply {
        connect(LocalSocketAddress(path.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
        soTimeout = 3_000
    }

    private fun authenticate(identity: ModeTls) {
        val binding = identity.binding
        val endpoint = ModeEndpoint(binding.port, binding.user, binding.secret, identity.publicKeyFingerprint)
        Socket().use { raw ->
            endpoint.authenticate(raw) { true }.use { }
        }
    }

    private fun identity(): ModeTls = ServerSocket().use { socket ->
        socket.bind(InetSocketAddress(LOOPBACK, 0))
        ModeTls.create(socket.localPort)
    }

    private data class CoreResult(val port: Int = -1, val fingerprint: ByteArray = byteArrayOf(), val code: String? = null)

    private inner class BoundMode(private val mode: RouteMode) : Closeable {
        private val binder = CompletableFuture<IModeCore>()
        private val selection = UUID.randomUUID().toString()
        private var epoch = ""
        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                binder.complete(IModeCore.Stub.asInterface(service))
            }
            override fun onServiceDisconnected(name: ComponentName) {
                binder.completeExceptionally(IllegalStateException("core process disconnected"))
            }
        }

        init {
            val component = if (mode == RouteMode.FULL) FullCoreService::class.java else RulesCoreService::class.java
            assertTrue(context.bindService(Intent(context, component), connection, Context.BIND_AUTO_CREATE))
        }

        fun config(identity: ModeTls, ordinary: Boolean = false): ByteArray {
            val json = """
                {"outbounds":[{"tag":"proxy","protocol":"socks",
                "settings":{"servers":[{"address":"127.0.0.1","port":43691}]}}]}
            """.trimIndent()
            val result = if (ordinary) {
                ConfigCompiler.compileMode("socks://127.0.0.1:43691#QA", null, mode, identity.binding)
            } else {
                ConfigCompiler.compileMode(json, "proxy", mode, identity.binding)
            }
            check(result is CompileResult.Success) { (result as CompileResult.Failure).code }
            return result.json
        }

        fun start(length: Int? = null, ordinary: Boolean = false): ModeTls {
            val identity = identity()
            val config = config(identity, ordinary)
            val padded = if (length == null) config else config.copyOf(length).apply {
                fill(' '.code.toByte(), config.size)
            }
            val result = transfer(padded)
            assertEquals(null, result.code)
            assertEquals(identity.binding.port, result.port)
            assertArrayEquals(identity.publicKeyFingerprint, result.fingerprint)
            assertTrue(isRunning())
            return identity
        }

        fun transfer(config: ByteArray, declaredBytes: Int = config.size): CoreResult {
            val result = CompletableFuture<CoreResult>()
            epoch = UUID.randomUUID().toString()
            val operation = epoch
            val callback = object : IModeCallback.Stub() {
                override fun onStarted(selectionId: String, epochId: String, port: Int, pin: ByteArray) {
                    if (selectionId == selection && epochId == operation) result.complete(CoreResult(port, pin))
                }

                override fun onFailed(selectionId: String, epochId: String, code: String) {
                    if (selectionId == selection && epochId == operation) result.complete(CoreResult(code = code))
                }
            }
            val (reader, writer) = ParcelFileDescriptor.createReliablePipe()
            return reader.use { source ->
                writer.use { sink ->
                    service().startMode(selection, mode.name, operation, declaredBytes, source, callback)
                    if (declaredBytes in 1..MAX_MODE_CONFIG_BYTES) ConfigPipe.write(sink, config) { true }
                }
                result.get(40, TimeUnit.SECONDS)
            }
        }

        fun isRunning(): Boolean = service().isModeRunning(selection, epoch)
        fun stop() = service().stopMode(selection, epoch)
        override fun close() {
            try {
                if (epoch.isNotEmpty()) runCatching { stop() }
            } finally {
                context.unbindService(connection)
            }
        }

        private fun service(): IModeCore = binder.get(10, TimeUnit.SECONDS)
    }
}
