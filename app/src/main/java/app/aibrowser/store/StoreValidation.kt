package app.aibrowser.store

import java.net.IDN
import java.net.URI
import java.net.URISyntaxException

class StoreException(val code: String) : IllegalStateException(code)

internal fun displayName(value: String): String {
    val name = value.trim()
    if (name.codePointCount(0, name.length) !in 1..80) {
        throw StoreException("INVALID_INPUT")
    }
    return name
}

internal fun webUrl(value: String): String {
    if (value.any(Char::isISOControl)) throw StoreException("INVALID_INPUT")
    val url = value.trim()
    try {
        val uri = URI(url)
        val authority = uri.rawAuthority.orEmpty()
        if (
            (!uri.scheme.equals("http", ignoreCase = true) &&
                !uri.scheme.equals("https", ignoreCase = true)) ||
            authority.isEmpty() ||
            '@' in authority
        ) {
            throw StoreException("INVALID_INPUT")
        }
        val server = if (uri.host != null) uri else {
            val host = authority.substringBeforeLast(':', authority)
            if (host.none { it.code > 0x7f }) throw StoreException("INVALID_INPUT")
            val asciiHost = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)
            val port = authority.removePrefix(host)
            URI("https://$asciiHost$port")
        }
        if (server.host.isNullOrEmpty() || (server.port != -1 && server.port !in 1..65535)) {
            throw StoreException("INVALID_INPUT")
        }
    } catch (_: URISyntaxException) {
        throw StoreException("INVALID_INPUT")
    } catch (_: IllegalArgumentException) {
        throw StoreException("INVALID_INPUT")
    }
    return url
}
