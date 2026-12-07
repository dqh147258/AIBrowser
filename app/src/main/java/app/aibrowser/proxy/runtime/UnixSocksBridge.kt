package app.aibrowser.proxy.runtime

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import app.aibrowser.model.RouteMode
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket

private const val MAX_FLOWS = 64
private const val FLOW_BUFFER_BYTES = 16 * 1024

internal data class BridgeGrant(
    val nonce: String,
    val selectionId: String,
    val mode: RouteMode,
    val epoch: String,
    val nodeId: String = "",
)

internal class UnixSocksBridge {
    private val acceptor = Executors.newSingleThreadExecutor()
    private val transfers = Executors.newFixedThreadPool(MAX_FLOWS * 2)
    private var listener: Listener? = null

    fun open(
        path: String,
        grant: BridgeGrant,
        endpoint: ModeEndpoint?,
        allowsPeer: (uid: Int, pid: Int) -> Boolean,
        onFailure: (BridgeGrant) -> Unit,
        onProbe: (BridgeGrant, String) -> Unit,
    ) {
        close()
        require(path.toByteArray(Charsets.UTF_8).size + 1 <= 108)
        val opened = Listener(path, grant, endpoint, allowsPeer, onFailure, onProbe)
        listener = opened
        acceptor.execute { opened.acceptAll() }
    }

    fun close() {
        listener?.close()
        listener = null
    }

    private inner class Listener(
        private val path: String,
        private val grant: BridgeGrant,
        private val endpoint: ModeEndpoint?,
        private val allowsPeer: (Int, Int) -> Boolean,
        private val onFailure: (BridgeGrant) -> Unit,
        private val onProbe: (BridgeGrant, String) -> Unit,
    ) : Closeable {
        private val owner = LocalSocket()
        private val server: LocalServerSocket
        private val lock = Any()
        private val flows = mutableSetOf<Flow>()
        private val proof = UUID.randomUUID().toString()
        @Volatile private var active = true

        init {
            try {
                owner.bind(LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM))
                Os.chmod(path, 0b110000000)
                server = LocalServerSocket(owner.fileDescriptor)
            } catch (error: Exception) {
                runCatching { owner.close() }
                File(path).delete()
                throw error
            }
        }

        fun acceptAll() {
            try {
                val poll = StructPollfd().apply {
                    fd = owner.fileDescriptor
                    events = OsConstants.POLLIN.toShort()
                }
                while (active) {
                    if (Os.poll(arrayOf(poll), 250) == 0 || !active) continue
                    val client = server.accept()
                    val credentials = runCatching { client.peerCredentials }.getOrNull()
                    if (credentials == null || !allowsPeer(credentials.uid, credentials.pid)) {
                        runCatching { client.close() }
                        continue
                    }
                    val flow = synchronized(lock) {
                        if (!active || flows.size >= MAX_FLOWS) null
                        else Flow(client).also { flows.add(it) }
                    }
                    if (flow == null) {
                        client.use {
                            if (active) runCatching { it.outputStream.write(byteArrayOf(5, 0xff.toByte())) }
                        }
                    } else {
                        transfers.execute { flow.handshake() }
                    }
                }
            } catch (_: Exception) {
                if (active) onFailure(grant)
            }
        }

        override fun close() {
            val pending = synchronized(lock) {
                if (!active) return
                active = false
                flows.toList().also { flows.clear() }
            }
            runCatching { owner.close() }
            runCatching { server.close() }
            File(path).delete()
            pending.forEach(Flow::close)
        }

        private inner class Flow(private val client: LocalSocket) : Closeable {
            private val raw = Socket()
            private val closed = AtomicBoolean()
            private val pendingDirections = AtomicInteger(2)

            private fun valid(): Boolean = active && !closed.get()

            fun handshake() {
                val timeout = handshakeTimers.schedule(::close, HANDSHAKE_MS.toLong(), TimeUnit.MILLISECONDS)
                var forwarding = false
                try {
                    if (!valid()) return
                    client.soTimeout = HANDSHAKE_MS
                    val fromClient = client.inputStream
                    val toClient = client.outputStream
                    val request = Socks5.accept(fromClient, toClient)
                    if (!valid()) return
                    val upstream = endpoint
                    if (upstream == null) {
                        if (request.contentEquals(SELF_CHECK)) localProbe(fromClient, toClient)
                        else if (valid()) toClient.write(Socks5.failed(2))
                        return
                    }
                    val tls = upstream.authenticate(raw, ::valid)
                    if (!valid()) return
                    val fromCore = tls.inputStream
                    val toCore = tls.outputStream
                    val reply = Socks5.connect(fromCore, toCore, request)
                    if (!valid()) return
                    toClient.write(reply)
                    if (reply[1].toInt() != 0) return
                    timeout.cancel(false)
                    tls.soTimeout = 0
                    client.soTimeout = 0
                    forwarding = true
                    transfers.execute { copy(fromCore, toClient) { client.shutdownOutput() } }
                    copy(fromClient, toCore) { finishTlsOutput(tls) }
                } catch (error: Socks5.ProtocolFailure) {
                    if (valid()) runCatching { client.outputStream.write(Socks5.failed(error.status)) }
                } catch (_: Exception) {
                    if (!forwarding && valid()) runCatching { client.outputStream.write(Socks5.failed(1)) }
                } finally {
                    timeout.cancel(false)
                    if (!forwarding) close()
                }
            }

            private fun localProbe(input: InputStream, output: OutputStream) {
                output.write(Socks5.success)
                val request = ByteArrayOutputStream()
                var delimiter = 0
                while (request.size() < 4096 && delimiter != HTTP_END) {
                    val value = input.read()
                    if (value < 0) return
                    request.write(value)
                    delimiter = (delimiter shl 8) or value
                }
                if (delimiter != HTTP_END || !valid()) return
                val lines = request.toString("US-ASCII").split("\r\n")
                val host = lines.drop(1).filter { it.substringBefore(':').equals("Host", ignoreCase = true) }
                if (lines.first() != "GET /probe HTTP/1.1" || host.size != 1 ||
                    !host.single().substringAfter(':').trim().equals(SELF_CHECK_HOST, ignoreCase = true)
                ) return
                val body = "<!doctype html><title>$proof</title>".toByteArray(Charsets.US_ASCII)
                val headers = (
                    "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nCache-Control: no-store\r\n" +
                        "Content-Length: " + body.size + "\r\nConnection: close\r\n\r\n"
                    ).toByteArray(Charsets.US_ASCII)
                onProbe(grant, proof)
                if (valid()) {
                    output.write(headers)
                    output.write(body)
                }
            }

            private fun copy(source: InputStream, sink: OutputStream, finish: () -> Unit) {
                try {
                    val buffer = ByteArray(FLOW_BUFFER_BYTES)
                    while (valid()) {
                        val read = source.read(buffer)
                        if (!valid()) return
                        if (read < 0) {
                            finish()
                            return
                        }
                        sink.write(buffer, 0, read)
                    }
                } catch (_: Exception) {
                    close()
                } finally {
                    if (pendingDirections.decrementAndGet() == 0) close()
                }
            }

            private fun finishTlsOutput(tls: SSLSocket) {
                try {
                    tls.shutdownOutput()
                } catch (_: UnsupportedOperationException) {
                    raw.shutdownOutput()
                }
            }

            override fun close() {
                if (!closed.compareAndSet(false, true)) return
                runCatching { raw.close() }
                runCatching { client.close() }
                synchronized(lock) { flows.remove(this) }
            }
        }
    }

    companion object {
        const val SELF_CHECK_HOST = "self-check.aibrowser.invalid"
        private const val SELF_CHECK_PORT = 80
        private const val HTTP_END = 0x0d0a0d0a
        private val SELF_CHECK = Socks5.domainRequest(SELF_CHECK_HOST, SELF_CHECK_PORT)
    }
}
