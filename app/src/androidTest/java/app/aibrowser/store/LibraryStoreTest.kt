package app.aibrowser.store

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aibrowser.proxy.config.CompileResult
import app.aibrowser.proxy.config.ConfigImporter
import app.aibrowser.proxy.config.ConfigRepository
import app.aibrowser.proxy.config.ModeBinding
import app.aibrowser.model.NodeDraft
import app.aibrowser.model.ProfileState
import app.aibrowser.model.RouteMode
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "store-test-${UUID.randomUUID()}.db"
    private lateinit var store: LibraryStore

    @Before
    fun openStore() = runBlocking {
        store = LibraryStore(context, dbName)
        store.initialize()
    }

    @After
    fun deleteStore() {
        runBlocking { store.close() }
        context.deleteDatabase(dbName)
        keyStore().apply {
            deleteEntry("app.aibrowser.$dbName.aes-gcm.v1")
            deleteEntry("app.aibrowser.$dbName.hmac-sha256.v1")
        }
    }

    @Test
    fun seedAndJoinedEntriesSurviveRestartWithoutResurrectingDeletedTemplates() = runBlocking {
        val initial = store.entries.value
        assertEquals(listOf("GPT", "Gemini"), initial.map { it.entry.title })
        assertEquals(2, store.profiles.value.size)
        assertEquals(1, store.settings.value.seedVersion)
        assertTrue(initial.all { it.entry.mode == RouteMode.FULL })
        reopen()
        assertEquals(initial, store.entries.value)
        assertTrue(store.deleteEntry(initial.first().entry.id))
        reopen()
        assertEquals(initial.drop(1), store.entries.value)
        assertEquals(2, store.profiles.value.size)

        val profile = initial.last().profile
        repeat(199) { store.createEntry("Entry $it", "https://test.invalid/", profile.id) }
        assertEquals(200, store.entries.value.size)
        inspectDb {
            val plan = rawQuery("EXPLAIN QUERY PLAN $ENTRY_JOIN ORDER BY e.sort_order, e.id", null).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(3)) }
            }
            assertEquals(2, plan.size)
            assertTrue(plan.any { "entries_order" in it })
            assertTrue(plan.any { "sqlite_autoindex_profiles" in it })
        }
    }

    @Test
    fun independentModesAndProfileDeletionSurviveRestarts() = runBlocking {
        val work = store.createProfile("Work")
        val personal = store.createProfile("Personal")
        val url = "https://test.invalid/"
        val full = store.createEntry("Work", url, work.id)
        val rules = store.createEntry("Rules", url, work.id, RouteMode.RULES)
        val secondProfile = store.createEntry("Personal", url, personal.id)
        assertEquals(RouteMode.FULL, full.mode)
        assertEquals(RouteMode.RULES, rules.mode)
        assertEquals(secondProfile, store.readEntry(secondProfile.id)?.entry)
        assertEquals("PROFILE_NOT_FOUND", errorCode { store.createEntry("Missing", url, "missing") })
        assertEquals("INVALID_INPUT", errorCode { store.createEntry("Bad", "javascript:x", work.id) })
        assertEquals("PROFILE_IN_USE", errorCode { store.beginDeleteProfile(work.id) })
        assertTrue(store.deleteEntry(full.id))
        assertNull(store.readEntry(full.id))
        assertEquals(rules, store.readEntry(rules.id)?.entry)
        assertEquals(secondProfile, store.readEntry(secondProfile.id)?.entry)
        assertEquals(listOf(rules), store.profileEntries(work.id))
        assertTrue(store.deleteEntry(rules.id))
        val deleting = store.beginDeleteProfile(work.id)
        assertEquals(ProfileState.DELETING, deleting.state)
        assertEquals("PROFILE_BUSY", errorCode { store.createEntry("Blocked", url, work.id) })
        reopen()
        assertEquals(listOf(deleting), store.deletingProfiles())
        assertEquals(deleting, store.beginDeleteProfile(work.id))
        assertTrue(store.finishDeleteProfile(work.id))
        reopen()
        assertTrue(store.deletingProfiles().isEmpty())
        assertFalse(store.finishDeleteProfile(work.id))
        assertEquals(secondProfile, store.readEntry(secondProfile.id)?.entry)
    }

    @Test
    fun keystoreAuthenticatesEachRowAndReadsValuesLargerThanCursorWindow() = runBlocking {
        val large = ByteArray(3 * 1024 * 1024) { (it % 127).toByte() }
        val secret = "synthetic-proxy-password".encodeToByteArray()
        store.importNodes(listOf(NodeDraft("Large", 1, large), NodeDraft("Small", 1, secret)))
        val largeNode = store.nodes.value.single { it.label == "Large" }
        val smallNode = store.nodes.value.single { it.label == "Small" }
        assertArrayEquals(large, store.readNode(largeNode.id)?.payload)
        val subscriptionUrl = "https://test.invalid/sub?token=synthetic-subscription-secret"
        val subscription = store.createSubscription("Feed", subscriptionUrl)
        assertEquals(subscriptionUrl, store.readSubscription(subscription.id)?.url)
        val firstEnvelope = inspectDb {
            rawQuery("SELECT payload FROM nodes WHERE id = ?", arrayOf(smallNode.id)).use {
                assertTrue(it.moveToFirst())
                it.getBlob(0)
            }
        }
        assertFalse(firstEnvelope.decodeToString().contains(secret.decodeToString()))
        assertEquals(1, store.importNodes(listOf(NodeDraft("Small", 1, secret))).unchanged)
        inspectDb {
            val currentEnvelope = rawQuery("SELECT payload FROM nodes WHERE id = ?", arrayOf(smallNode.id)).use {
                assertTrue(it.moveToFirst())
                it.getBlob(0)
            }
            assertFalse(firstEnvelope.copyOfRange(1, 13).contentEquals(currentEnvelope.copyOfRange(1, 13)))
            currentEnvelope[currentEnvelope.lastIndex] = (currentEnvelope.last().toInt() xor 1).toByte()
            execSQL("UPDATE nodes SET payload = ? WHERE id = ?", arrayOf<Any>(currentEnvelope, smallNode.id))
            val source = rawQuery("SELECT source FROM subscriptions WHERE id = ?", arrayOf(subscription.id)).use {
                assertTrue(it.moveToFirst())
                it.getBlob(0)
            }
            assertFalse(source.decodeToString().contains("synthetic-subscription-secret"))
        }
        assertEquals("CONFIG_CORRUPT", errorCode { store.readNode(smallNode.id) })
        assertArrayEquals(large, store.readNode(largeNode.id)?.payload)
        keyStore().deleteEntry("app.aibrowser.$dbName.aes-gcm.v1")
        assertEquals("KEY_UNAVAILABLE", errorCode { store.readNode(largeNode.id) })
        assertEquals("KEY_UNAVAILABLE", errorCode { store.readSubscription(subscription.id) })
        assertEquals(2, store.entries.value.size)
    }

    @Test
    fun subscriptionRevisionAndNodeSelectionPreserveCurrentTagAndActiveSnapshot() = runBlocking {
        val subscription = store.createSubscription("Feed", "https://test.invalid/feed")
        val oldRequest = store.beginSubscriptionRefresh(subscription.id)
        val newRequest = store.beginSubscriptionRefresh(subscription.id)
        val draft = NodeDraft("First", 5, "first original".encodeToByteArray(), "same".encodeToByteArray())
        val other = NodeDraft("Other", 5, "different".encodeToByteArray())
        assertEquals("STALE_REVISION", errorCode {
            store.replaceSubscriptionNodes(subscription.id, oldRequest.rev, listOf(other), 10)
        })
        val result = store.replaceSubscriptionNodes(subscription.id, newRequest.rev, listOf(draft, draft, other), 11)
        assertEquals(2, result.report.inserted)
        assertEquals(1, result.report.unchanged)
        val first = store.nodes.value.single { it.label == "First" }
        val second = store.nodes.value.single { it.label == "Other" }
        assertTrue(store.setFullOutboundTag(first.id, "SecondOutbound"))
        assertTrue(store.beginNodeSelection(second.id, "old-selection"))
        assertTrue(store.beginNodeSelection(first.id, "new-selection"))
        assertFalse(store.commitSelectedNode(second.id, "old-selection"))
        assertTrue(store.commitSelectedNode(first.id, "new-selection"))
        assertFalse(store.commitSelectedNode(first.id, "new-selection"))
        assertEquals("NODE_ACTIVE", errorCode { store.deleteNode(first.id) })
        reopen()
        assertEquals(first.id, store.readSettings().selectedNodeId)
        assertEquals("SecondOutbound", store.readNode(first.id)?.fullOutboundTag)

        val change = store.beginSubscriptionRefresh(subscription.id)
        val changedDraft = draft.copy(label = "Updated", payload = "new original".encodeToByteArray())
        val same = store.replaceSubscriptionNodes(subscription.id, change.rev, listOf(changedDraft, other), 12)
        assertEquals(0, same.report.inserted)
        assertEquals("SecondOutbound", store.readNode(first.id)?.fullOutboundTag)
        assertArrayEquals(changedDraft.payload, store.readNode(first.id)?.payload)
        assertEquals("Updated", store.readNode(first.id)?.label)

        val remove = store.beginSubscriptionRefresh(subscription.id)
        assertTrue(store.replaceSubscriptionNodes(subscription.id, remove.rev, listOf(other), 13).keptSelectedSnapshot)
        assertNull(store.readNode(first.id)?.sourceId)
        assertEquals("SecondOutbound", store.readNode(first.id)?.fullOutboundTag)
        assertEquals(first.id, store.readSettings().selectedNodeId)
        assertTrue(store.deleteSubscription(subscription.id).deleted)
        assertNull(store.readNode(second.id))
        assertTrue(store.deleteNode(first.id, allowSelected = true))
        assertNull(store.readSettings().selectedNodeId)
    }

    @Test
    fun singletonDocumentRetainsTagButArrayChangesKeepSelectedSnapshot() = runBlocking {
        val repo = ConfigRepository(store)
        val source = repo.registerSubscription("https://config.example/document")
        fun document(tag: String) = """{"outbounds":[{"tag":"$tag","protocol":"socks","settings":{"address":"127.0.0.1","port":1080}}]}"""
        suspend fun refresh(text: String) = repo.commitRefresh(source.id, store.beginSubscriptionRefresh(source.id).rev, ConfigImporter.parse(text))
        refresh(document("chosen"))
        val id = store.nodes.value.single().id
        store.setFullOutboundTag(id,"chosen")
        store.beginNodeSelection(id,"sel")
        store.commitSelectedNode(id,"sel")
        val changed = refresh(document("replacement"))
        assertFalse(changed.keptSelectedSnapshot)
        assertEquals(store.nodes.value.single().id, changed.changedNodeId)
        assertEquals("FULL_OUTBOUND_TAG_INVALID",changed.report.issues.single().code)
        assertEquals(id,store.nodes.value.single().id)
        assertEquals(id,store.readSettings().selectedNodeId)
        assertEquals("chosen",store.readNode(id)?.fullOutboundTag)
        val binding = ModeBinding(12102,"user","pass","cert","key")
        assertEquals("NO_PROXY_EGRESS",(repo.compileMode(id,RouteMode.FULL,binding) as CompileResult.Failure).code)
        assertTrue(repo.compileMode(id,RouteMode.RULES,binding) is CompileResult.Success)
        assertTrue(refresh("corrupt").report.issues.isNotEmpty())
        assertEquals(document("replacement"),store.readNode(id)?.payload?.decodeToString())
        assertTrue(refresh("[" + document("array") + "]").keptSelectedSnapshot)
        assertNull(store.readNode(id)?.sourceId)
        val arrayId = store.nodes.value.single { it.sourceId == source.id }.id
        assertFalse(refresh(document("new-doc")).keptSelectedSnapshot)
        assertNull(store.readNode(arrayId))
        val newId = store.nodes.value.single { it.sourceId == source.id }.id
        store.updateSubscription(source.id,"renamed","https://other.example/document")
        refresh(document("other-source"))
        assertNull(store.readNode(newId))
    }

    @Test
    fun pinnedNodesSurviveRestartAndRequireExplicitReplacement() = runBlocking {
        val profile = store.createProfile("Work")
        val entries = store.createEntry("Site", "https://example.com", profile.id, RouteMode.FULL)
        store.importNodes(listOf(NodeDraft("A", 4, byteArrayOf(1)), NodeDraft("B", 4, byteArrayOf(2))))
        val nodes = store.nodes.value.associate { it.label to it.id }
        val a = nodes.getValue("A")
        val b = nodes.getValue("B")
        store.setProfileProxy(profile.id, a)
        reopen()
        assertEquals(a, store.readEntry(entries.id)?.profile?.pinnedNodeId)
        assertEquals("NODE_IN_USE", errorCode { store.deleteNode(a, allowSelected = true) })
        assertTrue(store.rebindAndDeleteNode(a, b))
        assertEquals(b, store.readEntry(entries.id)?.profile?.pinnedNodeId)
        assertNull(store.readNode(a))
        store.setProfileProxy(profile.id, null)
        assertTrue(store.deleteNode(b))
        assertNull(store.readEntry(entries.id)?.profile?.pinnedNodeId)
    }

    @Test
    fun removedSubscriptionPeerDoesNotResolvePinnedProfilesByNameOrDefaultSnapshot() = runBlocking {
        val profile = store.createProfile("Fixed")
        val repo = ConfigRepository(store)
        val sub = repo.registerSubscription("https://config.example/peers")
        suspend fun refresh(port: Int) = repo.commitRefresh(sub.id, store.beginSubscriptionRefresh(sub.id).rev,
            ConfigImporter.parse("socks://example.com:$port#SameName"))
        refresh(1080)
        val old = store.nodes.value.single().id
        store.beginNodeSelection(old,"selected")
        assertTrue(store.commitSelectedNode(old,"selected"))
        store.setProfileProxy(profile.id,old)
        refresh(1090)
        val pin = store.profiles.value.single { it.id == profile.id }.pinnedNodeId
        assertNotNull("Missing fixed node must not become follow-default", pin)
        assertFalse(store.nodes.value.any { it.id == pin })
        assertNotNull(store.readNode(old))
    }

    @Test
    fun schemaOneMigrationDoesNotGuessExistingSubscriptionShape() {
        val fixture = "migration-${UUID.randomUUID()}.db"
        try {
            context.openOrCreateDatabase(fixture, Context.MODE_PRIVATE,null).use { db ->
                db.execSQL("CREATE TABLE profiles (id TEXT PRIMARY KEY, name TEXT, storage_key TEXT, state TEXT)")
                db.execSQL("INSERT INTO profiles VALUES ('account','work','keep-this-key','ACTIVE')")
                db.execSQL("CREATE TABLE subscriptions (id TEXT PRIMARY KEY, rev INTEGER)")
                db.execSQL("INSERT INTO subscriptions VALUES ('old', 42)")
                db.version = 1
            }
            LibraryDatabase(context,fixture).use { helper ->
                val db = helper.writableDatabase
                assertEquals(3,db.version)
                db.rawQuery("SELECT $PROFILE_COLUMNS FROM profiles WHERE id='account'",null).use {
                    assertTrue(it.moveToFirst())
                    assertNull(it.accountProfile().pinnedNodeId)
                    assertEquals("keep-this-key",it.accountProfile().storageKey)
                }
                db.rawQuery("SELECT rev,singleton_document FROM subscriptions WHERE id = 'old'",null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals(42,it.getInt(0))
                    assertEquals(0,it.getInt(1))
                }
            }
        } finally { context.deleteDatabase(fixture) }
    }

    private suspend fun reopen() {
        store.close()
        store = LibraryStore(context, dbName)
        store.initialize()
    }

    private fun <T> inspectDb(block: SQLiteDatabase.() -> T): T =
        context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null).use { it.block() }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private suspend fun errorCode(action: suspend () -> Unit): String? {
        return try {
            action()
            null
        } catch (exception: StoreException) {
            exception.code
        }
    }
}
