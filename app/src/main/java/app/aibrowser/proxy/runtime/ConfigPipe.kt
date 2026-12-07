package app.aibrowser.proxy.runtime

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import app.aibrowser.proxy.config.ConfigJson
import com.google.gson.JsonObject
import java.io.IOException
import java.nio.ByteBuffer

internal const val MAX_MODE_CONFIG_BYTES = 16 * 1024 * 1024
private const val CONFIG_CHUNK = 16 * 1024

internal class RuntimeFailure(val code: String) : IOException(code)

internal object ConfigPipe {
    fun read(source: ParcelFileDescriptor, length: Int, active: () -> Boolean): Pair<String, JsonObject> {
        if (length !in 1..MAX_MODE_CONFIG_BYTES) throw RuntimeFailure("CONFIG_TRANSFER_FAILED")
        val bytes = ByteArray(length)
        val poll = StructPollfd().apply {
            fd = source.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        try {
            var offset = 0
            while (offset < length) {
                wait(poll, active)
                val count = Os.read(poll.fd, bytes, offset, minOf(CONFIG_CHUNK, length - offset))
                if (count == 0) throw RuntimeFailure("CONFIG_TRANSFER_FAILED")
                offset += count
            }
            wait(poll, active)
            if (Os.read(poll.fd, ByteArray(1), 0, 1) != 0) {
                throw RuntimeFailure("CONFIG_TRANSFER_FAILED")
            }
            source.checkError()
            val json = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            val parsed = ConfigJson.read(json).asJsonObject
            checkActive(active)
            return json to parsed
        } finally {
            bytes.fill(0)
        }
    }

    fun write(destination: ParcelFileDescriptor, bytes: ByteArray, active: () -> Boolean) {
        val poll = StructPollfd().apply {
            fd = destination.fileDescriptor
            events = OsConstants.POLLOUT.toShort()
        }
        // With a single writer, readiness is enough for a write of at most PIPE_BUF bytes.
        // Linux guarantees PIPE_BUF >= 4096. A failed reader closes the pipe and wakes poll.
        var offset = 0
        while (offset < bytes.size) {
            wait(poll, active)
            val count = Os.write(poll.fd, bytes, offset, minOf(4096, bytes.size - offset))
            if (count <= 0) throw RuntimeFailure("CONFIG_TRANSFER_FAILED")
            offset += count
        }
    }

    private fun wait(poll: StructPollfd, active: () -> Boolean) {
        while (true) {
            checkActive(active)
            try {
                if (Os.poll(arrayOf(poll), 250) > 0) return
            } catch (error: ErrnoException) {
                if (error.errno != OsConstants.EINTR) throw error
            }
        }
    }

    private fun checkActive(active: () -> Boolean) {
        if (!active()) throw RuntimeFailure("CONFIG_TRANSFER_FAILED")
    }
}
