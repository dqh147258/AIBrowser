package app.aibrowser.store

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import app.aibrowser.model.AccountProfile
import app.aibrowser.model.AppEntry
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.ImportIssue
import app.aibrowser.model.ImportReport
import app.aibrowser.model.NodeDraft
import app.aibrowser.model.NodeMaterial
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProfileState
import app.aibrowser.model.RouteMode
import app.aibrowser.model.Settings
import app.aibrowser.model.SubscriptionDeleteResult
import app.aibrowser.model.SubscriptionMaterial
import app.aibrowser.model.SubscriptionRefreshResult
import app.aibrowser.model.SubscriptionSummary
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LibraryStore(context: Context, databaseName: String = "library.db") {
    private val helper = LibraryDatabase(context.applicationContext, databaseName)
    private val cryptor = ConfigCryptor(databaseName)
    private val mutex = Mutex()
    private var initialized = false
    private var selection: Selection? = null

    private val entriesState = MutableStateFlow<List<EntryWithProfile>>(emptyList())
    private val profilesState = MutableStateFlow<List<AccountProfile>>(emptyList())
    private val nodesState = MutableStateFlow<List<NodeSummary>>(emptyList())
    private val subscriptionsState = MutableStateFlow<List<SubscriptionSummary>>(emptyList())
    private val settingsState = MutableStateFlow(Settings())

    val entries: StateFlow<List<EntryWithProfile>> = entriesState.asStateFlow()
    val profiles: StateFlow<List<AccountProfile>> = profilesState.asStateFlow()
    val nodes: StateFlow<List<NodeSummary>> = nodesState.asStateFlow()
    val subscriptions: StateFlow<List<SubscriptionSummary>> = subscriptionsState.asStateFlow()
    val settings: StateFlow<Settings> = settingsState.asStateFlow()

    init {
        check(Application.getProcessName() == context.applicationInfo.processName) {
            "LibraryStore belongs to the main process"
        }
    }

    suspend fun initialize() = withDatabase { Unit }

    suspend fun close() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                helper.close()
                initialized = false
                selection = null
            }
        }
    }

    fun observeEntries(): StateFlow<List<EntryWithProfile>> = entries

    suspend fun readSettings(): Settings = withDatabase { selectedSettings() }

    suspend fun readEntry(id: String): EntryWithProfile? = withDatabase {
        rawQuery("$ENTRY_JOIN WHERE e.id = ?", arrayOf(id)).use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            cursor.joinedEntry().takeIf { it.profile.state == ProfileState.ACTIVE }
        }
    }

    internal suspend fun readEntryWithBinding(entryId: String, fallbackNodeId: String?): EntryBinding? = withDatabase {
        atomic {
            val item = rawQuery("$ENTRY_JOIN WHERE e.id = ?", arrayOf(entryId)).use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                cursor.joinedEntry().takeIf { it.profile.state == ProfileState.ACTIVE }
            } ?: return@atomic null
            val pinnedId = item.profile.pinnedNodeId
            val isPinned = pinnedId != null
            val resolvedNodeId = if (isPinned) pinnedId else fallbackNodeId
            val node = resolvedNodeId?.let { id ->
                rawQuery("SELECT $NODE_COLUMNS, hex(fingerprint) FROM nodes WHERE id = ?", arrayOf(id)).use { cursor ->
                    if (cursor.moveToFirst()) cursor.nodeSummary().copy(contentVersion = cursor.getString(5)) else null
                }
            }
            EntryBinding(item, isPinned, resolvedNodeId, node)
        }
    }

    suspend fun createEntry(
        title: String,
        url: String,
        profileId: String,
        mode: RouteMode = RouteMode.FULL,
    ): AppEntry {
        val validTitle = displayName(title)
        val validUrl = webUrl(url)
        return withDatabase {
            val entry = atomic {
                requireActiveProfile(profileId)
                val order = DatabaseUtils.longForQuery(
                    this,
                    "SELECT next_entry_sort_order FROM settings WHERE id = 1",
                    null,
                )
                val entry = AppEntry(newId(), validTitle, validUrl, profileId, mode, order)
                insertEntry(entry)
                execSQL("UPDATE settings SET next_entry_sort_order = next_entry_sort_order + 1 WHERE id = 1")
                entry
            }
            publishEntries()
            entry
        }
    }

    suspend fun updateEntry(
        id: String,
        title: String,
        url: String,
        profileId: String,
        mode: RouteMode,
    ): AppEntry {
        val validTitle = displayName(title)
        val validUrl = webUrl(url)
        return withDatabase {
            val entry = atomic {
                requireActiveProfile(profileId)
                val original = rawQuery(
                    "SELECT id, title, url, profile_id, mode, sort_order FROM entries WHERE id = ?",
                    arrayOf(id),
                ).use { cursor ->
                    if (!cursor.moveToFirst()) throw StoreException("ENTRY_NOT_FOUND")
                    cursor.appEntry()
                }
                update("entries", entryValues(validTitle, validUrl, profileId, mode), "id = ?", arrayOf(id))
                original.copy(title = validTitle, url = validUrl, profileId = profileId, mode = mode)
            }
            publishEntries()
            entry
        }
    }

    suspend fun deleteEntry(id: String): Boolean = withDatabase {
        if (delete("entries", "id = ?", arrayOf(id)) == 0) return@withDatabase false
        publishEntries()
        true
    }

    suspend fun createProfile(name: String): AccountProfile {
        val profile = AccountProfile(newId(), displayName(name), newId())
        return withDatabase {
            insertProfile(profile)
            publishProfiles()
            profile
        }
    }

    suspend fun renameProfile(id: String, name: String): AccountProfile {
        val validName = displayName(name)
        return withDatabase {
            val renamed = atomic {
                val profile = requireActiveProfile(id)
                update("profiles", ContentValues(1).apply { put("name", validName) }, "id = ?", arrayOf(id))
                profile.copy(name = validName)
            }
            publishProfiles()
            publishEntries()
            renamed
        }
    }

    suspend fun setProfileProxy(profileId: String, nodeId: String?): AccountProfile {
        if (nodeId != null && nodeId.isBlank()) throw StoreException("INVALID_INPUT")
        return withDatabase {
            val updated = atomic {
                val profile = requireActiveProfile(profileId)
                if (nodeId != null && !nodeExists(nodeId)) throw StoreException("NODE_NOT_FOUND")
                update(
                    "profiles",
                    ContentValues(1).apply {
                        if (nodeId == null) putNull("pinned_node_id")
                        else put("pinned_node_id", nodeId)
                    },
                    "id = ?",
                    arrayOf(profileId),
                )
                profile.copy(pinnedNodeId = nodeId)
            }
            publishProfiles()
            publishEntries()
            updated
        }
    }

    suspend fun profileEntries(id: String): List<AppEntry> = withDatabase {
        rawQuery(
            "SELECT id, title, url, profile_id, mode, sort_order " +
                "FROM entries WHERE profile_id = ? ORDER BY sort_order, id",
            arrayOf(id),
        ).collect { appEntry() }
    }

    suspend fun beginDeleteProfile(id: String): AccountProfile = withDatabase {
        val deleting = atomic {
            val account = profile(id) ?: throw StoreException("PROFILE_NOT_FOUND")
            if (account.state == ProfileState.DELETING) return@atomic account
            val inUse = rawQuery("SELECT 1 FROM entries WHERE profile_id = ? LIMIT 1", arrayOf(id)).use {
                it.moveToFirst()
            }
            if (inUse) throw StoreException("PROFILE_IN_USE")
            update(
                "profiles",
                ContentValues(1).apply { put("state", ProfileState.DELETING.name) },
                "id = ?",
                arrayOf(id),
            )
            account.copy(state = ProfileState.DELETING)
        }
        publishProfiles()
        deleting
    }

    suspend fun finishDeleteProfile(id: String): Boolean = withDatabase {
        val deleted = delete("profiles", "id = ? AND state = 'DELETING'", arrayOf(id)) != 0
        if (deleted) publishProfiles()
        deleted
    }

    suspend fun deletingProfiles(): List<AccountProfile> = withDatabase {
        rawQuery("SELECT $PROFILE_COLUMNS FROM profiles WHERE state = 'DELETING' ORDER BY id", null)
            .collect { accountProfile() }
    }

    suspend fun beginNodeSelection(nodeId: String, selectionId: String): Boolean = withDatabase {
        if (selectionId.isBlank()) throw StoreException("INVALID_INPUT")
        val exists = nodeExists(nodeId)
        val current = selection
        if (!exists) {
            selection = null
        } else if (current?.id != selectionId || current.nodeId != nodeId) {
            selection = Selection(nodeId, selectionId)
        }
        exists
    }

    suspend fun cancelNodeSelection(selectionId: String) {
        withDatabase {
            if (selection?.id == selectionId) selection = null
        }
    }

    suspend fun commitSelectedNode(nodeId: String, selectionId: String): Boolean = withDatabase {
        val current = selection ?: return@withDatabase false
        if (current.id != selectionId || current.nodeId != nodeId || current.committed) {
            return@withDatabase false
        }
        val committed = atomic {
            if (!nodeExists(nodeId)) return@atomic false
            update(
                "settings",
                ContentValues(1).apply { put("selected_node_id", nodeId) },
                "id = 1",
                null,
            )
            true
        }
        if (committed) {
            selection = current.copy(committed = true)
            publishSettings()
        }
        committed
    }

    suspend fun readNodeSummary(id: String): NodeSummary? = withDatabase {
        rawQuery("SELECT $NODE_COLUMNS, hex(fingerprint) FROM nodes WHERE id = ?", arrayOf(id)).use { cursor ->
            if (cursor.moveToFirst()) cursor.nodeSummary().copy(contentVersion = cursor.getString(5)) else null
        }
    }

    internal suspend fun readNodeVersioned(id: String): NodeVersionedMaterial? = withDatabase {
        atomic {
            val row = rawQuery("SELECT $NODE_COLUMNS, hex(fingerprint) FROM nodes WHERE id = ?", arrayOf(id)).use { cursor ->
                if (cursor.moveToFirst()) cursor.nodeSummary().copy(contentVersion = cursor.getString(5)) else null
            } ?: return@atomic null
            val payload = cryptor.decrypt("node", id, readBlob("nodes", "payload", id))
            NodeVersionedMaterial(
                NodeMaterial(row.id, row.sourceId, row.label, row.upstreamType, payload, row.fullOutboundTag),
                row.contentVersion,
            )
        }
    }

    suspend fun readNode(id: String): NodeMaterial? = withDatabase {
        val row = rawQuery("SELECT $NODE_COLUMNS FROM nodes WHERE id = ?", arrayOf(id)).use { cursor ->
            if (cursor.moveToFirst()) cursor.nodeSummary() else null
        } ?: return@withDatabase null
        val payload = cryptor.decrypt("node", id, readBlob("nodes", "payload", id))
        NodeMaterial(row.id, row.sourceId, row.label, row.upstreamType, payload, row.fullOutboundTag)
    }

    suspend fun setFullOutboundTag(nodeId: String, tag: String?): Boolean {
        if (tag != null && tag.isEmpty()) throw StoreException("INVALID_INPUT")
        return withDatabase {
            val updated = update(
                "nodes",
                ContentValues(1).apply { put("full_outbound_tag", tag) },
                "id = ?",
                arrayOf(nodeId),
            ) != 0
            if (updated) publishNodes()
            updated
        }
    }

    suspend fun importNodes(nodes: List<NodeDraft>): ImportReport = withDatabase {
        val prepared = prepareNodes(nodes)
        val report = atomic {
            val existing = rawQuery(
                "SELECT $NODE_COLUMNS, fingerprint FROM nodes WHERE source_id IS NULL ORDER BY id DESC",
                null,
            ).collect { getBlob(5).key() to nodeSummary() }.toMap()
            var inserted = 0
            val seen = HashSet<String>()
            for (candidate in prepared) {
                val key = candidate.fingerprint.key()
                if (!seen.add(key)) continue
                val old = existing[key]
                saveNode(candidate, sourceId = null, existing = old)
                if (old == null) inserted++
            }
            ImportReport(inserted = inserted, unchanged = nodes.size - inserted)
        }
        publishNodes()
        report
    }

    suspend fun deleteNode(id: String, allowSelected: Boolean = false): Boolean = withDatabase {
        val deleted = atomic {
            if (!nodeExists(id)) return@atomic false
            if (hasPinnedProfile(id)) throw StoreException("NODE_IN_USE")
            val selectedId = selectedSettings().selectedNodeId
            if (id == selectedId || id == selection?.nodeId) {
                if (!allowSelected) throw StoreException("NODE_ACTIVE")
                if (id == selectedId) execSQL("UPDATE settings SET selected_node_id = NULL WHERE id = 1")
            }
            delete("nodes", "id = ?", arrayOf(id)) != 0
        }
        if (deleted) {
            if (selection?.nodeId == id) selection = null
            publishNodes()
            publishSettings()
        }
        deleted
    }

    suspend fun rebindAndDeleteNode(
        nodeId: String,
        replacementNodeId: String?,
        allowSelected: Boolean = false,
    ): Boolean = withDatabase {
        if (replacementNodeId != null && (replacementNodeId.isBlank() || replacementNodeId == nodeId)) {
            throw StoreException("INVALID_INPUT")
        }
        val deleted = atomic {
            if (replacementNodeId != null && !nodeExists(replacementNodeId)) {
                throw StoreException("NODE_NOT_FOUND")
            }
            if (!nodeExists(nodeId)) return@atomic false
            val selectedId = selectedSettings().selectedNodeId
            if (nodeId == selectedId || nodeId == selection?.nodeId) {
                if (!allowSelected) throw StoreException("NODE_ACTIVE")
                if (nodeId == selectedId) execSQL("UPDATE settings SET selected_node_id = NULL WHERE id = 1")
            }
            update(
                "profiles",
                ContentValues(1).apply {
                    if (replacementNodeId == null) putNull("pinned_node_id")
                    else put("pinned_node_id", replacementNodeId)
                },
                "pinned_node_id = ?",
                arrayOf(nodeId),
            )
            delete("nodes", "id = ?", arrayOf(nodeId)) != 0
        }
        if (deleted) {
            if (selection?.nodeId == nodeId) selection = null
            publishProfiles()
            publishEntries()
            publishNodes()
            publishSettings()
        }
        deleted
    }

    suspend fun createSubscription(label: String, url: String): SubscriptionSummary {
        val summary = SubscriptionSummary(newId(), displayName(label), lastSuccessMs = null, rev = 1)
        val validUrl = webUrl(url)
        return withDatabase {
            val source = cryptor.encrypt("subscription", summary.id, validUrl.encodeToByteArray())
            insertOrThrow(
                "subscriptions",
                null,
                ContentValues(4).apply {
                    put("id", summary.id)
                    put("label", summary.label)
                    put("source", source)
                    put("rev", summary.rev)
                },
            )
            publishSubscriptions()
            summary
        }
    }

    suspend fun updateSubscription(id: String, label: String, url: String): SubscriptionSummary {
        val validLabel = displayName(label)
        val validUrl = webUrl(url)
        return withDatabase {
            val summary = atomic {
                val current = subscription(id) ?: throw StoreException("SUBSCRIPTION_NOT_FOUND")
                val changedUrl = subscriptionMaterial(current).url != validUrl
                val source = cryptor.encrypt("subscription", id, validUrl.encodeToByteArray())
                val updated = current.copy(label = validLabel, rev = current.rev + 1)
                update(
                    "subscriptions",
                    ContentValues(3).apply {
                        put("label", updated.label)
                        put("source", source)
                        put("rev", updated.rev)
                        if (changedUrl) put("singleton_document", 0)
                    },
                    "id = ?",
                    arrayOf(id),
                )
                updated
            }
            publishSubscriptions()
            summary
        }
    }

    suspend fun readSubscription(id: String): SubscriptionMaterial? = withDatabase {
        subscription(id)?.let { subscriptionMaterial(it) }
    }

    suspend fun beginSubscriptionRefresh(id: String): SubscriptionMaterial = withDatabase {
        val request = atomic {
            val current = subscription(id) ?: throw StoreException("SUBSCRIPTION_NOT_FOUND")
            val material = subscriptionMaterial(current).copy(rev = current.rev + 1)
            execSQL("UPDATE subscriptions SET rev = ? WHERE id = ?", arrayOf<Any>(material.rev, id))
            material
        }
        publishSubscriptions()
        request
    }

    suspend fun replaceSubscriptionNodes(
        sourceId: String,
        expectedRev: Long,
        nodes: List<NodeDraft>,
        successAtMs: Long,
        singletonFullTags: Set<String>? = null,
    ): SubscriptionRefreshResult = withDatabase {
        var orphaned = false
        val result = atomic {
            val source = subscription(sourceId)
            if (source?.rev != expectedRev) throw StoreException("STALE_REVISION")
            if (singletonFullTags != null && nodes.size != 1) throw StoreException("INVALID_INPUT")
            var changedNodeId: String? = null
            val wasSingleton = singletonFullTags != null && DatabaseUtils.longForQuery(this,
                "SELECT singleton_document FROM subscriptions WHERE id = ?", arrayOf(sourceId)) == 1L
            val prepared = prepareNodes(nodes)
            val previous = rawQuery(
                "SELECT $NODE_COLUMNS, fingerprint FROM nodes WHERE source_id = ?",
                arrayOf(sourceId),
            ).collect { getBlob(5).key() to nodeSummary() }.toMap().toMutableMap()
            var inserted = 0
            val issues = mutableListOf<ImportIssue>()
            val seen = HashSet<String>()
            for (candidate in prepared) {
                val key = candidate.fingerprint.key()
                if (!seen.add(key)) continue
                // Only a JSON object occupying this entire subscription document has identity independent of its content.
                val existingKey = if (wasSingleton && previous.size == 1) previous.keys.single() else key
                val old = previous.remove(existingKey)
                if (old != null && existingKey != key) changedNodeId = old.id
                if (singletonFullTags != null && old?.fullOutboundTag != null && old.fullOutboundTag !in singletonFullTags) {
                    issues.add(ImportIssue(1, "FULL_OUTBOUND_TAG_INVALID"))
                }
                saveNode(candidate, sourceId, old)
                if (old == null) inserted++
            }
            val selected = selectedSettings().selectedNodeId
            var keptSnapshot = false
            for (removed in previous.values) {
                if (removed.id == selected) {
                    detachNode(removed.id)
                    keptSnapshot = true
                    if (orphanPinnedProfiles(removed.id)) orphaned = true
                } else {
                    delete("nodes", "id = ?", arrayOf(removed.id))
                }
            }
            execSQL(
                "UPDATE subscriptions SET rev = ?, last_success_ms = ?, singleton_document = ? WHERE id = ?",
                arrayOf<Any>(expectedRev + 1, successAtMs, if (singletonFullTags != null) 1 else 0, sourceId),
            )
            SubscriptionRefreshResult(ImportReport(inserted, nodes.size - inserted, issues), keptSnapshot, changedNodeId)
        }
        if (selection != null && !nodeExists(selection!!.nodeId)) selection = null
        publishNodes()
        publishSubscriptions()
        if (orphaned) {
            publishProfiles()
            publishEntries()
        }
        result
    }

    suspend fun deleteSubscription(id: String): SubscriptionDeleteResult = withDatabase {
        var orphaned = false
        val result = atomic {
            val selected = selectedSettings().selectedNodeId
            val keptSnapshot = selected != null && update(
                "nodes", ContentValues(1).apply { putNull("source_id") },
                "id = ? AND source_id = ?", arrayOf(selected, id),
            ) != 0
            if (keptSnapshot && selected != null) {
                orphaned = orphanPinnedProfiles(selected)
            }
            val deleted = delete("subscriptions", "id = ?", arrayOf(id)) != 0
            SubscriptionDeleteResult(deleted, keptSnapshot)
        }
        if (result.deleted) {
            if (selection != null && !nodeExists(selection!!.nodeId)) selection = null
            publishNodes()
            publishSubscriptions()
            if (orphaned) {
                publishProfiles()
                publishEntries()
            }
        }
        result
    }

    private suspend fun <T> withDatabase(block: SQLiteDatabase.() -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val db = helper.writableDatabase
                    if (!initialized) {
                        db.publishEntries()
                        db.publishProfiles()
                        db.publishNodes()
                        db.publishSubscriptions()
                        db.publishSettings()
                        initialized = true
                    }
                    db.block()
                } catch (_: SQLiteException) {
                    throw StoreException("STORE_UNAVAILABLE")
                }
            }
        }

    private fun SQLiteDatabase.publishEntries() {
        entriesState.value = rawQuery("$ENTRY_JOIN ORDER BY e.sort_order, e.id", null)
            .collect { joinedEntry() }
    }

    private fun SQLiteDatabase.publishProfiles() {
        profilesState.value = rawQuery("SELECT $PROFILE_COLUMNS FROM profiles ORDER BY name, id", null)
            .collect { accountProfile() }
    }

    private fun SQLiteDatabase.publishNodes() {
        nodesState.value = rawQuery("SELECT $NODE_COLUMNS, hex(fingerprint) FROM nodes ORDER BY label, id", null)
            .collect { nodeSummary().copy(contentVersion = getString(5)) }
    }

    private fun SQLiteDatabase.publishSubscriptions() {
        subscriptionsState.value = rawQuery(
            "SELECT $SUBSCRIPTION_COLUMNS FROM subscriptions ORDER BY label, id",
            null,
        ).collect { subscriptionSummary() }
    }

    private fun SQLiteDatabase.publishSettings() {
        settingsState.value = selectedSettings()
    }

    private fun SQLiteDatabase.requireActiveProfile(id: String): AccountProfile {
        val profile = profile(id) ?: throw StoreException("PROFILE_NOT_FOUND")
        if (profile.state != ProfileState.ACTIVE) throw StoreException("PROFILE_BUSY")
        return profile
    }

    private fun SQLiteDatabase.nodeExists(id: String): Boolean =
        rawQuery("SELECT 1 FROM nodes WHERE id = ?", arrayOf(id)).use { it.moveToFirst() }

    private fun SQLiteDatabase.hasPinnedProfile(nodeId: String): Boolean =
        rawQuery(
            "SELECT 1 FROM profiles WHERE pinned_node_id = ? AND state = 'ACTIVE' LIMIT 1",
            arrayOf(nodeId),
        ).use { it.moveToFirst() }

    private fun SQLiteDatabase.subscriptionMaterial(summary: SubscriptionSummary): SubscriptionMaterial {
        val envelope = readBlob("subscriptions", "source", summary.id)
        val url = cryptor.decrypt("subscription", summary.id, envelope).decodeToString()
        return SubscriptionMaterial(summary.id, summary.label, url, summary.lastSuccessMs, summary.rev)
    }

    private fun prepareNodes(nodes: List<NodeDraft>): List<PreparedNode> {
        if (nodes.any { it.payload.isEmpty() || it.fullOutboundTag?.isEmpty() == true }) {
            throw StoreException("INVALID_INPUT")
        }
        val fingerprints = cryptor.fingerprints(nodes.map { it.upstreamType to it.fingerprintInput })
        return nodes.zip(fingerprints, ::PreparedNode)
    }

    private fun SQLiteDatabase.saveNode(candidate: PreparedNode, sourceId: String?, existing: NodeSummary?) {
        val id = existing?.id ?: newId()
        val draft = candidate.draft
        val payload = cryptor.encrypt("node", id, draft.payload)
        val values = ContentValues(7).apply {
            put("id", id)
            put("source_id", sourceId)
            put("label", draft.label)
            put("upstream_type", draft.upstreamType)
            put("payload", payload)
            put("full_outbound_tag", existing?.fullOutboundTag ?: draft.fullOutboundTag)
            put("fingerprint", candidate.fingerprint)
        }
        if (existing == null) {
            insertOrThrow("nodes", null, values)
        } else {
            update("nodes", values, "id = ?", arrayOf(id))
        }
    }

    private fun SQLiteDatabase.detachNode(id: String) {
        update("nodes", ContentValues(1).apply { putNull("source_id") }, "id = ?", arrayOf(id))
    }

    private fun SQLiteDatabase.orphanPinnedProfiles(nodeId: String): Boolean =
        update(
            "profiles",
            ContentValues(1).apply { put("pinned_node_id", "removed:$nodeId") },
            "pinned_node_id = ?",
            arrayOf(nodeId),
        ) != 0

    // Android's CursorWindow has a per-row limit below the supported import size.
    private fun SQLiteDatabase.readBlob(table: String, column: String, id: String): ByteArray {
        val size = DatabaseUtils.longForQuery(this, "SELECT length($column) FROM $table WHERE id = ?", arrayOf(id))
        if (size !in 1..MAX_BLOB_BYTES.toLong()) throw StoreException("CONFIG_CORRUPT")
        val result = ByteArray(size.toInt())
        var offset = 0
        while (offset < result.size) {
            val count = minOf(BLOB_CHUNK_BYTES, result.size - offset)
            rawQuery(
                "SELECT substr($column, ?, ?) FROM $table WHERE id = ?",
                arrayOf((offset + 1).toString(), count.toString(), id),
            ).use { cursor ->
                if (!cursor.moveToFirst()) throw StoreException("CONFIG_CORRUPT")
                val chunk = cursor.getBlob(0)
                if (chunk.size != count) throw StoreException("CONFIG_CORRUPT")
                chunk.copyInto(result, offset)
            }
            offset += count
        }
        return result
    }

    internal data class EntryBinding(
        val item: EntryWithProfile,
        val isPinned: Boolean,
        val resolvedNodeId: String?,
        val node: NodeSummary?,
    )

    internal data class NodeVersionedMaterial(
        val material: NodeMaterial,
        val contentVersion: String,
    )

    private data class Selection(val nodeId: String, val id: String, val committed: Boolean = false)

    private data class PreparedNode(val draft: NodeDraft, val fingerprint: ByteArray)

    private fun ByteArray.key(): String = Base64.getEncoder().encodeToString(this)

    private companion object {
        const val BLOB_CHUNK_BYTES = 256 * 1024
        const val MAX_BLOB_BYTES = 32 * 1024 * 1024
    }
}
