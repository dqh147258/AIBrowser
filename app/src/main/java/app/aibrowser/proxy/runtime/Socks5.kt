package app.aibrowser.proxy.runtime

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

internal object Socks5 {
    val success = byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0)

    class ProtocolFailure(val status: Int) : Exception()

    fun accept(input: InputStream, output: OutputStream): ByteArray {
        val header = input.takeBytes(2)
        if (header[0].toInt() != 5 || header[1].toInt() == 0) throw EOFException()
        val methods = input.takeBytes(header[1].toInt() and 0xff)
        if (0.toByte() !in methods) {
            output.write(byteArrayOf(5, 0xff.toByte()))
            throw EOFException()
        }
        output.write(byteArrayOf(5, 0))
        val request = input.takeBytes(4)
        if (request[0].toInt() != 5 || request[2].toInt() != 0) throw ProtocolFailure(1)
        if (request[1].toInt() != 1) throw ProtocolFailure(7)
        return request + address(input, request[3]) + input.takeBytes(2)
    }

    fun authenticate(
        input: InputStream,
        output: OutputStream,
        user: String,
        secret: String,
        active: () -> Boolean,
    ) {
        if (!active()) throw RuntimeFailure("STALE_LEASE")
        output.write(byteArrayOf(5, 1, 2))
        if (!input.takeBytes(2).contentEquals(byteArrayOf(5, 2))) throw ProtocolFailure(1)
        if (!active()) throw RuntimeFailure("STALE_LEASE")
        val username = user.toByteArray(Charsets.US_ASCII)
        val password = secret.toByteArray(Charsets.US_ASCII)
        val frame = byteArrayOf(1, username.size.toByte()) + username + byteArrayOf(password.size.toByte()) + password
        try {
            output.write(frame)
        } finally {
            frame.fill(0)
            username.fill(0)
            password.fill(0)
        }
        if (!input.takeBytes(2).contentEquals(byteArrayOf(1, 0))) throw ProtocolFailure(1)
    }

    fun connect(input: InputStream, output: OutputStream, request: ByteArray): ByteArray {
        output.write(request)
        val reply = input.takeBytes(4)
        if (reply[0].toInt() != 5 || reply[2].toInt() != 0) throw ProtocolFailure(1)
        return reply + address(input, reply[3]) + input.takeBytes(2)
    }

    fun failed(status: Int): ByteArray = success.copyOf().apply { this[1] = status.toByte() }

    fun domainRequest(host: String, port: Int): ByteArray {
        require(port in 1..65535 && host.all { it.code in 33..126 })
        val bytes = host.toByteArray(Charsets.US_ASCII)
        require(bytes.size in 1..255)
        return byteArrayOf(5, 1, 0, 3, bytes.size.toByte()) + bytes + byteArrayOf((port shr 8).toByte(), port.toByte())
    }

    private fun address(input: InputStream, type: Byte): ByteArray = when (type.toInt()) {
        1 -> input.takeBytes(4)
        4 -> input.takeBytes(16)
        3 -> {
            val length = input.read()
            if (length <= 0) throw ProtocolFailure(8)
            byteArrayOf(length.toByte()) + input.takeBytes(length)
        }
        else -> throw ProtocolFailure(8)
    }

    private fun InputStream.takeBytes(size: Int): ByteArray {
        val bytes = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = read(bytes, offset, size - offset)
            if (count < 0) throw EOFException()
            offset += count
        }
        return bytes
    }
}
