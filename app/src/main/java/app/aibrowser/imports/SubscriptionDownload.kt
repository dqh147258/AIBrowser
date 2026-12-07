package app.aibrowser.imports

import app.aibrowser.proxy.config.ConfigImporter
import app.aibrowser.proxy.config.ConfigRepository
import app.aibrowser.proxy.config.ParsedImport
import app.aibrowser.proxy.runtime.ProxyCoordinator
import app.aibrowser.store.LibraryStore
import app.aibrowser.model.ModeState
import app.aibrowser.model.SubscriptionRefreshResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.hc.core5.http.config.Http1Config
import org.apache.hc.core5.http.impl.io.DefaultBHttpClientConnection
import org.apache.hc.core5.http.message.BasicClassicHttpRequest
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

internal class ImportFailure(val code: String) : IOException(code)

internal class SubscriptionDownload(
    private val store: LibraryStore,
    private val configs: ConfigRepository,
    private val proxy: ProxyCoordinator,
) {
    private data class Reply(val location: String? = null, val parsed: ParsedImport? = null)

    suspend fun refresh(
        id: String,
        confirmHost: suspend (host: String, direct: Boolean) -> Boolean,
    ): SubscriptionRefreshResult {
        val source = store.beginSubscriptionRefresh(id)
        var uri = validate(URI(source.url))
        val direct = proxy.defaultNodeId.value == null && store.readSettings().selectedNodeId == null
        if (direct && !confirmHost(uri.rawAuthority, true)) throw ImportFailure("CANCELLED")
        repeat(6) { redirect ->
            val host = uri.host.removePrefix("[").removeSuffix("]")
            val port = port(uri)
            val reply = withContext(Dispatchers.IO) {
                ensureActive()
                if (direct) {
                    // A new global selection during confirmation cancels bootstrap instead of changing transports.
                    if (proxy.defaultNodeId.value != null || store.readSettings().selectedNodeId != null)
                        throw ImportFailure("ROUTE_CHANGED")
                    Socket(Proxy.NO_PROXY).use { socket ->
                        socket.connect(InetSocketAddress(host, port), 10_000)
                        request(uri, socket)
                    }
                } else {
                    val state = proxy.state.value
                    val defaultId = proxy.defaultNodeId.value
                    if (defaultId == null || state.targetNodeId != defaultId || state.full !is ModeState.Ready) {
                        throw ImportFailure("FULL_UNAVAILABLE")
                    }
                    try {
                        proxy.withFullTunnel(host, port) { request(uri, it) }
                    } catch (error: IOException) {
                        if (error.message == "FULL_UNAVAILABLE") throw ImportFailure("FULL_UNAVAILABLE")
                        throw error
                    }
                }
            }
            reply.parsed?.let { parsed ->
                return withContext(NonCancellable) {
                    val result = configs.commitRefresh(id, source.rev, parsed)
                    result.changedNodeId?.let { proxy.reloadChangedNode(it) }
                    result
                }
            }
            if (redirect == 5) throw ImportFailure("TOO_MANY_REDIRECTS")
            val next = validate(uri.resolve(reply.location ?: throw ImportFailure("INVALID_REDIRECT")))
            if (uri.scheme.equals("https", true) && !next.scheme.equals("https", true))
                throw ImportFailure("INSECURE_REDIRECT")
            if (!sameOrigin(uri, next) && !confirmHost(next.rawAuthority, direct))
                throw ImportFailure("CANCELLED")
            uri = next
        }
        throw ImportFailure("TOO_MANY_REDIRECTS")
    }

    private fun validate(uri: URI): URI {
        if (uri.host.isNullOrEmpty() || uri.rawUserInfo != null ||
            uri.scheme?.lowercase() !in setOf("https", "http") || uri.port !in -1..65535 || uri.port == 0)
            throw ImportFailure("INVALID_URL")
        return uri
    }

    private fun port(uri: URI) = if (uri.port > 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80

    private fun sameOrigin(a: URI, b: URI) = a.scheme.equals(b.scheme, true) &&
        a.host.equals(b.host, true) && port(a) == port(b)

    private fun request(uri: URI, raw: Socket): Reply {
        raw.soTimeout = 15_000
        val socket = if (uri.scheme.equals("https", true)) {
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, uri.host.trim('[', ']'), port(uri), true) as SSLSocket
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.startHandshake()
            tls
        } else raw
        val limits = Http1Config.custom().setMaxLineLength(8192).setMaxHeaderCount(64).build()
        DefaultBHttpClientConnection(limits).use { connection ->
            connection.bind(socket)
            val path = uri.rawPath.orEmpty().ifEmpty { "/" } +
                (uri.rawQuery?.let { "?" + it } ?: "")
            val request = BasicClassicHttpRequest("GET", path)
            request.setHeader("Host", uri.rawAuthority)
            request.setHeader("Accept-Encoding", "identity")
            request.setHeader("Connection", "close")
            request.setHeader("User-Agent", "AIBrowser/0.1")
            connection.sendRequestHeader(request)
            connection.flush()
            val response = connection.receiveResponseHeader()
            response.use {
                if (response.code in setOf(301, 302, 303, 307, 308)) {
                    return Reply(location = response.getFirstHeader("Location")?.value ?: throw ImportFailure("INVALID_REDIRECT"))
                }
                if (response.code !in 200..299) throw ImportFailure("HTTP_" + response.code)
                connection.receiveResponseEntity(response)
                val entity = response.entity ?: throw ImportFailure("EMPTY_RESPONSE")
                if (entity.contentLength > 8L * 1024 * 1024) throw ImportFailure("IMPORT_LIMIT")
                return Reply(parsed = entity.content.use { ConfigImporter.parse(it) })
            }
        }
    }
}
