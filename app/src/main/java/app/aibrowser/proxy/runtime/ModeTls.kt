package app.aibrowser.proxy.runtime

import android.util.Base64
import app.aibrowser.proxy.config.ModeBinding
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal const val HANDSHAKE_MS = 10_000
internal val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

internal class ModeTls private constructor(
    val binding: ModeBinding,
    val publicKeyFingerprint: ByteArray,
) {
    companion object {
        private val random = SecureRandom()
        private val signatureAlgorithm = der(0x30, byteArrayOf(0x06, 0x08, 0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x04, 0x03, 0x02))
        private val name = der(0x30, der(0x31, der(
            0x30,
            byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03),
            der(0x0c, "AIBrowser loopback".toByteArray()),
        )))

        fun create(port: Int): ModeTls {
            val keys = KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"), random)
            }.generateKeyPair()
            val now = System.currentTimeMillis()
            val serial = BigInteger(127, random).setBit(126).toByteArray()
            val validity = der(0x30, time(now - 60_000), time(now + 7L * 24 * 60 * 60 * 1000))
            val tbs = der(0x30, der(0x02, serial), signatureAlgorithm, name, validity, name, keys.public.encoded)
            val signature = Signature.getInstance("SHA256withECDSA").apply {
                initSign(keys.private, random)
                update(tbs)
            }.sign()
            val cert = der(0x30, tbs, signatureAlgorithm, der(0x03, byteArrayOf(0), signature))
            val binding = ModeBinding(
                port = port,
                user = token(18),
                secret = token(32),
                certificatePem = pem("CERTIFICATE", cert),
                privateKeyPem = pem("PRIVATE KEY", keys.private.encoded),
            )
            return ModeTls(binding, sha256(keys.public.encoded))
        }

        fun certificateFingerprint(pem: String): ByteArray {
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(pem.toByteArray(Charsets.US_ASCII)))
            return sha256(cert.publicKey.encoded)
        }

        private fun token(bytes: Int): String = Base64.encodeToString(
            ByteArray(bytes).also(random::nextBytes),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
        )

        private fun pem(kind: String, bytes: ByteArray): String =
            "-----BEGIN $kind-----\n" + Base64.encodeToString(bytes, Base64.NO_WRAP)
                .chunked(64).joinToString("\n") + "\n-----END $kind-----"

        private fun time(millis: Long): ByteArray {
            val format = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val date = format.format(Date(millis))
            val year = date.take(4).toInt()
            return if (year in 1950..2049) der(0x17, date.substring(2).toByteArray())
            else der(0x18, date.toByteArray())
        }

        private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val length = parts.sumOf { it.size }
            val size = when {
                length < 128 -> byteArrayOf(length.toByte())
                length < 256 -> byteArrayOf(0x81.toByte(), length.toByte())
                else -> byteArrayOf(0x82.toByte(), (length shr 8).toByte(), length.toByte())
            }
            val result = ByteArray(1 + size.size + length)
            result[0] = tag.toByte()
            size.copyInto(result, 1)
            var offset = 1 + size.size
            for (part in parts) {
                part.copyInto(result, offset)
                offset += part.size
            }
            return result
        }
    }
}

private fun sha256(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)

internal class ModeEndpoint(
    val port: Int,
    private val user: String,
    private val secret: String,
    private val fingerprint: ByteArray,
) {
    private val tls: SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf<TrustManager>(object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException()
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException()
                if (!MessageDigest.isEqual(fingerprint, sha256(leaf.publicKey.encoded))) {
                    throw CertificateException()
                }
                leaf.checkValidity()
            }
        }), null)
    }

    fun authenticate(raw: Socket, active: () -> Boolean): SSLSocket {
        if (!active()) throw RuntimeFailure("STALE_LEASE")
        raw.connect(InetSocketAddress(LOOPBACK, port), HANDSHAKE_MS)
        raw.soTimeout = HANDSHAKE_MS
        val socket = tls.socketFactory.createSocket(raw, "127.0.0.1", port, true) as SSLSocket
        socket.enabledProtocols = socket.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        try {
            socket.startHandshake()
            // A session resumed by this endpoint is bound to the same private SSLContext.
            val peer = socket.session.peerCertificates.firstOrNull() ?: throw CertificateException()
            if (!MessageDigest.isEqual(fingerprint, sha256(peer.publicKey.encoded))) {
                throw CertificateException()
            }
            if (!active()) throw RuntimeFailure("STALE_LEASE")
            Socks5.authenticate(socket.getInputStream(), socket.getOutputStream(), user, secret, active)
            return socket
        } catch (error: Exception) {
            runCatching { socket.close() }
            throw error
        }
    }
}
