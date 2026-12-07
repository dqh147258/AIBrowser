package app.aibrowser.proxy.runtime

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import app.aibrowser.model.RouteMode
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.Libv2ray
import com.google.gson.JsonObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class FullCoreService : ModeCoreService(RouteMode.FULL)
class RulesCoreService : ModeCoreService(RouteMode.RULES)

abstract class ModeCoreService(private val mode: RouteMode) : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private val lock = Any()
    private val current = AtomicReference<Operation?>()
    private var destroyed = false
    private var running: Operation? = null
    private val geo by lazy { PinnedGeoAssets(applicationContext) }
    private val controller by lazy {
        Seq.setContext(applicationContext)
        Libv2ray.initCoreEnv(geo.path, "")
        Libv2ray.newCoreController(object : CoreCallbackHandler {
            override fun startup(): Long = 0
            override fun shutdown(): Long = 0
            override fun onEmitStatus(l: Long, s: String?): Long = 0
        })
    }

    private inner class Operation(
        val selection: String,
        val epoch: String,
        val length: Int,
        val source: ParcelFileDescriptor,
        val callback: IModeCallback,
    ) {
        val death = IBinder.DeathRecipient { cancel(this) }
        @Volatile var started = false

        fun isCurrent(): Boolean = current.get() === this

        fun release() {
            runCatching { source.close() }
            runCatching { callback.asBinder().unlinkToDeath(death, 0) }
        }
    }

    private val endpoint = object : IModeCore.Stub() {
        override fun startMode(
            selectionId: String,
            modeName: String,
            epoch: String,
            length: Int,
            readFd: ParcelFileDescriptor,
            callback: IModeCallback,
        ) {
            val operation = Operation(selectionId, epoch, length, readFd, callback)
            var accepted = false
            try {
                ownCaller()
                if (modeName != mode.name || selectionId.isEmpty() || epoch.isEmpty() || length !in 1..MAX_MODE_CONFIG_BYTES) {
                    val code = if (length > MAX_MODE_CONFIG_BYTES) "CONFIG_TOO_LARGE" else "CONFIG_TRANSFER_FAILED"
                    callback.onFailed(selectionId, epoch, code)
                    return
                }
                synchronized(lock) {
                    if (destroyed) return
                    callback.asBinder().linkToDeath(operation.death, 0)
                    current.getAndSet(operation)?.release()
                    worker.execute { start(operation) }
                    accepted = true
                }
            } finally {
                if (!accepted) operation.release()
            }
        }

        override fun stopMode(selectionId: String, epoch: String) {
            ownCaller()
            val operation = current.get() ?: return
            if (operation.selection == selectionId && operation.epoch == epoch) cancel(operation)
        }

        override fun isModeRunning(selectionId: String, epoch: String): Boolean {
            ownCaller()
            val operation = current.get() ?: return false
            return operation.started && operation.selection == selectionId && operation.epoch == epoch
        }
    }

    override fun onBind(intent: Intent): IBinder = endpoint

    override fun onUnbind(intent: Intent): Boolean {
        current.get()?.let(::cancel)
        return false
    }

    override fun onDestroy() {
        synchronized(lock) {
            destroyed = true
            current.getAndSet(null)?.release()
            worker.execute { stopRunning() }
            worker.shutdown()
        }
        super.onDestroy()
    }

    private fun ownCaller() {
        if (Binder.getCallingUid() != Process.myUid()) throw SecurityException()
    }

    private fun cancel(operation: Operation) {
        synchronized(lock) {
            if (!current.compareAndSet(operation, null)) return
            operation.release()
            if (!destroyed) worker.execute { if (running === operation) stopRunning() }
        }
    }

    private fun start(operation: Operation) {
        if (!operation.isCurrent()) return
        stopRunning()
        val config = try {
            operation.source.use { ConfigPipe.read(it, operation.length, operation::isCurrent) }
        } catch (error: Exception) {
            Log.w("ProxyRuntime", "Core pipe rejected (" + error.javaClass.simpleName + ")")
            fail(operation, "CONFIG_TRANSFER_FAILED")
            return
        }
        val (port, fingerprint) = try {
            inspectBinding(config.second)
        } catch (error: Exception) {
            Log.w("ProxyRuntime", "Core inbound rejected (" + error.javaClass.simpleName + ")")
            fail(operation, "CONFIG_TRANSFER_FAILED")
            return
        }
        if (!operation.isCurrent()) return
        try {
            geo.prepare(config.second)
            if (!operation.isCurrent()) return
            running = operation
            controller.startLoop(config.first, 0)
            if (!controller.isRunning) throw RuntimeFailure("CORE_FAILED")
            if (operation.isCurrent()) {
                operation.started = true
                operation.callback.onStarted(operation.selection, operation.epoch, port, fingerprint)
            }
        } catch (error: Exception) {
            val code = if (error.message?.contains("address already in use", ignoreCase = true) == true) {
                "PORT_BUSY"
            } else {
                "CORE_FAILED"
            }
            fail(operation, code)
        } catch (_: LinkageError) {
            fail(operation, "CORE_FAILED")
        } finally {
            if (!operation.isCurrent() || !operation.started) stopRunning()
        }
    }

    private fun inspectBinding(config: JsonObject): Pair<Int, ByteArray> {
        val log = config.getAsJsonObject("log")
        require(listOf("loglevel", "access", "error").all { log.get(it).asString == "none" })
        val inbounds = config.getAsJsonArray("inbounds")
        require(inbounds.size() == 1)
        val inbound = inbounds.get(0).asJsonObject
        val port = inbound.get("port").asInt
        require(port in 1..65535 && inbound.get("listen").asString == "127.0.0.1" && inbound.get("protocol").asString == "socks")
        val options = inbound.getAsJsonObject("settings")
        require(options.get("auth").asString == "password" && !options.get("udp").asBoolean)
        val accounts = options.getAsJsonArray("accounts")
        require(accounts.size() == 1 && accounts.get(0).asJsonObject.get("user").asString.isNotEmpty())
        require(accounts.get(0).asJsonObject.get("pass").asString.isNotEmpty())
        val security = inbound.getAsJsonObject("streamSettings")
        require(security.get("security").asString == "tls" && security.get("network").asString in setOf("tcp", "raw"))
        val certs = security.getAsJsonObject("tlsSettings").getAsJsonArray("certificates")
        require(certs.size() == 1)
        val cert = certs.get(0).asJsonObject.getAsJsonArray("certificate")
        val pem = cert.joinToString("\n") { it.asString }
        return port to ModeTls.certificateFingerprint(pem)
    }

    private fun stopRunning() {
        val operation = running ?: return
        running = null
        operation.started = false
        try {
            controller.stopLoop()
        } catch (_: Exception) {
            Process.killProcess(Process.myPid())
        } catch (_: LinkageError) {
            // Initialization failed before a controller was created.
        }
    }

    private fun fail(operation: Operation, code: String) {
        if (current.compareAndSet(operation, null)) {
            runCatching { operation.callback.onFailed(operation.selection, operation.epoch, code) }
        }
        operation.release()
    }
}
