package app.aibrowser.proxy.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import app.aibrowser.model.RouteMode
import app.aibrowser.proxy.config.CompileResult
import app.aibrowser.proxy.config.ConfigRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal val handshakeTimers = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }

internal class ModeRun(
    private val context: Context,
    private val repository: ConfigRepository,
    val nodeId: String,
    val selectionId: String,
    val mode: RouteMode,
    val epoch: String,
    val portAttempt: Int,
    private val onLost: (ModeRun) -> Unit,
) : Closeable {
    private val lock = Any()
    private val core = CompletableDeferred<IModeCore>()
    private val sockets = mutableSetOf<Socket>()
    private var bound = false
    private var remote: IModeCore? = null
    @Volatile private var live = true
    @Volatile var endpoint: ModeEndpoint? = null
        private set
    @Volatile var contentVersion: String = ""
        private set
    @Volatile var fullOutboundTag: String? = null
        private set

    private val binderDeath = IBinder.DeathRecipient { lost() }
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            synchronized(lock) {
                if (!live) return
                try {
                    binder.linkToDeath(binderDeath, 0)
                    val service = IModeCore.Stub.asInterface(binder)
                    remote = service
                    core.complete(service)
                } catch (_: Exception) {
                    lost()
                }
            }
        }
        override fun onServiceDisconnected(name: ComponentName) = lost()
        override fun onBindingDied(name: ComponentName) = lost()
        override fun onNullBinding(name: ComponentName) = lost()
    }

    suspend fun start(): ModeEndpoint {
        val reservation = ServerSocket()
        return reservation.use { portSocket ->
            portSocket.bind(InetSocketAddress(LOOPBACK, 0))
            val identity = ModeTls.create(portSocket.localPort)
            val compiled = repository.compileModeVersioned(nodeId, mode, identity.binding)
            val config = when (val result = compiled.result) {
                is CompileResult.Failure -> throw RuntimeFailure(result.code)
                is CompileResult.Success -> result.json
            }
            contentVersion = compiled.contentVersion
            fullOutboundTag = compiled.fullOutboundTag
            try {
                if (config.size > MAX_MODE_CONFIG_BYTES) throw RuntimeFailure("CONFIG_TOO_LARGE")
                if (config.isEmpty()) throw RuntimeFailure("CONFIG_TRANSFER_FAILED")
                val service = bind()
                portSocket.close()
                val verified = transfer(service, config)
                if (verified.first != identity.binding.port ||
                    !MessageDigest.isEqual(verified.second, identity.publicKeyFingerprint)
                ) {
                    throw RuntimeFailure("CORE_FAILED")
                }
                val active = ModeEndpoint(verified.first, identity.binding.user, identity.binding.secret, verified.second)
                probe(active, service)
                if (!live) throw RuntimeFailure("STALE_LEASE")
                endpoint = active
                active
            } finally {
                config.fill(0)
            }
        }
    }

    private suspend fun bind(): IModeCore {
        synchronized(lock) {
            if (!live) throw RuntimeFailure("STALE_LEASE")
            val component = if (mode == RouteMode.FULL) FullCoreService::class.java else RulesCoreService::class.java
            bound = context.bindService(Intent(context, component), connection, Context.BIND_AUTO_CREATE)
            if (!bound) throw RuntimeFailure("CORE_FAILED")
        }
        return withTimeout(HANDSHAKE_MS.toLong()) { core.await() }
    }

    private suspend fun transfer(service: IModeCore, bytes: ByteArray): Pair<Int, ByteArray> {
        val started = CompletableDeferred<Pair<Int, ByteArray>>()
        val callback = object : IModeCallback.Stub() {
            override fun onStarted(selection: String, epochId: String, port: Int, fingerprint: ByteArray) {
                if (selection == selectionId && epochId == epoch && live) started.complete(port to fingerprint)
            }
            override fun onFailed(selection: String, epochId: String, code: String) {
                if (selection == selectionId && epochId == epoch && live) started.completeExceptionally(RuntimeFailure(code))
            }
        }
        val (reader, writer) = ParcelFileDescriptor.createReliablePipe()
        val timeout = handshakeTimers.schedule({ runCatching { writer.closeWithError("timeout") } }, 30, TimeUnit.SECONDS)
        try {
            // The original reader shares reliable-pipe status with the Binder copy.
            // Closing it before the remote checks EOF can consume the writer's success status.
            synchronized(lock) {
                if (!live) throw RuntimeFailure("STALE_LEASE")
                service.startMode(selectionId, mode.name, epoch, bytes.size, reader, callback)
            }
            try {
                ConfigPipe.write(writer, bytes) { live }
                writer.close()
            } catch (_: Exception) {
                runCatching { writer.closeWithError("transfer failed") }
                throw RuntimeFailure("CONFIG_TRANSFER_FAILED")
            }
            return withTimeout(30_000) { started.await() }
        } finally {
            timeout.cancel(false)
            runCatching { reader.close() }
            runCatching { writer.close() }
        }
    }

    fun checkHealthy() {
        val service = synchronized(lock) { remote } ?: throw RuntimeFailure("CORE_FAILED")
        val active = endpoint ?: throw RuntimeFailure("CORE_FAILED")
        probe(active, service)
    }

    private fun probe(active: ModeEndpoint, service: IModeCore) {
        if (!service.isModeRunning(selectionId, epoch)) throw RuntimeFailure("CORE_FAILED")
        withSocket { raw -> timed(raw) { active.authenticate(raw) { live }.use { } } }
    }

    suspend fun <T> tunnel(request: ByteArray, block: (Socket) -> T): T = withContext(Dispatchers.IO) {
        val active = endpoint ?: throw RuntimeFailure("CORE_FAILED")
        withSocket { raw ->
            val tls = timed(raw) {
                val socket = active.authenticate(raw) { live }
                if (!live) throw RuntimeFailure("STALE_LEASE")
                val reply = Socks5.connect(socket.inputStream, socket.outputStream, request)
                if (reply[1].toInt() != 0) throw RuntimeFailure("CORE_FAILED")
                socket
            }
            tls.use {
                if (!live) throw RuntimeFailure("STALE_LEASE")
                block(it).also { if (!live) throw RuntimeFailure("STALE_LEASE") }
            }
        }
    }

    private fun <T> timed(raw: Socket, block: () -> T): T {
        val timeout = handshakeTimers.schedule({ runCatching { raw.close() } }, HANDSHAKE_MS.toLong(), TimeUnit.MILLISECONDS)
        return try {
            block()
        } finally {
            timeout.cancel(false)
        }
    }

    private inline fun <T> withSocket(block: (Socket) -> T): T {
        val raw = Socket()
        try {
            synchronized(lock) {
                if (!live) throw RuntimeFailure("STALE_LEASE")
                sockets.add(raw)
            }
            return block(raw)
        } finally {
            runCatching { raw.close() }
            synchronized(lock) { sockets.remove(raw) }
        }
    }

    private fun lost() {
        if (live) {
            core.completeExceptionally(RuntimeFailure("CORE_FAILED"))
            onLost(this)
        }
    }

    override fun close() {
        val service = synchronized(lock) {
            if (!live) return
            live = false
            endpoint = null
            sockets.forEach { runCatching { it.close() } }
            sockets.clear()
            core.cancel()
            remote.also { remote = null }
        }
        if (service != null) {
            runCatching { service.stopMode(selectionId, epoch) }
            runCatching { service.asBinder().unlinkToDeath(binderDeath, 0) }
        }
        if (bound) runCatching { context.unbindService(connection) }
    }
}
