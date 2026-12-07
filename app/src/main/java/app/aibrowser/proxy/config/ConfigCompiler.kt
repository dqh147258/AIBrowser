package app.aibrowser.proxy.config

import app.aibrowser.model.RouteMode
import app.aibrowser.proxy.config.upstream.core.CoreOutboundBuilder
import com.google.gson.*
import app.aibrowser.proxy.config.upstream.enums.EConfigType

class ModeBinding(val port: Int, val user: String, val secret: String, val certificatePem: String, val privateKeyPem: String)

sealed interface CompileResult {
    class Success(val json: ByteArray) : CompileResult
    data class Failure(val code: String, val path: String) : CompileResult
}

internal class RouteError(val code: String, val path: String) : RuntimeException()
internal fun reject(path: String): Nothing = throw RouteError("UNSUPPORTED_ROUTE", path)
internal fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
internal fun JsonObject.only(allowed: Set<String>, path: String) {
    if (keySet().any { it !in allowed }) reject("$path.*")
}

object ConfigCompiler {
    private const val MAX_OUTPUT = 16 * 1024 * 1024
    private val allowedRoot = setOf("remarks", "log", "inbounds", "outbounds", "routing", "dns", "policy", "stats",
        "api", "metrics", "observatory", "burstObservatory", "fakedns", "reverse", "transport", "version")

    fun compileMode(original: String, fullOutboundTag: String?, mode: RouteMode, binding: ModeBinding): CompileResult = try {
        require(binding.port in 1..65535 && binding.user.toByteArray().size in 1..255 && binding.secret.toByteArray().size in 1..255)
        require(binding.certificatePem.isNotBlank() && binding.privateKeyPem.isNotBlank())
        val custom = original.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("{")
        val source = source(original, custom)
        source.only(allowedRoot, "$")
        val inbound = inbound(binding)
        val output = JsonObject().apply {
            add("log", ConfigJson.read("""{"loglevel":"none","access":"none","error":"none"}"""))
            add("inbounds", JsonArray().apply { add(inbound) })
        }
        if (mode == RouteMode.FULL) {
            // Removing both routing and all unrelated outbounds makes the explicit first outbound the sole root.
            val choice = if (!custom && V2rayNBatch.kind(original) == EConfigType.PROXYCHAIN) {
                if (fullOutboundTag != null && fullOutboundTag != "proxy") throw RouteError("NO_PROXY_EGRESS","$.fullOutboundTag")
                "proxy"
            } else fullOutboundTag
            addFull(source, choice, output)
        } else if (custom) {
            addRules(source, inbound, output)
        } else {
            if (V2rayNBatch.kind(original) == EConfigType.POLICYGROUP) reject("$.profile.policyGroupTestOutbounds")
            val outbounds = source.getAsJsonArray("outbounds")
            // Share URI parameters can carry arbitrary nested JSON (e.g. XHTTP extra).
            guardResources(source)
            outbounds.forEach { if (it.asJsonObject.string("protocol") == "wireguard")
                it.asJsonObject.getAsJsonObject("settings").addProperty("noKernelTun",true) }
            outbounds.add(ConfigJson.read("""{"tag":"direct","protocol":"freedom","settings":{}}"""))
            outbounds.add(ConfigJson.read("""{"tag":"block","protocol":"blackhole","settings":{}}"""))
            output.add("outbounds", outbounds)
            output.add("routing", JsonObject().apply {
                addProperty("domainStrategy", "AsIs")
                add("rules", WhiteRouting.rules())
            })
        }
        val json = ConfigJson.gson.toJson(output).toByteArray()
        if (json.size > MAX_OUTPUT) CompileResult.Failure("CONFIG_TOO_LARGE", "$") else CompileResult.Success(json)
    } catch (e: RouteError) {
        CompileResult.Failure(e.code, e.path)
    } catch (_: Exception) {
        CompileResult.Failure("INVALID_INPUT", "$")
    }

    fun fullOutboundCandidates(original: String): List<String> = try {
        val custom = original.trimStart('\uFEFF', ' ', '\t', '\r', '\n').startsWith("{")
        val source = source(original, custom)
        source.only(allowedRoot, "$")
        val graph = OutboundGraph(source)
        val chain = !custom && V2rayNBatch.kind(original) == EConfigType.PROXYCHAIN
        graph.candidates().filter { !chain || it.second == "proxy" }.mapNotNull { (index, tag) ->
            tag?.takeIf { runCatching {
                graph.prove(index)
                bootstrapDns(source, graph)
            }.isSuccess }
        }
    } catch (_: Exception) { emptyList() }

    private fun source(text: String, custom: Boolean): JsonObject {
        val stripped = text.removePrefix("\uFEFF").trim()
        if (custom) return ConfigJson.read(stripped).asJsonObject
        if (V2rayNBatch.kind(stripped) in setOf(EConfigType.PROXYCHAIN,EConfigType.POLICYGROUP)) return V2rayNBatch.source(stripped)
        val profile = ConfigImporter.profile(stripped)
        val outbound = CoreOutboundBuilder.convert(profile) ?: reject("$.profile.configType")
        return JsonObject().apply {
            add("outbounds", JsonArray().apply { add(ConfigJson.gson.toJsonTree(outbound)) })
        }
    }

    private fun inbound(binding: ModeBinding): JsonObject {
        val account = JsonObject().apply { addProperty("user", binding.user); addProperty("pass", binding.secret) }
        val certificate = JsonObject().apply {
            add("certificate", ConfigJson.gson.toJsonTree(binding.certificatePem.trim().lines()))
            add("key", ConfigJson.gson.toJsonTree(binding.privateKeyPem.trim().lines()))
        }
        return JsonObject().apply {
            addProperty("tag", "browser")
            addProperty("protocol", "socks")
            addProperty("listen", "127.0.0.1")
            addProperty("port", binding.port)
            add("settings", JsonObject().apply {
                addProperty("auth", "password")
                addProperty("udp", false)
                add("accounts", JsonArray().apply { add(account) })
            })
            add("streamSettings", JsonObject().apply {
                addProperty("network", "tcp")
                addProperty("security", "tls")
                add("tlsSettings", JsonObject().apply { add("certificates", JsonArray().apply { add(certificate) }) })
            })
        }
    }

    private fun addFull(source: JsonObject, selection: String?, result: JsonObject, graph: OutboundGraph = OutboundGraph(source)) {
        if (source.has("transport")) reject("$.transport")
        val candidates = graph.candidates()
        val chosen = if (selection != null) candidates.singleOrNull { it.second == selection }
            else candidates.singleOrNull()
        if (chosen == null) throw RouteError("NO_PROXY_EGRESS", if (selection == null) "$.outbounds" else "$.fullOutboundTag")
        val dependencies = graph.prove(chosen.first)
        result.add("outbounds", dependencies)
        bootstrapDns(source, graph)?.let { result.add("dns", it) }
    }

    // With routing absent and AsIs enforced, only fixed node handshakes can consult this DNS client.
    // Keep static mappings and explicitly local/IP resolvers. Tagged DNS dispatch would need its own graph.
    private fun bootstrapDns(source: JsonObject, graph: OutboundGraph): JsonObject? {
        if (!graph.needsBootstrap || !source.has("dns")) return null
        val dns = source.getAsJsonObject("dns")
        dns.only(setOf("servers","hosts","queryStrategy","disableCache","disableFallback","disableFallbackIfMatch"), "$.dns")
        dns.getAsJsonArray("servers")?.forEach {
            val server = it.takeIf { e -> e.isJsonPrimitive }?.asString ?: reject("$.dns.servers")
            if (server != "localhost" && !OutboundGraph.literalIp(server)) reject("$.dns.servers")
        }
        val retained = dns.deepCopy()
        dns.getAsJsonObject("hosts")?.let { hosts ->
            val pins = JsonObject()
            for ((key, value) in hosts.entrySet()) {
                val name = key.removePrefix("full:")
                if (name.contains(':') || name.contains('*')) reject("$.dns.hosts")
                if (name !in graph.peerNames) continue
                val values = if (value.isJsonArray) value.asJsonArray.toList() else listOf(value)
                if (values.isEmpty() || values.any { !it.isJsonPrimitive || !OutboundGraph.literalIp(it.asString) }) reject("$.dns.hosts")
                pins.add(key, value)
            }
            retained.add("hosts", pins)
        }
        return retained
    }

    private fun addRules(source: JsonObject, inbound: JsonObject, output: JsonObject) {
        for (name in listOf("api", "metrics", "reverse", "transport", "observatory", "burstObservatory", "fakedns")) {
            if (source.has(name)) reject("$.$name")
        }
        val graph = OutboundGraph(source)
        val routing = source.getAsJsonObject("routing")
        val originalInbounds = source.getAsJsonArray("inbounds") ?: JsonArray()
        val original = originalInbounds.singleOrNull()?.asJsonObject
        val originalTag = original?.string("tag")
        if (original != null) original.get("sniffing")?.let { inbound.add("sniffing", it) }
        if (originalInbounds.size() > 1 && originalInbounds.any { it.asJsonObject.has("sniffing") }) reject("$.inbounds[*].sniffing")
        val rules = routing?.getAsJsonArray("rules") ?: JsonArray()
        val balancers = routing?.getAsJsonArray("balancers") ?: JsonArray()
        val balancerTags = balancers.map { it.asJsonObject.string("tag") ?: reject("$.routing.balancers") }.toSet()
        rules.forEachIndexed { index, element ->
            val rule = element.asJsonObject
            val path = "$.routing.rules[$index]"
            val out = rule.string("outboundTag")
            val balancer = rule.string("balancerTag")
            if ((out == null) == (balancer == null)) reject(path)
            if (out != null && !graph.containsTag(out)) reject("$path.outboundTag")
            if (balancer != null && balancer !in balancerTags) reject("$path.balancerTag")
            if (rule.has("inboundTag")) {
                val tags = rule.getAsJsonArray("inboundTag")
                if (tags.size() > 0) {
                    if (originalTag == null || tags.none { it.asString == originalTag } || tags.any { it.asString != originalTag }) reject("$path.inboundTag")
                    rule.add("inboundTag", ConfigJson.gson.toJsonTree(listOf("browser")))
                }
            }
            for (key in listOf("user", "process", "source", "sourcePort", "localIP", "localPort")) {
                if (rule.has(key)) reject("$path.$key")
            }
        }
        guardResources(source)
        source.getAsJsonArray("outbounds").forEach {
            if (it.asJsonObject.string("protocol").equals("wireguard", true)) {
                val settings = it.asJsonObject.getAsJsonObject("settings")
                if (settings.has("noKernelTun") && !settings.get("noKernelTun").asBoolean) reject("$.outbounds[*].settings.noKernelTun")
                settings.addProperty("noKernelTun", true)
            }
        }
        for (key in listOf("outbounds", "dns", "routing", "policy", "stats")) source.get(key)?.let { output.add(key, it) }
    }

    private fun guardResources(root: JsonObject) {
        // A document may refer to core data files. Only packaged geodata is available to imported configs.
        fun check(e: JsonElement, path: String) {
            when {
                e.isJsonObject -> e.asJsonObject.entrySet().forEach { (key, value) ->
                    val normalized = key.lowercase()
                    if (normalized.endsWith("file") || normalized in setOf("browserdialer", "usebrowserforwarding", "echsockopt", "masterkeylog", "reverse")) reject("$path.*")
                    check(value, "$path.*")
                }
                e.isJsonArray -> e.asJsonArray.forEach { check(it, "$path[*]") }
                e.isJsonPrimitive && e.asJsonPrimitive.isString -> {
                    val value = e.asString
                    if (value.startsWith("ext:", true) || value.startsWith("ext-ip:", true) || value.startsWith("ext-domain:", true)) {
                        if (value.split(':').getOrNull(1) !in setOf("geoip.dat", "geosite.dat")) reject(path)
                    }
                }
            }
        }
        check(root, "$")
    }
}
