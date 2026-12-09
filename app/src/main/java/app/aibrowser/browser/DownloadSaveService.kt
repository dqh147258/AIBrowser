package app.aibrowser.browser

import android.app.Service
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the provider call and its URI grant in the main process, independently of Gecko shutdown. */
class DownloadSaveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var transfers = 0
    private var latestStart = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        transfers++
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val request = intent ?: return@withContext
                    val source = IDownloadSource.Stub.asInterface(request.extras?.getBinder(SOURCE))
                        ?: return@withContext
                    val saved = runCatching {
                        source.open().use { pipe ->
                            require(pipe.canDetectErrors())
                            val tree = requireNotNull(request.data)
                            val name = requireNotNull(request.getStringExtra(NAME))
                            val mime = requireNotNull(request.getStringExtra(MIME))
                            saveDocument(contentResolver, tree, name, mime, pipe)
                        }
                    }.isSuccess
                    runCatching { source.finished(saved) }
                }
            } finally {
                if (--transfers == 0) stopSelfResult(latestStart)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    internal companion object {
        const val SOURCE = "source"
        const val NAME = "name"
        const val MIME = "mime"
    }
}

internal fun saveDocument(resolver: ContentResolver, tree: Uri, name: String, mime: String, pipe: ParcelFileDescriptor) {
    val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    val item = DocumentsContract.createDocument(resolver, parent, mime, name) ?: throw IOException("Cannot create download")
    try {
        ParcelFileDescriptor.AutoCloseInputStream(pipe).use { source ->
            val output = resolver.openOutputStream(item) ?: throw IOException("Cannot open download")
            // AutoCloseInputStream checks the reliable pipe status at EOF, including sender death.
            output.use { source.copyTo(it, 64 * 1024) }
        }
    } catch (failure: Exception) {
        DocumentsContract.deleteDocument(resolver, item)
        throw failure
    }
}
