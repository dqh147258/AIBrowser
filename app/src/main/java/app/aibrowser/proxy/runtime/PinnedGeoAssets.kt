package app.aibrowser.proxy.runtime

import android.content.Context
import android.content.res.AssetManager
import android.util.AtomicFile
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

internal class PinnedGeoAssets(private val context: Context) {
    private val directory = File(context.noBackupFilesDir, "geo-202612062204")
    val path: String get() = directory.absolutePath

    fun prepare(config: JsonObject) {
        val required = linkedSetOf<String>()
        config.get("routing")?.let { findDependencies(it, required) }
        config.get("dns")?.let { findDependencies(it, required) }
        if (required.isEmpty()) return

        // Pinned Xray stats datasets before opening them. Android's AAsset
        // fallback inside the native reader cannot provide that filesystem stat.
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw RuntimeFailure("CORE_FAILED")
        }
        val lock = File(directory, ".install").toPath()
        synchronized(processInstallLock) {
            FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                channel.lock().use {
                    for (name in required) verifyOrInstall(name)
                }
            }
        }
    }

    private fun findDependencies(value: JsonElement, required: MutableSet<String>) {
        when {
            value.isJsonObject -> value.asJsonObject.entrySet().forEach { findDependencies(it.value, required) }
            value.isJsonArray -> value.asJsonArray.forEach { findDependencies(it, required) }
            value.isJsonPrimitive && value.asJsonPrimitive.isString -> {
                val parts = value.asString.split(':', limit = 3)
                when (parts.first().lowercase()) {
                    "geoip" -> required.add("geoip.dat")
                    "geosite" -> required.add("geosite.dat")
                    "ext", "ext-ip", "ext-domain" -> parts.getOrNull(1)?.takeIf(hashes::containsKey)?.let(required::add)
                }
            }
        }
    }

    private fun verifyOrInstall(name: String) {
        val file = File(directory, name)
        val expected = hashes.getValue(name)
        if (file.isFile && file.inputStream().use(::digest) == expected) return
        val atomic = AtomicFile(file)
        val writer = atomic.startWrite()
        try {
            val actual = context.assets.open(name, AssetManager.ACCESS_STREAMING).use { input ->
                digest(input, writer)
            }
            if (actual != expected) throw RuntimeFailure("CORE_FAILED")
        } catch (error: Exception) {
            atomic.failWrite(writer)
            throw error
        }
        atomic.finishWrite(writer)
        if (!file.isFile || file.inputStream().use(::digest) != expected) {
            throw RuntimeFailure("CORE_FAILED")
        }
    }

    private fun digest(input: InputStream, copy: OutputStream? = null): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
            copy?.write(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        val processInstallLock = Any()
        val hashes = mapOf(
            "geoip.dat" to "00e3003d790c8e28cc5a177d296226dc0f630c296382abd00e6222064ecdc5a0",
            "geosite.dat" to "74b9bfa22098c8a248e20870cf7f2a720d30e6fb778a93a9dfeb57ddd2b2c450",
        )
    }
}
