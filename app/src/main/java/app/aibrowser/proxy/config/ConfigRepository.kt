package app.aibrowser.proxy.config

import app.aibrowser.model.*
import app.aibrowser.store.LibraryStore
import java.net.URI
import app.aibrowser.store.StoreException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ConfigRepository(private val store: LibraryStore) {
    suspend fun importParsed(parsed: ParsedImport): ImportReport {
        if (parsed.nodes.isEmpty()) return ImportReport(0, 0, parsed.issues)
        val report = store.importNodes(parsed.nodes.map(ImportedNode::draft))
        return report.copy(issues = parsed.issues + report.issues)
    }

    suspend fun registerSubscription(url: String): SubscriptionSummary {
        require(ConfigImporter.validSubscriptionUrl(url)) { "INVALID_INPUT" }
        return store.createSubscription(URI(url).host.take(80), url)
    }

    suspend fun commitRefresh(sourceId: String, rev: Long, parsed: ParsedImport): SubscriptionRefreshResult {
        if (parsed.nodes.isEmpty()) {
            val issues = parsed.issues.ifEmpty { listOf(ImportIssue(null, "INVALID_INPUT")) }
            return SubscriptionRefreshResult(ImportReport(0, 0, issues), false)
        }
        val singletonTags = if (parsed.singletonDocument) ConfigCompiler.fullOutboundCandidates(parsed.nodes.single().original).toSet() else null
        val result = store.replaceSubscriptionNodes(sourceId, rev, parsed.nodes.map(ImportedNode::draft), System.currentTimeMillis(), singletonTags)
        return result.copy(report = result.report.copy(issues = parsed.issues + result.report.issues))
    }

    suspend fun endpoints(id: String): List<NodeEndpoint> = withContext(Dispatchers.Default) {
        val material = try { store.readNode(id) } catch (_: StoreException) { null }
        if (material == null) return@withContext emptyList()
        try {
            NodeEndpoints.read(material.payload.decodeToString())
        } catch (_: Exception) {
            emptyList()
        } finally {
            material.payload.fill(0)
        }
    }

    suspend fun fullOutboundCandidates(nodeId: String): List<String> {
        val material = store.readNode(nodeId) ?: return emptyList()
        return ConfigCompiler.fullOutboundCandidates(material.payload.toString(Charsets.UTF_8))
    }

    suspend fun compileMode(nodeId: String, mode: RouteMode, binding: ModeBinding): CompileResult {
        val material = store.readNode(nodeId) ?: return CompileResult.Failure("NO_NODE", "$")
        return ConfigCompiler.compileMode(material.payload.toString(Charsets.UTF_8), material.fullOutboundTag, mode, binding)
    }

    internal suspend fun compileModeVersioned(nodeId: String, mode: RouteMode, binding: ModeBinding): CompiledMode {
        val loaded = store.readNodeVersioned(nodeId) ?: return CompiledMode(CompileResult.Failure("NO_NODE", "$"))
        val material = loaded.material
        val result = try {
            ConfigCompiler.compileMode(material.payload.toString(Charsets.UTF_8), material.fullOutboundTag, mode, binding)
        } finally {
            material.payload.fill(0)
        }
        return CompiledMode(result, loaded.contentVersion, material.fullOutboundTag)
    }

    internal data class CompiledMode(
        val result: CompileResult,
        val contentVersion: String = "",
        val fullOutboundTag: String? = null,
    )
}
