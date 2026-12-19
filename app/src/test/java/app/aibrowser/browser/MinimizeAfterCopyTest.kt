package app.aibrowser.browser

import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinimizeAfterCopyTest {
    @Test fun onlyOneRequestResumesAfterCopyCompletes() = runBlocking {
        val copy = Job()
        var notices = 0
        var retries = 0
        val pending = MinimizeAfterCopy(this) { notices++ }
        assertFalse(pending.defer(null) { retries++ })
        repeat(2) { assertTrue(pending.defer(copy) { retries++ }) }
        yield()
        assertEquals(1, notices)
        assertEquals(0, retries)
        copy.complete()
        yield()
        assertEquals(1, retries)
    }

    @Test fun leavingWindowPreservesCopyAndCancelledCopyNeverMinimizes() = runBlocking {
        val copy = Job()
        val pending = MinimizeAfterCopy(this) {}
        assertTrue(pending.defer(copy) { error("Old window minimized") })
        yield()
        pending.cancel()
        assertTrue(copy.isActive)
        copy.complete()
        val next = Job()
        assertTrue(pending.defer(next) { error("Cancelled copy minimized") })
        yield()
        next.cancel()
        yield()
    }
}
