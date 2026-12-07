package app.aibrowser.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aibrowser.model.BrowserLaunch
import app.aibrowser.model.BrowserLease
import app.aibrowser.model.RouteMode
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserProfileTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun profileLockBlocksCleanupAndOtherProfilesRemainIntact() {
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        try {
            val secondData = ProfileFiles.open(context, second).use { profile ->
                File(profile.directory, "cookie-fixture").apply { writeText("second") }
            }
            ProfileFiles.open(context, first).use { profile ->
                File(profile.directory, "cookie-fixture").writeText("first")
                assertFalse(ProfileFiles.isUnlocked(context, first))
                assertEquals("PROFILE_BUSY", assertThrows(BrowserFailure::class.java) {
                    ProfileFiles.clear(context, first)
                }.code)
                assertTrue(File(profile.directory, "cookie-fixture").isFile)
            }
            assertTrue(ProfileFiles.isUnlocked(context, first))
            ProfileFiles.clear(context, first)
            assertFalse(File(context.filesDir, "profiles/$first").exists())
            assertEquals("second", secondData.readText())
        } finally {
            ProfileFiles.clear(context, first)
            ProfileFiles.clear(context, second)
        }
    }

    @Test
    fun cleanupDoesNotFollowSymbolicLinks() {
        val storageKey = UUID.randomUUID().toString()
        val outside = File.createTempFile("outside-", ".fixture", context.filesDir)
        try {
            ProfileFiles.open(context, storageKey).use { profile ->
                Files.createSymbolicLink(profile.directory.toPath().resolve("link"), outside.toPath())
            }
            assertEquals("INVALID_INPUT", assertThrows(BrowserFailure::class.java) {
                ProfileFiles.clear(context, "../${outside.name}")
            }.code)
            ProfileFiles.clear(context, storageKey)
            assertTrue(outside.exists())
        } finally {
            outside.delete()
            ProfileFiles.clear(context, storageKey)
        }
    }

    @Test
    fun policyDigestRequiresExactConfigurationAndValidPrivateSocket() {
        val launch = fixture()
        val policy = BrowserPolicy.write(context, launch)
        try {
            assertTrue(BrowserPolicy.readDigest(context, launch)?.matches(Regex("[0-9a-f]{64}")) == true)
            val config = policy.readText()
            assertTrue(config.contains("file://"))
            assertTrue(config.contains("network.proxy.failover_direct: false"))
            assertTrue(config.contains("media.peerconnection.enabled: false"))
            assertTrue(config.contains(launch.storageKey))
            policy.appendText("  network.proxy.type: 0\n")
            assertNull(BrowserPolicy.readDigest(context, launch))
            assertFalse(BrowserPolicy.isValid(context, launch.copy(socketPath = "/tmp/proxy.sock")))
            assertFalse(BrowserPolicy.isValid(context, launch.copy(startUrl = BrowserPolicy.PROBE_URL)))
        } finally {
            BrowserPolicy.clean(context, launch)
        }
        assertNull(BrowserPolicy.readDigest(context, launch))
    }

    private fun fixture(): BrowserLaunch {
        val nonce = UUID.randomUUID().toString()
        val socket = File(context.noBackupFilesDir, "s/${nonce.replace("-", "").take(24)}")
        return BrowserLaunch(
            BrowserLease(nonce, UUID.randomUUID().toString(), UUID.randomUUID().toString(), RouteMode.FULL),
            socket.path,
            UUID.randomUUID().toString(),
            "https://test.invalid/",
        )
    }
}
