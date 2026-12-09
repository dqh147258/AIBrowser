package app.aibrowser.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.mozilla.geckoview.WebResponse

/** Saves the original, already routed response after Android grants access to a directory. */
internal class BrowserDownloads(
    private val context: Context,
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit,
) {
    private class Download(
        val body: InputStream,
        val name: String,
        val mime: String,
        val requestCode: Int,
        var choosing: Boolean = false,
        var writer: Job? = null,
        var source: ResponseSource? = null,
    )

    private var pending: Download? = null
    private var nextCode = 32_768

    fun offer(response: WebResponse) {
        val stream = response.body ?: return
        if (pending != null || nextCode > 65_535) {
            scope.launch(Dispatchers.IO) { runCatching { stream.close() } }
            notify("请等待当前下载完成后重试")
            return
        }
        val declaredType = response.headers["Content-Type"]?.substringBefore(';')?.trim()
            ?.takeUnless { it.isEmpty() || it.equals("application/octet-stream", ignoreCase = true) }
        val guessed = URLUtil.guessFileName(response.uri, response.headers["Content-Disposition"], declaredType)
        val name = guessed.substringAfterLast('/').substringAfterLast('\\')
            .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
            .trim().trim('.').take(110).ifBlank { "download" }
        val mime = declaredType ?: MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        pending = Download(stream, name, mime, nextCode++)
    }

    fun showPicker(activity: BrowserActivity) {
        val download = pending ?: return
        if (download.choosing || download.writer != null) return
        download.choosing = true
        if (!activity.showDocumentPicker(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), download.requestCode)) {
            cancel()
            notify("设备没有可用的文件夹选择器")
        }
    }

    fun completeFromPicker(code: Int, result: Int, data: Intent?) {
        val download = pending ?: return
        if (code != download.requestCode || !download.choosing) return
        download.choosing = false
        val tree = data?.data
        if (result != Activity.RESULT_OK || tree?.scheme != "content" ||
            !DocumentsContract.isTreeUri(tree)
        ) {
            cancel()
            return
        }
        try {
            val source = ResponseSource { saved ->
                scope.launch {
                    if (pending !== download) return@launch
                    cancel()
                    notify(if (saved) "已保存到所选文件夹" else "下载未完成，请检查文件夹写入权限或重试")
                }
            }
            download.source = source
            // The service keeps its own temporary tree grant until the provider has finished.
            val save = Intent(context, DownloadSaveService::class.java)
                .setData(tree)
                .addFlags(data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION))
                .putExtra(DownloadSaveService.NAME, download.name)
                .putExtra(DownloadSaveService.MIME, download.mime)
                .putExtras(Bundle().apply { putBinder(DownloadSaveService.SOURCE, source) })
            checkNotNull(context.startService(save))
            download.writer = scope.launch(Dispatchers.IO) {
                try {
                    runInterruptible { source.write(download.body) }
                } catch (_: Exception) {
                    // The reliable pipe reports the failure to the provider writer.
                } finally {
                    runCatching { download.body.close() }
                }
            }
        } catch (_: Exception) {
            cancel()
            notify("无法保存到所选文件夹")
        }
    }

    fun cancelPicker() {
        if (pending?.writer == null) cancel()
    }

    fun cancel() {
        val download = pending ?: return
        pending = null
        // Signal failure before closing the response, which may otherwise make read() return EOF.
        download.source?.cancel()
        download.writer?.cancel()
        scope.launch(Dispatchers.IO) { runCatching { download.body.close() } }
    }

    private class ResponseSource(private val onFinished: (Boolean) -> Unit) : IDownloadSource.Stub() {
        private val pipe = ParcelFileDescriptor.createReliablePipe()
        private var reader: ParcelFileDescriptor? = pipe[0]
        private val writer = pipe[1]

        // AIDL moves the returned descriptor into the save service.
        @Synchronized
        override fun open(): ParcelFileDescriptor = checkNotNull(reader).also { reader = null }

        override fun finished(saved: Boolean) = onFinished(saved)

        fun write(body: InputStream) {
            var complete = false
            val output = ParcelFileDescriptor.AutoCloseOutputStream(writer)
            try {
                body.copyTo(output, 64 * 1024)
                complete = true
            } finally {
                synchronized(writer) {
                    if (!complete) runCatching { writer.closeWithError("Download interrupted") }
                    output.close()
                }
            }
        }

        @Synchronized
        fun cancel() {
            synchronized(writer) { runCatching { writer.closeWithError("Download canceled") } }
            runCatching { reader?.close() }
            reader = null
        }
    }
}
