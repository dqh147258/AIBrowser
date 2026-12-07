package app.aibrowser.browser

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import app.aibrowser.model.BrowserLaunch
import app.aibrowser.proxy.runtime.BrowserFenceVerifier
import app.aibrowser.store.webUrl
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

internal object BrowserPolicy {
    const val PROBE_HOST = "self-check.aibrowser.invalid"
    const val PROBE_URL = "http://$PROBE_HOST/probe"

    fun isValid(context: Context, launch: BrowserLaunch): Boolean {
        val (lease, path, key, url) = launch
        val socketDir = File(context.noBackupFilesDir, "s")
        val expectedPath = File(socketDir, lease.nonce.replace("-", "").take(24)).path
        return isUuid(lease.nonce) && isUuid(lease.entryId) && isUuid(lease.profileId) &&
            isUuid(key) && path == expectedPath && path.toByteArray().size + 1 <= 108 &&
            !Files.isSymbolicLink(socketDir.toPath()) && isRemoteUrl(url)
    }

    fun isRemoteUrl(raw: String): Boolean {
        val url = runCatching { webUrl(raw) }.getOrNull() ?: return false
        val host = Uri.parse(url).host?.trimEnd('.') ?: return false
        return !host.equals(PROBE_HOST, ignoreCase = true)
    }

    fun write(context: Context, launch: BrowserLaunch): File {
        if (!isValid(context, launch)) throw BrowserFailure("STALE_LEASE")
        val file = config(context, launch)
        Files.createDirectories(file.parentFile!!.toPath())
        if (Files.isSymbolicLink(file.parentFile!!.toPath())) throw BrowserFailure("FENCE_UNAVAILABLE")
        Files.write(
            file.toPath(), expected(context, launch), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS,
        )
        return file
    }

    fun readDigest(context: Context, launch: BrowserLaunch): String? = runCatching {
        if (!isValid(context, launch)) return null
        val expected = expected(context, launch)
        val path = config(context, launch).toPath()
        if (Files.isSymbolicLink(path.parent) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ||
            Files.size(path) != expected.size.toLong()
        ) return null
        val current = Files.readAllBytes(path)
        if (!MessageDigest.isEqual(expected, current)) return null
        MessageDigest.getInstance("SHA-256").digest(current).joinToString("") { "%02x".format(it) }
    }.getOrNull()

    fun clean(context: Context, launch: BrowserLaunch) {
        if (isUuid(launch.lease.nonce)) runCatching { Files.deleteIfExists(config(context, launch).toPath()) }
    }

    private fun config(context: Context, launch: BrowserLaunch): File =
        File(context.noBackupFilesDir, "browser-policy/${launch.lease.nonce}.yaml")

    private fun expected(context: Context, launch: BrowserLaunch): ByteArray {
        val cachePath = File(context.filesDir, "profiles/${launch.storageKey}/http-cache").path.replace("'", "''")
        val proxy = Uri.fromFile(File(launch.socketPath)).toString()
        return """
            prefs:
              browser.cache.disk.enable: true
              browser.cache.memory.enable: true
              browser.cache.disk.parent_directory: '$cachePath'
              network.proxy.type: 1
              network.proxy.socks: '$proxy'
              network.proxy.socks_port: 1
              network.proxy.socks_version: 5
              network.proxy.socks5_remote_dns: true
              network.proxy.no_proxies_on: ''
              network.proxy.allow_hijacking_localhost: true
              network.proxy.failover_direct: false
              network.trr.mode: 5
              network.dns.disablePrefetch: true
              network.prefetch-next: false
              network.predictor.enabled: false
              network.http.speculative-parallel-limit: 0
              network.captive-portal-service.enabled: false
              network.connectivity-service.enabled: false
              network.http.http3.enable: false
              media.peerconnection.enabled: false
              security.webauth.webauthn: false
              dom.security.https_first: false
              datareporting.healthreport.uploadEnabled: false
              toolkit.telemetry.enabled: false
              extensions.update.enabled: false
        """.trimIndent().plus("\n").encodeToByteArray()
    }
}

class BrowserProcessVerifier(context: Context) : BrowserFenceVerifier {
    private val context = context.applicationContext
    private val manager = context.getSystemService(ActivityManager::class.java)
    private val processName = "${context.packageName}:browser"

    override fun recognizesBrowser(launch: BrowserLaunch, uid: Int, pid: Int): Boolean =
        uid == Process.myUid() && pid != Process.myPid() && BrowserPolicy.isValid(context, launch) &&
            runCatching {
                manager?.runningAppProcesses?.any {
                    it.uid == uid && it.pid == pid && it.processName == processName
                } == true
            }.getOrDefault(false)

    override fun permitsPeer(launch: BrowserLaunch, browserPid: Int, uid: Int, pid: Int): Boolean =
        pid == browserPid && uid == Process.myUid()

    override fun confirmsPolicy(launch: BrowserLaunch, browserPid: Int, digest: String): Boolean =
        recognizesBrowser(launch, Process.myUid(), browserPid) &&
            BrowserPolicy.readDigest(context, launch) == digest

    override fun hasExited(launch: BrowserLaunch, browserPid: Int?): Boolean {
        if (browserPid != null && !pidHasExited(browserPid)) return false
        val processes = runCatching { manager?.runningAppProcesses }.getOrNull() ?: return false
        if (processes.any { it.processName == processName }) return false
        // Gecko's crash helper can remain cached after its owning runtime and services exit.
        if (retireGeckoCrashHelper(context, processes) ||
            hasGeckoWorkers(context) || !ProfileFiles.isUnlocked(context, launch.storageKey)
        ) return false
        BrowserPolicy.clean(context, launch)
        return true
    }

    private fun pidHasExited(pid: Int): Boolean = try {
        Os.kill(pid, 0)
        false
    } catch (error: ErrnoException) {
        error.errno == OsConstants.ESRCH
    }
}
