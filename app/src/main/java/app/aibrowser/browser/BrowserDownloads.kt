package app.aibrowser.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.mozilla.geckoview.WebResponse

/** Exports the engine's response stream; never requests the URL through another client. */
internal class BrowserDownloads(private val scope: CoroutineScope, private val notify: (String) -> Unit) {
    private var body: InputStream? = null
    private var dialog: AlertDialog? = null
    private var writer: Job? = null

    fun offer(window: Activity, response: WebResponse, canSave: () -> Boolean) {
        val stream = response.body ?: return
        if (body != null || !canSave()) {
            runCatching { stream.close() }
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
        body = stream
        dialog = AlertDialog.Builder(window)
            .setTitle("保存到系统下载目录？")
            .setMessage(name)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                if (canSave()) {
                    writer = scope.launch {
                        try {
                            runInterruptible(Dispatchers.IO) { save(window, stream, name, mime) }
                            notify("已保存到系统下载目录")
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            notify("下载未完成，请重试")
                        } finally {
                            if (body === stream) {
                                body = null
                                writer = null
                            }
                            runCatching { stream.close() }
                        }
                    }
                }
            }
            .setOnDismissListener {
                if (body === stream) {
                    dialog = null
                    if (writer == null) cancel()
                }
            }
            .show()
    }

    fun cancel() {
        val stream = body
        body = null
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        writer?.cancel()
        writer = null
        runCatching { stream?.close() }
    }

    private fun save(window: Activity, stream: InputStream, name: String, mime: String) {
        val resolver = window.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Cannot create download")
        var published = false
        try {
            val output = resolver.openOutputStream(item) ?: throw IOException("Cannot open download")
            output.use {
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                    val read = stream.read(buffer)
                    if (read < 0) break
                    it.write(buffer, 0, read)
                }
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            published = resolver.update(item, values, null, null) == 1
            if (!published) throw IOException("Cannot publish download")
        } finally {
            if (!published) resolver.delete(item, null, null)
        }
    }
}
