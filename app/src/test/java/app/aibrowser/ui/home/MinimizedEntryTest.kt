package app.aibrowser.ui.home

import app.aibrowser.model.AccountProfile
import app.aibrowser.model.AppEntry
import app.aibrowser.model.EntryWithProfile
import app.aibrowser.model.ModeState
import app.aibrowser.model.NodeSummary
import app.aibrowser.model.ProxyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimizedEntryTest {
    @Test fun onlyTheLiveEntryCanResumeEvenWhenItsProxyIsBlocked() {
        val profile = AccountProfile("p", "Shared", "key")
        val node = NodeSummary("n", null, "Proxy", 5, null)
        val proxy = ProxyState(node.id, "s", ModeState.Blocked("CORE_FAILED"), ModeState.Idle)
        fun status(id: String, minimized: String?) = resolveEntryStatus(
            item = EntryWithProfile(AppEntry(id, "App", "https://example.org/", profile.id, sortOrder = 0), profile),
            proxy = proxy,
            defaultNodeId = node.id,
            nodesById = mapOf(node.id to node),
            openingEntryId = null,
            minimizedEntryId = minimized,
        )

        assertEquals(EntryAvailability.Minimized, status("a", "a").availability)
        assertTrue(status("a", "a").canOpen)
        assertEquals(EntryAvailability.Blocked, status("b", "a").availability)
        assertEquals(EntryAvailability.Blocked, status("a", null).availability)
    }
}
