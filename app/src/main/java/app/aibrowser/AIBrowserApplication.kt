package app.aibrowser

import android.app.Application
import android.content.Context
import android.os.Process
import app.aibrowser.browser.BrowserProcessVerifier
import app.aibrowser.fence.NetworkFence
import app.aibrowser.proxy.config.ConfigRepository
import app.aibrowser.proxy.runtime.ProxyCoordinator
import app.aibrowser.store.LibraryStore

class AIBrowserApplication : Application() {
    val store by lazy { LibraryStore(this) }
    val coordinator by lazy { ProxyCoordinator(this, store, BrowserProcessVerifier(this)) }
    val configRepository by lazy { ConfigRepository(store) }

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
