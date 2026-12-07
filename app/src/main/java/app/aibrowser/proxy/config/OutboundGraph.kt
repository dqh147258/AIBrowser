package app.aibrowser.proxy.config

import com.google.gson.*
import java.net.IDN
import java.net.URI

/** Proves the selected peer and each socket dialer before handing any custom outbound to FULL. */
internal class OutboundGraph(source: JsonObject) {
    private val entries = source.getAsJsonArray("outbounds")?.map { it.asJsonObject } ?: reject("$.outbounds")
    private val byTag = mutableMapOf<String, Int>()
    val peerNames = mutableSetOf<String>()
    val needsBootstrap get() = peerNames.isNotEmpty()

    init {
        if (entries.isEmpty() || entries.size > 10_000) reject("$.outbounds")
        entries.forEachIndexed { i, o ->
            o.string("tag")?.takeIf { it.isNotEmpty() }?.let { if (byTag.put(it, i) != null) reject("$.outbounds[$i].tag") }
        }
    }

    fun containsTag(tag: String) = byTag.containsKey(tag)
    fun candidates() = entries.mapIndexedNotNull { i, o ->
        if (o.string("protocol") in proxyProtocols) i to o.string("tag") else null
    }

    fun prove(root: Int): JsonArray {
        peerNames.clear()
        val seen = mutableSetOf<Int>()
        val result = JsonArray()
        var i: Int? = root
        while (i != null) {
            val index = i
            val path = "$.outbounds[$index]"
            if (!seen.add(index) || seen.size > 32) reject("$path.streamSettings.sockopt.dialerProxy")
            val node = entries[index]
            node.only(setOf("tag", "protocol", "settings", "streamSettings", "mux", "targetStrategy"), path)
            if (!node.string("targetStrategy").orEmpty().equals("AsIs", true) && node.has("targetStrategy")) reject("$path.targetStrategy")
            node.getAsJsonObject("mux")?.only(setOf("enabled", "concurrency", "xudpConcurrency", "xudpProxyUDP443"), "$path.mux")
            val protocol = node.string("protocol")
            val settings = node.getAsJsonObject("settings") ?: JsonObject()
            when {
                protocol == "freedom" && index != root -> settings.only(emptySet(), "$path.settings")
                protocol == "wireguard" -> wireguard(settings, "$path.settings")
                protocol in proxyProtocols -> fixedPeer(settings, "$path.settings")
                else -> reject("$path.protocol")
            }
            val stream = node.getAsJsonObject("streamSettings")
            if (stream != null) verifyStream(stream, "$path.streamSettings")
            val socket = stream?.getAsJsonObject("sockopt")
            val next = socket?.string("dialerProxy")
            i = if (next != null) byTag[next] ?: reject("$path.streamSettings.sockopt.dialerProxy") else null
            val retained = if (protocol == "wireguard") node.deepCopy().apply {
                getAsJsonObject("settings").addProperty("noKernelTun", true)
            } else node
            result.add(retained)
        }
        return result
    }

    private fun fixedPeer(s: JsonObject, path: String) {
        val fields = setOf("address", "port", "id", "user", "pass", "method", "security", "encryption", "flow",
            "email", "level", "password", "version", "headers", "seed", "alterId", "users", "vnext", "servers")
        s.only(fields, path)
        val keys = listOf("address", "vnext", "servers").filter(s::has)
        if (keys.size != 1) reject("$path.address")
        val key = keys.single()
        val peer = if (key == "address") s else {
            s.getAsJsonArray(key).singleOrNull()?.asJsonObject ?: reject("$path.$key")
        }
        peer.only(fields - setOf("vnext", "servers"), path)
        checkHost(peer.string("address"), "$path.address")
        if (peer.get("port")?.asString?.toIntOrNull() !in 1..65535) reject("$path.port")
        peer.getAsJsonArray("users")?.forEach {
            it.asJsonObject.only(setOf("id", "user", "pass", "security", "encryption", "level", "email", "flow", "seed", "alterId"), "$path.users[*]")
        }
    }

    private fun wireguard(s: JsonObject, path: String) {
        s.only(setOf("secretKey", "address", "peers", "mtu", "reserved", "remoteDNS", "noKernelTun"), path)
        val peers = s.getAsJsonArray("peers") ?: reject("$path.peers")
        if (peers.size() != 1) reject("$path.peers")
        val p = peers[0].asJsonObject
        p.only(setOf("endpoint","publicKey","preSharedKey","allowedIPs","keepAlive"), "$path.peers[0]")
        val endpoint = p.string("endpoint") ?: reject("$path.peers[0].endpoint")
        val uri = URI("udp://$endpoint")
        if (uri.port !in 1..65535 || !uri.rawPath.isNullOrEmpty() || uri.userInfo != null) reject("$path.peers[0].endpoint")
        checkHost(uri.host?.removeSurrounding("[", "]"), "$path.peers[0].endpoint")
        s.getAsJsonArray("remoteDNS")?.forEach { if (!literalIp(it.asString)) reject("$path.remoteDNS") }
    }

    private fun checkHost(address: String?, path: String) {
        if (address.isNullOrBlank() || address.length > 253) reject(path)
        if (literalIp(address)) return
        if (address.contains(':') || address.endsWith(".local", true) ||
            runCatching { IDN.toASCII(address, IDN.USE_STD3_ASCII_RULES) }.isFailure) reject(path)
        peerNames.add(address)
    }

    private fun verifyStream(s: JsonObject, path: String) {
        s.only(setOf("network","security","rawSettings","tcpSettings","kcpSettings","grpcSettings","wsSettings",
            "xhttpSettings","httpupgradeSettings","tlsSettings","realitySettings","hysteriaSettings","sockopt","finalmask"), path)
        val network = s.string("network") ?: "tcp"
        if (network !in setOf("tcp","raw","kcp","grpc","ws","xhttp","httpupgrade","hysteria")) reject("$path.network")
        if (s.string("security").orEmpty() !in setOf("", "none", "tls", "reality")) reject("$path.security")
        s.getAsJsonObject("sockopt")?.only(setOf("dialerProxy","domainStrategy","tcpFastOpen","tcpNoDelay",
            "tcpKeepAliveIdle","tcpKeepAliveInterval","tcpCongestion","happyEyeballs","tcpMaxSeg","tcpUserTimeout"), "$path.sockopt")
        val tlsFields = setOf("allowInsecure","serverName","fingerprint","alpn","disableSystemRoot","minVersion","maxVersion",
            "verifyPeerCertByName","pinnedPeerCertSha256","curvePreferences","cipherSuites","enableSessionResumption","echConfigList",
            "publicKey","password","shortId","spiderX","mldsa65Verify","certificates")
        for (key in listOf("tlsSettings","realitySettings")) {
            val tls = s.getAsJsonObject(key) ?: continue
            tls.only(tlsFields,"$path.$key")
            tls.string("echConfigList")?.takeIf { it.isNotEmpty() }?.let {
                if (runCatching { java.util.Base64.getDecoder().decode(it) }.isFailure) reject("$path.$key.echConfigList")
            }
            tls.getAsJsonArray("certificates")?.forEach { cert ->
                cert.asJsonObject.only(setOf("certificate","key","usage","oneTimeLoading","buildChain"), "$path.$key.certificates[*]")
            }
        }
        for (key in listOf("rawSettings","tcpSettings")) {
            s.getAsJsonObject(key)?.only(setOf("header","acceptProxyProtocol"), "$path.$key")
        }
        s.getAsJsonObject("wsSettings")?.only(setOf("host","path","headers","maxEarlyData","acceptProxyProtocol","heartbeatPeriod"), "$path.wsSettings")
        s.getAsJsonObject("grpcSettings")?.only(setOf("authority","serviceName","multiMode","idle_timeout","health_check_timeout","permit_without_stream","initial_windows_size","user_agent"), "$path.grpcSettings")
        s.getAsJsonObject("kcpSettings")?.only(setOf("mtu","tti","uplinkCapacity","downlinkCapacity","congestion","readBufferSize","writeBufferSize","header","seed"), "$path.kcpSettings")
        s.getAsJsonObject("httpupgradeSettings")?.only(setOf("host","path","headers","acceptProxyProtocol"), "$path.httpupgradeSettings")
        s.getAsJsonObject("hysteriaSettings")?.only(setOf("version","auth"), "$path.hysteriaSettings")
        val xhttpFields = setOf("host","path","mode","headers","xPaddingBytes","noGRPCHeader","noSSEHeader",
            "scMaxEachPostBytes","scMinPostsIntervalMs","scMaxBufferedPosts","scStreamUpServerSecs","xmux")
        s.getAsJsonObject("xhttpSettings")?.let { c ->
            c.only(xhttpFields + "extra","$path.xhttpSettings")
            c.getAsJsonObject("extra")?.only(xhttpFields,"$path.xhttpSettings.extra")
        }
        s.getAsJsonObject("finalmask")?.let { masks ->
            masks.only(setOf("tcp","udp","quicParams"), "$path.finalmask")
            masks.getAsJsonObject("quicParams")?.only(setOf("congestion","brutalUp","brutalDown","udpHop"), "$path.finalmask.quicParams")
            for (k in listOf("tcp","udp")) masks.getAsJsonArray(k)?.forEach { mask ->
                val m = mask.asJsonObject
                m.only(setOf("type","settings"), "$path.finalmask.$k")
                if (m.string("type") !in setOf("mkcp-legacy","salamander","fragment","noise")) reject("$path.finalmask.$k[*].type")
                m.getAsJsonObject("settings")?.only(setOf("value","password","header","packets","length","delay","maxSplit","noise"), "$path.finalmask.$k[*].settings")
            }
        }
    }

    companion object {
        val proxyProtocols = setOf("vmess", "vless", "socks", "http", "trojan", "shadowsocks", "wireguard", "hysteria")
        fun literalIp(value: String): Boolean {
            if (':' in value) return value.matches(Regex("[0-9a-fA-F:.]+")) && runCatching { URI("http://[$value]").host != null }.getOrDefault(false)
            val parts = value.split('.')
            return parts.size == 4 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) && it.toIntOrNull() in 0..255 }
        }
    }
}
