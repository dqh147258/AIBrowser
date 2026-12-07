package app.aibrowser.proxy.runtime

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Process
import kotlinx.coroutines.runBlocking

class BrowserCoordinatorService : Service() {
    private val coordinator = object : IBrowserCoordinator.Stub() {
        override fun registerBrowser(nonce: String, client: IBrowserEvents): Boolean {
            val (uid, pid) = identity() ?: return false
            return runBlocking { ProxyCoordinator.installed?.registerBrowser(nonce, client, uid, pid) == true }
        }

        override fun confirmFence(nonce: String, digest: String, proof: String): Boolean {
            val (uid, pid) = identity() ?: return false
            return runBlocking { ProxyCoordinator.installed?.confirmFence(nonce, digest, proof, uid, pid) == true }
        }

        override fun reportVisible(nonce: String, client: IBinder, seq: Long, visible: Boolean) {
            val (uid, pid) = identity() ?: return
            ProxyCoordinator.installed?.reportBrowserVisible(nonce, client, seq, visible, uid, pid)
        }

        override fun retry(nonce: String) {
            val (uid, pid) = identity() ?: return
            ProxyCoordinator.installed?.retryBrowser(nonce, uid, pid)
        }

        override fun end(nonce: String) {
            val (uid, pid) = identity() ?: return
            ProxyCoordinator.installed?.endBrowser(nonce, uid, pid)
        }
    }

    override fun onBind(intent: Intent): IBinder = coordinator

    private fun identity(): Pair<Int, Int>? {
        val uid = Binder.getCallingUid()
        val pid = Binder.getCallingPid()
        return if (uid == Process.myUid() && pid != Process.myPid()) uid to pid else null
    }
}
