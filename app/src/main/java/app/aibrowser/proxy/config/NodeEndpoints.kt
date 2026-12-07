package app.aibrowser.proxy.config

import app.aibrowser.proxy.config.upstream.enums.EConfigType
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.net.IDN
import java.net.URI

data class NodeEndpoint(val address: String, val transport: String?) {
    override fun toString() = "NodeEndpoint"
}

internal object NodeEndpoints {
    private val transports = mapOf("raw" to "TCP", "tcp" to "TCP", "ws" to "WebSocket",
        "grpc" to "gRPC", "xhttp" to "XHTTP", "splithttp" to "XHTTP", "kcp" to "mKCP",
        "httpupgrade" to "HTTPUpgrade", "hysteria" to "Hysteria", "http" to "HTTP/2")

    fun read(original: String): List<NodeEndpoint> {
        val text = original.removePrefix("\uFEFF").trim()
        val source = when {
            text.startsWith("{") -> ConfigJson.read(text).asJsonObject
            V2rayNBatch.kind(text) in setOf(EConfigType.POLICYGROUP, EConfigType.PROXYCHAIN) -> V2rayNBatch.source(text)
            else -> {
                val p = ConfigImporter.profile(text)
                return listOfNotNull(endpoint(p.server, p.serverPort, p.network, p.security))
            }
        }
        return buildSet {
            for (out in source.objects("outbounds")) {
                val protocol = out.string("protocol") ?: continue
                if (protocol !in OutboundGraph.proxyProtocols) continue
                val settings = out.get("settings")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: continue
                val stream = out.get("streamSettings")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
                val network = stream?.string("network")
                val security = stream?.string("security")
                if (protocol == "wireguard") {
                    for (peer in settings.objects("peers")) {
                        val raw = peer.string("endpoint") ?: continue
                        val uri = runCatching { URI("udp://$raw") }.getOrNull() ?: continue
                        if (uri.rawAuthority != raw || uri.rawUserInfo != null) continue
                        endpoint(uri.host, uri.port.toString(), network, security)?.let(::add)
                    }
                } else {
                    val peers = sequenceOf(settings) + settings.objects("vnext") + settings.objects("servers")
                    for (peer in peers) {
                        val port = peer.get("port")?.takeIf(JsonElement::isJsonPrimitive)?.asString
                        endpoint(peer.string("address"), port, network, security)?.let(::add)
                    }
                }
            }
        }.toList()
    }

    private fun JsonObject.objects(key: String): Sequence<JsonObject> =
        get(key)?.takeIf(JsonElement::isJsonArray)?.asJsonArray?.asSequence()
            ?.filter(JsonElement::isJsonObject)?.map(JsonElement::getAsJsonObject) ?: emptySequence()

    private fun endpoint(raw: String?, portText: String?, network: String?, security: String?): NodeEndpoint? {
        val host = raw?.removeSurrounding("[", "]") ?: return null
        val port = portText?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        if (host.isBlank() || host.length > 253 || host.any { it.isWhitespace() || it.isISOControl() ||
                Character.getType(it) == Character.FORMAT.toInt() }) return null
        val address = if (':' in host) {
            if (!OutboundGraph.literalIp(host)) return null
            "[$host]:$port"
        } else {
            if (runCatching { IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES) }.isFailure) return null
            "$host:$port"
        }
        val encryption = when (security?.lowercase()) { "tls" -> "TLS"; "reality" -> "REALITY"; else -> null }
        val transport = listOfNotNull(transports[network?.lowercase()], encryption).joinToString(" · ")
        return NodeEndpoint(address, transport.ifEmpty { null })
    }
}
