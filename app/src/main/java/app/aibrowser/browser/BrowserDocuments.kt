package app.aibrowser.browser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import kotlin.coroutines.coroutineContext

internal class BrowserDocuments(
    private val context: Context,
    private val scope: CoroutineScope,
    private val window: () -> BrowserActivity?,
) {
    private var pending: Request? = null
    private var nextRequestCode = 1_000

    fun request(
        session: GeckoSession,
        prompt: PromptDelegate.FilePrompt,
    ): GeckoResult<PromptDelegate.PromptResponse> {
        val activity = window()
        if (activity == null || pending != null || nextRequestCode > 65_535 ||
            prompt.type == PromptDelegate.FilePrompt.Type.FOLDER
        ) {
            return GeckoResult.fromValue(prompt.dismiss())
        }
        val result = GeckoResult<PromptDelegate.PromptResponse>()
        val request = Request(session, prompt, result, nextRequestCode++)
        pending = request
        prompt.delegate = object : PromptDelegate.PromptInstanceDelegate {
            override fun onPromptDismiss(base: PromptDelegate.BasePrompt) {
                if (pending === request) cancel(session)
            }
        }
        val mimeTypes = prompt.mimeTypes.orEmpty().filter { '/' in it && !it.any(Char::isISOControl) }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            type = mimeTypes.singleOrNull() ?: "*/*"
            if (mimeTypes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE)
        }
        if (!activity.showDocumentPicker(intent, request.requestCode)) cancel(session)
        return result
    }

    fun completeFromPicker(requestCode: Int, resultCode: Int, data: Intent?) {
        val request = pending ?: return
        if (request.requestCode != requestCode || request.selection != null) return
        if (resultCode != Activity.RESULT_OK || data == null) {
            cancel(request.session)
            return
        }
        val candidates = data.clipData?.let { clip -> List(clip.itemCount) { clip.getItemAt(it).uri } }
            ?: listOfNotNull(data.data)
        val uris = candidates.filterNotNull().distinct().filter { uri ->
            uri.scheme == "content" && DocumentsContract.isDocumentUri(context, uri)
        }
        if (uris.isEmpty()) {
            cancel(request.session)
        } else {
            request.selection = if (request.prompt.type == PromptDelegate.FilePrompt.Type.SINGLE) uris.take(1) else uris
        }
    }

    fun deliver(root: Path, session: GeckoSession, canDeliver: () -> Boolean) {
        val request = pending ?: return
        if (request.session !== session || !canDeliver()) return
        val selection = request.selection ?: return
        request.local?.let {
            finish(request, it)
            return
        }
        if (request.copying != null) return
        request.copying = scope.launch {
            val local = try {
                withContext(Dispatchers.IO) { copySelection(root, selection) }
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                cancel(session)
                return@launch
            }
            request.copying = null
            if (pending !== request) return@launch
            request.local = local
            if (canDeliver()) finish(request, local)
        }
    }

    fun cancel(session: GeckoSession? = null) {
        val request = pending ?: return
        if (session != null && session !== request.session) return
        pending = null
        request.copying?.cancel()
        if (!request.prompt.isComplete) request.result.complete(request.prompt.dismiss())
    }

    private fun finish(request: Request, files: Array<Uri>) {
        if (pending !== request) return
        pending = null
        if (request.prompt.isComplete) return
        val response = runCatching { request.prompt.confirm(context, files) }
            .getOrElse { request.prompt.dismiss() }
        request.result.complete(response)
    }

    private suspend fun copySelection(root: Path, uris: List<Uri>): Array<Uri> {
        val destination = root.resolve(UUID.randomUUID().toString())
        try {
            Files.createDirectories(destination)
            return uris.mapIndexed { index, uri ->
                coroutineContext.ensureActive()
                val item = Files.createDirectory(destination.resolve(index.toString())).resolve(fileName(uri))
                val source = context.contentResolver.openInputStream(uri) ?: throw BrowserFailure("INVALID_INPUT")
                source.use { input ->
                    Files.newOutputStream(item).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                Uri.fromFile(item.toFile())
            }.toTypedArray()
        } catch (error: Exception) {
            runCatching { deleteTree(destination) }
            throw error
        }
    }

    private fun fileName(uri: Uri): String {
        val original = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }.orEmpty()
        val safe = original.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }
            .joinToString("").trim().take(100)
        return safe.takeUnless { it in setOf("", ".", "..") } ?: "attachment"
    }

    private class Request(
        val session: GeckoSession,
        val prompt: PromptDelegate.FilePrompt,
        val result: GeckoResult<PromptDelegate.PromptResponse>,
        val requestCode: Int,
        var selection: List<Uri>? = null,
        var local: Array<Uri>? = null,
        var copying: Job? = null,
    )
}
