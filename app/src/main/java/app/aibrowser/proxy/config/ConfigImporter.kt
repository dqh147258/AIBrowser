package app.aibrowser.proxy.config

import app.aibrowser.model.ImportIssue
import app.aibrowser.model.NodeDraft
import app.aibrowser.proxy.config.upstream.AppConfig
import app.aibrowser.proxy.config.upstream.dto.entities.ProfileItem
import app.aibrowser.proxy.config.upstream.enums.EConfigType
import app.aibrowser.proxy.config.upstream.fmt.*
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.nio.ByteBuffer
import java.util.Base64

class ImportedNode(val label: String, val upstreamType: Int, val original: String, val semantic: String) {
    fun draft() = NodeDraft(label, upstreamType, original.toByteArray(), semantic.toByteArray())
}

class ParsedImport(val nodes: List<ImportedNode>, val issues: List<ImportIssue>, val subscriptionUrls: List<String>, val singletonDocument: Boolean = false) {
    val subscriptionUrl get() = subscriptionUrls.firstOrNull()
}

object ConfigImporter {
    const val MAX_BYTES = 8 * 1024 * 1024
    const val MAX_RECORDS = 10_000

    fun parse(input: InputStream): ParsedImport = bounded {
        val data = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, MAX_BYTES - data.size() + 1))
            if (count == -1) break
            if (count == 0) error("INVALID_INPUT")
            if (data.size() + count > MAX_BYTES) throw ConfigLimit()
            data.write(buffer, 0, count)
        }
        parse(decodeUtf8(data.toByteArray()))
    }

    fun parse(text: String): ParsedImport = bounded {
        if (text.length > MAX_BYTES || text.toByteArray().size > MAX_BYTES) throw ConfigLimit()
        val stripped = text.removePrefix("\uFEFF").trim()
        require(stripped.isNotEmpty())
        val batch = if (stripped.first() !in "{[" && ':' !in stripped) {
            val compact = stripped.filterNot(Char::isWhitespace).replace('-', '+').replace('_', '/')
            try {
                val decoded = Base64.getDecoder().decode(compact)
                if (decoded.size > MAX_BYTES) throw ConfigLimit()
                decodeUtf8(decoded).removePrefix("\uFEFF").trim().takeIf {
                    it.contains("://") || it.startsWith('{') || it.startsWith('[')
                } ?: stripped
            } catch (_: IllegalArgumentException) { stripped }
            catch (_: java.nio.charset.CharacterCodingException) { stripped }
        } else stripped
        when {
            batch.startsWith("[Interface]") -> ParsedImport(listOf(ordinary(batch)), emptyList(), emptyList())
            batch.startsWith("{") || batch.startsWith("[") -> custom(batch, if (batch == stripped) text else batch)
            else -> batch(batch)
        }
    }

    private fun batch(text: String): ParsedImport {
        val nodes = mutableListOf<ImportedNode>()
        val urls = linkedSetOf<String>()
        val issues = mutableListOf<ImportIssue>()
        var row = 0
        for (line in text.lineSequence().map(String::trim).filter(String::isNotEmpty)) {
            if (++row > MAX_RECORDS) throw ConfigLimit()
            try {
                if (line.startsWith("https://", true) || line.startsWith("http://", true)) {
                    require(validSubscriptionUrl(line))
                    urls.add(line)
                } else nodes.add(ordinary(line))
            } catch (e: Exception) {
                if (e is ConfigLimit) throw e
                issues.add(ImportIssue(row, "INVALID_INPUT"))
            }
        }
        require(row > 0)
        return ParsedImport(V2rayNBatch.bind(nodes), issues, urls.toList())
    }

    internal fun profile(text: String): ProfileItem {
        val value = when {
            text.startsWith("[Interface]") -> WireguardFmt.parseWireguardConfFile(text).apply { remarks = "WireGuard" }
            text.startsWith(AppConfig.V2RAYNFMTS, true) -> V2rayNFmt.parse(listOf(text), "").single()
            else -> when (text.substringBefore("://")) {
                "vmess" -> VmessFmt.parse(text)
                "ss" -> ShadowsocksFmt.parse(text)
                "socks", "socks4", "socks5" -> SocksFmt.parse(text)
                "trojan" -> TrojanFmt.parse(text)
                "vless" -> VlessFmt.parse(text)
                "wireguard" -> WireguardFmt.parse(text)
                "hy2", "hysteria2" -> Hysteria2Fmt.parse(text)
                else -> null
            }
        } ?: error("INVALID_INPUT")
        if (value.configType !in setOf(EConfigType.POLICYGROUP, EConfigType.PROXYCHAIN, EConfigType.CUSTOM)) {
            require(!value.server.isNullOrBlank() && value.serverPort?.toIntOrNull() in 1..65535)
        }
        return value
    }

    private fun ordinary(text: String): ImportedNode {
        val p = profile(text)
        val semantic = if (p.configType in setOf(EConfigType.POLICYGROUP, EConfigType.PROXYCHAIN, EConfigType.CUSTOM)) text
            else ConfigJson.gson.toJson(p.duplicateIdentity())
        return ImportedNode(label(p.remarks, p.configType.name), p.configType.value, text, semantic)
    }

    private fun custom(text: String, original: String): ParsedImport {
        val value = ConfigJson.read(text)
        val single = value.isJsonObject
        val items = if (single) listOf(value) else value.asJsonArray
        if (items.count() > MAX_RECORDS) throw ConfigLimit()
        require(items.any())
        val nodes = mutableListOf<ImportedNode>()
        val issues = mutableListOf<ImportIssue>()
        val originals = if (single) sequenceOf(original).iterator() else arrayItems(text).iterator()
        for ((index, item) in items.withIndex()) {
            val raw = originals.next()
            val obj = item.takeIf { it.isJsonObject }?.asJsonObject
            val out = obj?.get("outbounds")
            if (obj == null || out?.isJsonArray != true || out.asJsonArray.size() == 0) {
                issues.add(ImportIssue(if (single) null else index + 1, "INVALID_INPUT"))
            } else {
                val name = obj["remarks"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                val identity = JsonObject().apply {
                    obj.entrySet().filter { it.key != "remarks" }.forEach { (k, v) -> add(k, v) }
                }
                nodes.add(ImportedNode(label(name, "Xray JSON"), EConfigType.CUSTOM.value,
                    raw, ConfigJson.gson.toJson(ConfigJson.canonical(identity))))
            }
        }
        return ParsedImport(nodes, issues, emptyList(), singletonDocument = single && nodes.size == 1)
    }

    // Called only after strict parsing. Capture each element's exact bytes and internal whitespace.
    private fun arrayItems(text: String): Sequence<String> = sequence {
        var start = 1
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in 1 until text.length) {
            val character = text[i]
            if (quoted) {
                if (escaped) escaped = false
                else if (character == '\\') escaped = true
                else if (character == '"') quoted = false
                continue
            }
            when (character) {
                '"' -> quoted = true
                '{', '[' -> depth++
                '}' -> depth--
                ']' -> if (depth > 0) depth-- else { yield(text.substring(start,i).trim()); return@sequence }
                ',' -> if (depth == 0) { yield(text.substring(start,i).trim()); start = i + 1 }
            }
        }
    }

    internal fun validSubscriptionUrl(text: String): Boolean {
        val uri = URI(text)
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null || uri.port !in -1..65535 || uri.port == 0) return false
        if (uri.scheme.equals("https", true)) return true
        if (!uri.scheme.equals("http", true)) return false
        val host = uri.host.removeSurrounding("[", "]")
        if (host == "::1" || host == "localhost") return true
        val ip = host.split('.').map { it.toIntOrNull() ?: return false }
        if (ip.size != 4 || ip.any { it !in 0..255 }) return false
        return ip[0] in setOf(0, 10, 127) || (ip[0] == 172 && ip[1] in 16..31) ||
            (ip[0] == 192 && ip[1] == 168) || (ip[0] == 169 && ip[1] == 254)
    }

    private fun label(value: String?, fallback: String): String =
        value?.filterNot(Char::isISOControl)?.trim()?.take(80)?.takeUnless { it.isBlank() || it == "none" } ?: fallback

    private fun decodeUtf8(data: ByteArray): String = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString()

    private inline fun bounded(block: () -> ParsedImport): ParsedImport = try {
        block()
    } catch (e: Exception) {
        ParsedImport(emptyList(), listOf(ImportIssue(null, if (e is ConfigLimit) "IMPORT_LIMIT" else "INVALID_INPUT")), emptyList())
    }
}
