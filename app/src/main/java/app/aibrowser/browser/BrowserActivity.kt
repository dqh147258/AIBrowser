package app.aibrowser.browser

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowCompat
import androidx.activity.OnBackPressedCallback
import app.aibrowser.fence.NetworkFence
import app.aibrowser.model.BrowserLaunch
import app.aibrowser.model.RouteMode
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

class BrowserActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted && host?.closingOrFailed == false) BrowserSessionService.refreshNotification()
    }

    private var host: BrowserSessionHost? = null
    private var browserView: GeckoView? = null
    private var siteFullscreen = false
    private lateinit var chrome: BrowserChrome

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        chrome = BrowserChrome(
            this,
            onClose = ::closeWindow,
            onMinimize = { host?.minimize(this) },
            onReload = { host?.reloadPage() },
            onRetry = { host?.retry() },
        )
        setContentView(chrome.root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (chrome.dismissMenu()) return
                if (host?.closingOrFailed != false) closeWindow()
                else if (host?.navigatesBack() != true) moveTaskToBack(true)
            }
        })
        val launch = launchSnapshot()
        if (launch == null || !BrowserPolicy.isValid(this, launch)) {
            chrome.showError("STALE_LEASE")
            return
        }
        if (Application.getProcessName() != "$packageName:browser" || Process.isIsolated() ||
            !NetworkFence.installAndVerify(false)
        ) {
            chrome.showError("FENCE_UNAVAILABLE")
            return
        }
        val existing = activeHost
        if (state != null && existing == null) {
            setResult(
                Activity.RESULT_FIRST_USER,
                Intent().putExtra(EXTRA_RECOVER_ENTRY, launch.lease.entryId),
            )
            finish()
            return
        }
        if (existing != null && (existing.launch != launch || existing.closingOrFailed)) {
            chrome.showError("PROFILE_BUSY")
            return
        }
        val profileName = intent.getStringExtra(EXTRA_PROFILE_NAME)?.take(160)
        host = (existing ?: BrowserSessionHost(applicationContext, launch, profileName).also { activeHost = it })
            .also { it.attach(this) }
    }

    override fun onPostResume() {
        super.onPostResume()
        if (Build.VERSION.SDK_INT < 33 || host?.closingOrFailed != false) return
        val prefs = getSharedPreferences("browser_notifications", MODE_PRIVATE)
        val permission = android.Manifest.permission.POST_NOTIFICATIONS
        if (!prefs.getBoolean("requested", false) && checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("requested", true).apply()
            notificationPermission.launch(permission)
        }
    }

    override fun onStart() {
        super.onStart()
        host?.setVisible(this, true)
    }

    override fun onStop() {
        host?.setVisible(this, false)
        super.onStop()
    }

    override fun onDestroy() {
        chrome.dismissMenu()
        val session = host
        session?.detach(this)
        host = null
        super.onDestroy()
        if (isFinishing && session == null && activeHost == null &&
            Application.getProcessName() == "$packageName:browser"
        ) {
            Process.killProcess(Process.myPid())
        }
    }

    @Deprecated("Used for Gecko file prompt results across Activity recreation")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        host?.selectedDocuments(requestCode, resultCode, data)
    }

    @Suppress("DEPRECATION")
    internal fun showDocumentPicker(intent: Intent, requestCode: Int): Boolean = try {
        startActivityForResult(intent, requestCode)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    internal fun attachGecko(session: GeckoSession) {
        val gecko = browserView ?: GeckoView(this).apply {
            setViewBackend(GeckoView.BACKEND_TEXTURE_VIEW)
            setAutofillEnabled(false)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            visibility = View.INVISIBLE
            chrome.contentHost.addView(this, 0, FrameLayout.LayoutParams(-1, -1))
            browserView = this
        }
        if (gecko.session !== session) {
            gecko.releaseSession()
            gecko.setSession(session)
        }
    }

    internal fun detachGecko(session: GeckoSession? = null) {
        val gecko = browserView ?: return
        if (session == null || gecko.session === session) gecko.releaseSession()
    }

    internal fun postUi(action: () -> Unit) {
        chrome.postUi(action)
    }

    internal fun setSiteFullscreen(enabled: Boolean) {
        if (siteFullscreen == enabled) return
        siteFullscreen = enabled
        val controller = WindowCompat.getInsetsController(window, chrome.root)
        if (enabled) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else controller.show(WindowInsetsCompat.Type.systemBars())
    }

    internal fun pageProgress(value: Int?) = chrome.pageProgress(value)

    internal fun render(
        title: String,
        profileName: String?,
        nodeLabel: String,
        mode: RouteMode,
        mask: Boolean,
        phase: String,
        code: String,
        notice: String,
        retryable: Boolean,
        canMinimize: Boolean,
    ) {
        chrome.render(title, profileName, nodeLabel, mode, mask, phase, code, notice, retryable, canMinimize, browserView)
    }

    private fun closeWindow() {
        host?.end() ?: finish()
    }

    @Suppress("DEPRECATION")
    private fun launchSnapshot(): BrowserLaunch? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_LAUNCH, BrowserLaunch::class.java)
        else intent.getParcelableExtra<BrowserLaunch>(EXTRA_LAUNCH)
    }.getOrNull()

    companion object {
        const val EXTRA_LAUNCH = "launch"
        const val EXTRA_PROFILE_NAME = "profileName"
        const val EXTRA_RECOVER_ENTRY = "recover_entry"
        const val EXTRA_CLOSED_LEASE = "closed_lease"
        internal var activeHost: BrowserSessionHost? = null
            private set
    }
}
