package app.aibrowser

import android.app.Application
import android.content.Context
import android.os.Process
import app.aibrowser.browser.BrowserProcessVerifier
import app.aibrowser.browser.ProfileFiles
import app.aibrowser.fence.NetworkFence
import app.aibrowser.proxy.config.ConfigRepository
import app.aibrowser.proxy.runtime.ProxyCoordinator
import app.aibrowser.store.LibraryStore
import app.aibrowser.store.StoreException

class AIBrowserApplication : Application() {
    val store by lazy { LibraryStore(this) }
    val coordinator by lazy { ProxyCoordinator(this, store, BrowserProcessVerifier(this)) }
    val configRepository by lazy { ConfigRepository(store) }

    internal suspend fun deleteProfile(id: String) = coordinator.withBrowserIdle {
        val profile = store.profiles.value.firstOrNull { it.id == id } ?: throw StoreException("PROFILE_NOT_FOUND")
        ProfileFiles.clearForDeletion(this, profile.storageKey) { store.beginDeleteProfile(id) }
        store.finishDeleteProfile(id)
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        val process = getProcessName()
        val main = base.packageName
        if (process == main || process == "$main:fullCore" || process == "$main:rulesCore") return
        val passed = NetworkFence.installAndVerify(Process.isIsolated())
        // BrowserActivity can display a local error. It checks the cached verdict before creating Gecko.
        if (!passed && process != "$main:browser") {
            // Nothing in an unguarded engine process may run after this point.
            Process.killProcess(Process.myPid())
            throw IllegalStateException("FENCE_UNAVAILABLE")
        }
    }
}
