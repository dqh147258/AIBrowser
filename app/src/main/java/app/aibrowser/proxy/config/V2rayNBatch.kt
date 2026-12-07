package app.aibrowser.proxy.config

import app.aibrowser.proxy.config.upstream.AppConfig
import app.aibrowser.proxy.config.upstream.core.CoreOutboundBuilder
import app.aibrowser.proxy.config.upstream.dto.V2rayNShareItem
import app.aibrowser.proxy.config.upstream.enums.EConfigType
import app.aibrowser.proxy.config.upstream.util.Utils
import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** Resolve immutable snapshots using v2rayN IndexId before upstream converts references to display names. */
internal object V2rayNBatch {
    private val groupTypes = setOf(EConfigType.POLICYGROUP.value, EConfigType.PROXYCHAIN.value)
    private fun decode(line: String): V2rayNShareItem =
        ConfigJson.gson.fromJson(Utils.decode(line.substringAfterLast('/')), V2rayNShareItem::class.java)

    fun bind(nodes: List<ImportedNode>): List<ImportedNode> {
        if (nodes.none { it.upstreamType in groupTypes }) return nodes
        val shares = nodes.filter { it.original.startsWith(AppConfig.V2RAYNFMTS, true) }
        val byId = mutableMapOf<String, ImportedNode>()
        val dtos = shares.associateWith { decode(it.original) }
        val ambiguous = mutableSetOf<String>()
        dtos.forEach { (n, s) ->
            s.IndexId?.let { id -> if (byId.putIfAbsent(id,n)?.semantic?.let { it != n.semantic } == true) ambiguous += id }
        }
        var extraBytes = 0L
        return nodes.map { n ->
            if (n.upstreamType !in groupTypes) return@map n
            val proto = dtos[n]?.ProtoExtraObj ?: return@map n
            val ids = proto.ChildItems?.split(',')?.filter(String::isNotBlank).orEmpty()
            val members = when {
                ids.size > 1024 -> return@map n
                ids.isNotEmpty() -> ids.map { id ->
                    val member = byId[id] ?: return@map n
                    if (id in ambiguous || member.upstreamType in groupTypes || member.upstreamType == EConfigType.CUSTOM.value) return@map n
                    member
                }
                proto.SubChildItems == "self" && proto.Filter.isNullOrEmpty() && n.upstreamType == EConfigType.POLICYGROUP.value ->
                    nodes.filterNot { it.upstreamType in groupTypes || it.upstreamType == EConfigType.CUSTOM.value }
                else -> return@map n
            }
            if (members.isEmpty() || members.size > 1024 || members.any { '\n' in it.original || '\r' in it.original }) return@map n
            val bytes = members.sumOf { it.original.toByteArray().size.toLong() + 1 }
            if (bytes + n.original.toByteArray().size > ConfigImporter.MAX_BYTES || extraBytes + bytes > ConfigImporter.MAX_BYTES) throw ConfigLimit()
            extraBytes += bytes
            val closure = members.joinToString("\n", prefix=n.original+"\n") { it.original }
            ImportedNode(n.label,n.upstreamType,closure,closure)
        }
    }

    fun source(text: String): JsonObject {
        val lines = text.lines()
        val profile = ConfigImporter.profile(lines.first())
        if (lines.size < 2) reject("$.profile.ProtoExtraObj.ChildItems")
        val members = lines.drop(1).map(ConfigImporter::profile)
        val group = profile.configType == EConfigType.POLICYGROUP
        val ordered = if (group) members else members.reversed()
        val outbounds = ordered.mapIndexed { i, p ->
            val o = CoreOutboundBuilder.convert(p) ?: reject("$.profile.ProtoExtraObj.ChildItems")
            o.tag = if (group) "proxy-proxy-${i + 1}-${p.remarks.trim()}" else if (i == 0) "proxy" else "proxy-proxy-$i"
            o
        }
        if (!group) for (i in 0 until outbounds.lastIndex) outbounds[i].ensureSockopt().dialerProxy = outbounds[i+1].tag
        return JsonObject().apply { add("outbounds", ConfigJson.gson.toJsonTree(outbounds)) }
    }

    fun kind(text: String): EConfigType? =
        if (!text.startsWith(AppConfig.V2RAYNFMTS, true)) null else ConfigImporter.profile(text.substringBefore('\n')).configType
}
