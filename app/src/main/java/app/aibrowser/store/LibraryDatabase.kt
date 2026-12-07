package app.aibrowser.store

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.aibrowser.model.AccountProfile
import app.aibrowser.model.AppEntry
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProfileState
import app.aibrowser.model.RouteMode
import app.aibrowser.model.Settings
import app.aibrowser.model.SubscriptionSummary
import java.util.UUID

internal class LibraryDatabase(context: Context, name: String) :
    SQLiteOpenHelper(context, name, null, 3) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE profiles (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                storage_key TEXT NOT NULL UNIQUE,
                state TEXT NOT NULL DEFAULT 'ACTIVE' CHECK(state IN ('ACTIVE', 'DELETING')),
                pinned_node_id TEXT CHECK(pinned_node_id IS NULL OR length(pinned_node_id) > 0)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX profiles_pinned_node ON profiles(pinned_node_id)")
        db.execSQL(
            """
            CREATE TABLE entries (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                url TEXT NOT NULL,
                profile_id TEXT NOT NULL REFERENCES profiles(id) ON DELETE RESTRICT,
                mode TEXT NOT NULL DEFAULT 'FULL' CHECK(mode IN ('FULL', 'RULES')),
                sort_order INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX entries_profile ON entries(profile_id)")
        db.execSQL("CREATE INDEX entries_order ON entries(sort_order, id)")
        db.execSQL(
            """
            CREATE TABLE subscriptions (
                id TEXT PRIMARY KEY NOT NULL,
                label TEXT NOT NULL,
                source BLOB NOT NULL,
                last_success_ms INTEGER,
                rev INTEGER NOT NULL CHECK(rev >= 1),
                singleton_document INTEGER NOT NULL DEFAULT 0 CHECK(singleton_document IN (0,1))
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE nodes (
                id TEXT PRIMARY KEY NOT NULL,
                source_id TEXT REFERENCES subscriptions(id) ON DELETE CASCADE,
                label TEXT NOT NULL,
                upstream_type INTEGER NOT NULL,
                payload BLOB NOT NULL,
                full_outbound_tag TEXT,
                fingerprint BLOB NOT NULL,
                UNIQUE(source_id, fingerprint)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX nodes_manual_fingerprint ON nodes(fingerprint) WHERE source_id IS NULL")
        db.execSQL(
            """
            CREATE TABLE settings (
                id INTEGER PRIMARY KEY CHECK(id = 1),
                selected_node_id TEXT REFERENCES nodes(id) ON DELETE RESTRICT,
                seed_version INTEGER NOT NULL,
                next_entry_sort_order INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        // SQLiteOpenHelper runs onCreate and its schema version update in one transaction.
        db.execSQL("INSERT INTO settings (id, seed_version, next_entry_sort_order) VALUES (1, 0, 0)")
        listOf(
            "GPT" to "https://chatgpt.com/",
            "Gemini" to "https://gemini.google.com/",
        ).forEachIndexed { index, (name, url) ->
            val profile = AccountProfile(newId(), name, newId())
            db.insertProfile(profile)
            db.insertEntry(AppEntry(newId(), name, url, profile.id, sortOrder = index.toLong()))
        }
        db.execSQL("UPDATE settings SET seed_version = 1, next_entry_sort_order = 2 WHERE id = 1")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion !in 1..2 || newVersion != 3) throw StoreException("STORE_REPAIR_REQUIRED")
        if (oldVersion < 2) {
            // Old snapshots have no proof that their source was a single JSON object.
            db.execSQL("ALTER TABLE subscriptions ADD COLUMN singleton_document INTEGER NOT NULL DEFAULT 0 CHECK(singleton_document IN (0,1))")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE profiles ADD COLUMN pinned_node_id TEXT CHECK(pinned_node_id IS NULL OR length(pinned_node_id) > 0)")
            db.execSQL("CREATE INDEX IF NOT EXISTS profiles_pinned_node ON profiles(pinned_node_id)")
        }
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw StoreException("STORE_REPAIR_REQUIRED")
    }
}

internal const val ENTRY_JOIN = """
    SELECT e.id, e.title, e.url, e.profile_id, e.mode, e.sort_order,
           p.id, p.name, p.storage_key, p.state, p.pinned_node_id
    FROM entries e JOIN profiles p ON p.id = e.profile_id
"""

internal const val NODE_COLUMNS = "id, source_id, label, upstream_type, full_outbound_tag"
internal const val PROFILE_COLUMNS = "id, name, storage_key, state, pinned_node_id"
internal const val SUBSCRIPTION_COLUMNS = "id, label, last_success_ms, rev"

internal fun newId(): String = UUID.randomUUID().toString()

internal inline fun <T> SQLiteDatabase.atomic(block: () -> T): T {
    beginTransactionNonExclusive()
    try {
        val result = block()
        setTransactionSuccessful()
        return result
    } finally {
        endTransaction()
    }
}

internal inline fun <T> Cursor.collect(convert: Cursor.() -> T): List<T> = use {
    buildList { while (moveToNext()) add(convert()) }
}

internal fun Cursor.accountProfile(offset: Int = 0): AccountProfile = AccountProfile(
    getString(offset),
    getString(offset + 1),
    getString(offset + 2),
    readEnum(getString(offset + 3)),
    if (isNull(offset + 4)) null else getString(offset + 4),
)

internal fun Cursor.appEntry(): AppEntry = AppEntry(
    getString(0),
    getString(1),
    getString(2),
    getString(3),
    readEnum<RouteMode>(getString(4)),
    getLong(5),
)

private inline fun <reified T : Enum<T>> readEnum(value: String): T =
    enumValues<T>().firstOrNull { it.name == value } ?: throw StoreException("STORE_REPAIR_REQUIRED")

internal fun Cursor.joinedEntry(): EntryWithProfile = EntryWithProfile(appEntry(), accountProfile(6))

internal fun Cursor.nodeSummary(): NodeSummary = NodeSummary(
    getString(0),
    getString(1),
    getString(2),
    getInt(3),
    getString(4),
)

internal fun Cursor.subscriptionSummary(): SubscriptionSummary = SubscriptionSummary(
    getString(0),
    getString(1),
    if (isNull(2)) null else getLong(2),
    getLong(3),
)

internal fun SQLiteDatabase.selectedSettings(): Settings =
    rawQuery("SELECT selected_node_id, seed_version FROM settings WHERE id = 1", null).use {
        if (!it.moveToFirst()) throw StoreException("STORE_REPAIR_REQUIRED")
        Settings(it.getString(0), it.getInt(1))
    }

internal fun SQLiteDatabase.profile(id: String): AccountProfile? =
    rawQuery("SELECT $PROFILE_COLUMNS FROM profiles WHERE id = ?", arrayOf(id)).use {
        if (it.moveToFirst()) it.accountProfile() else null
    }

internal fun SQLiteDatabase.subscription(id: String): SubscriptionSummary? =
    rawQuery("SELECT $SUBSCRIPTION_COLUMNS FROM subscriptions WHERE id = ?", arrayOf(id)).use {
        if (it.moveToFirst()) it.subscriptionSummary() else null
    }

internal fun SQLiteDatabase.insertProfile(profile: AccountProfile) {
    insertOrThrow(
        "profiles", null, ContentValues(5).apply {
            put("id", profile.id)
            put("name", profile.name)
            put("storage_key", profile.storageKey)
            put("state", profile.state.name)
            if (profile.pinnedNodeId == null) putNull("pinned_node_id")
            else put("pinned_node_id", profile.pinnedNodeId)
        },
    )
}

internal fun entryValues(title: String, url: String, profileId: String, mode: RouteMode) =
    ContentValues(4).apply {
        put("title", title)
        put("url", url)
        put("profile_id", profileId)
        put("mode", mode.name)
    }

internal fun SQLiteDatabase.insertEntry(entry: AppEntry) {
    insertOrThrow(
        "entries", null, entryValues(entry.title, entry.url, entry.profileId, entry.mode).apply {
            put("id", entry.id)
            put("sort_order", entry.sortOrder)
        },
    )
}
