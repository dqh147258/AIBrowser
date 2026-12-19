package app.aibrowser.browser

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.Process
import android.webkit.MimeTypeMap
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import android.provider.OpenableColumns
import java.io.IOException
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

internal fun publiclyReadable(provider: ProviderInfo, path: String): Boolean =
    provider.applicationInfo.uid != Process.myUid() && provider.exported && !provider.forceUriPermissions &&
        provider.readPermission == null &&
        provider.pathPermissions.orEmpty().none { it.readPermission != null && it.match(path) }

internal fun pickerSelection(data: Intent, canRead: (Uri) -> Boolean): List<Uri>? {
    val selection = linkedSetOf<Uri>()
    data.data?.let(selection::add)
    data.clipData?.let { clip ->
        repeat(clip.itemCount) { selection.add(clip.getItemAt(it).uri ?: return null) }
    }
    return selection.toList().takeIf { it.isNotEmpty() && it.all(canRead) }
}

// Finishing the picker owner can revoke temporary URI grants. Only the waiter belongs
// to the current window; the copy itself survives a configuration change.
internal class MinimizeAfterCopy(private val scope: CoroutineScope, private val onWaiting: () -> Unit) {
    private var waiter: Job? = null

    fun defer(copy: Job?, retry: () -> Unit): Boolean {
        if (waiter?.isActive == true) return true
        if (copy == null || copy.isCompleted) return false
        onWaiting()
        waiter = scope.launch {
            copy.join()
            waiter = null
            if (!copy.isCancelled) retry()
        }
        return true
    }

    fun cancel() {
        waiter?.cancel()
        waiter = null
    }
}

internal class BrowserDocuments(
    private val context: Context,
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit,
    private val window: () -> BrowserActivity?,
) {
    private val ownProviders by lazy {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        pm.getPackagesForUid(Process.myUid()).orEmpty().flatMap { name ->
            pm.getPackageInfo(name, PackageManager.GET_PROVIDERS).providers.orEmpty()
                .flatMap { it.authority.orEmpty().split(';') }
        }.toSet()
    }
    private var pending: Request? = null
    val activeCopy: Job? get() = pending?.copying
    private var dialog: AlertDialog? = null
    private var nextRequestCode = 1_000

    fun request(
        session: GeckoSession,
        prompt: PromptDelegate.FilePrompt,
    ): GeckoResult<PromptDelegate.PromptResponse> {
        if (window() == null || pending != null || nextRequestCode >= 32_768 ||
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
        showSources()
        return result
    }

    fun showSources() {
        val request = pending ?: return
        val activity = window() ?: return
        if (request.launched || dialog != null || activity.isFinishing || activity.isDestroyed) return
        val parsed = request.prompt.mimeTypes.orEmpty().map { raw ->
            val value = normalizeType(raw)
            when {
                value.startsWith('.') -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(value.drop(1))
                '/' in value && !value.any(Char::isISOControl) -> value
                else -> null
            }
        }
        val types = parsed.filterNotNull().distinct()
        val fileTypes = if (null in parsed || "*/*" in types) emptyList() else types
        val multiple = request.prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE
        fun files(action: String) = Intent(action).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = fileTypes.singleOrNull() ?: "*/*"
            if (fileTypes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, fileTypes.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        }

        val document = files(Intent.ACTION_OPEN_DOCUMENT)
        val choices = mutableListOf("系统文件" to document)
        var galleryIntent: Intent? = null
        val anyType = types.isEmpty() || "*/*" in types
        val images = anyType || types.any { it.startsWith("image/") }
        val videos = anyType || types.any { it.startsWith("video/") }
        if (images || videos) {
            val visualTypes = types.filter { it.startsWith("image/") || it.startsWith("video/") }
            val media = when {
                !anyType && visualTypes.size == 1 && !visualTypes.single().endsWith("/*") ->
                    PickVisualMedia.SingleMimeType(visualTypes.single())
                images && videos -> PickVisualMedia.ImageAndVideo
                images -> PickVisualMedia.ImageOnly
                else -> PickVisualMedia.VideoOnly
            }
            val spec = PickVisualMediaRequest(media)
            galleryIntent = runCatching {
                if (multiple) PickMultipleVisualMedia().createIntent(activity, spec)
                else PickVisualMedia().createIntent(activity, spec)
            }.getOrNull()
            galleryIntent?.let { choices += "照片和视频" to it }
        }
        val manager = files(Intent.ACTION_GET_CONTENT)
        if (manager.resolveActivity(activity.packageManager) != null) {
            choices += "使用文件管理器选择" to Intent.createChooser(manager, "选择文件管理器")
        }
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (multiple) "选择上传文件（可多选）" else "选择上传文件")
            .setItems(choices.map { it.first }.toTypedArray()) { _, index ->
                request.launched = true
                val intent = choices[index].second
                if (activity.showDocumentPicker(intent, request.requestCode)) {
                    if (intent === galleryIntent) request.galleryTypes = types
                } else if (
                    intent === document || !activity.showDocumentPicker(document, request.requestCode)
                ) {
                    notify("设备没有可用的文件选择器")
                    cancel(request.session)
                }
            }
            .setNegativeButton("取消") { _, _ -> cancel(request.session) }
            .setOnCancelListener { cancel(request.session) }
            .setOnDismissListener { dialog = null }
        dialog = try { builder.show() } catch (_: android.view.WindowManager.BadTokenException) {
            cancel(request.session)
            null
        }
    }

    fun detach() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
    }

    fun completeFromPicker(requestCode: Int, resultCode: Int, data: Intent?) {
        val request = pending ?: return
        if (request.requestCode != requestCode || request.selection != null) return
        if (resultCode != Activity.RESULT_OK || data == null) {
            cancel(request.session)
            return
        }
        val uris = pickerSelection(data, ::canReadSelection)
        if (uris == null) {
            notify("无法读取所选文件，请改用系统文件选择器")
            cancel(request.session)
        } else {
            request.selection = if (request.prompt.type == PromptDelegate.FilePrompt.Type.SINGLE) uris.take(1) else uris
        }
    }

    private fun canReadSelection(uri: Uri): Boolean {
        val authority = uri.authority?.substringAfterLast('@') ?: return false
        if (uri.scheme != "content" || authority.isEmpty() || authority in ownProviders) return false
        if (context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        ) return true
        @Suppress("DEPRECATION")
        val provider = context.packageManager.resolveContentProvider(authority, 0) ?: return false
        // An ungranted picker URI is acceptable only when anyone can read this path.
        return uri.authority == authority && publiclyReadable(provider, uri.path.orEmpty())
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
                withContext(Dispatchers.IO) { copySelection(root, selection, request.galleryTypes) }
            } catch (canceled: CancellationException) {
                throw canceled
            } catch (_: Exception) {
                notify("无法读取所选文件，或文件格式与网页要求不符")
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
        detach()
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

    private suspend fun copySelection(root: Path, uris: List<Uri>, galleryTypes: List<String>?): Array<Uri> {
        val destination = root.resolve(UUID.randomUUID().toString())
        try {
            Files.createDirectories(destination)
            return uris.mapIndexed { index, uri ->
                coroutineContext.ensureActive()
                var name = fileName(uri)
                if (galleryTypes != null) {
                    val map = MimeTypeMap.getSingleton()
                    val extensionType = map.getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                    val mime = context.contentResolver.getType(uri)?.let(::normalizeType)
                        ?.takeUnless { it.isEmpty() || it == "application/octet-stream" } ?: extensionType
                    if (mime != null && galleryTypes.isNotEmpty() && galleryTypes.none { ClipDescription.compareMimeTypes(mime, it) }) {
                        throw IOException("Unsupported media type")
                    }
                    // Photo providers can supply a synthetic JPEG filename even for a PNG stream.
                    if (extensionType != mime) {
                        map.getExtensionFromMimeType(mime)?.let { name = name.substringBeforeLast('.').ifBlank { "attachment" } + "." + it }
                    }
                }
                val item = Files.createDirectory(destination.resolve(index.toString())).resolve(name)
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

    private fun normalizeType(raw: String): String =
        raw.substringBefore(';').trim().lowercase().let { if (it == "image/jpg") "image/jpeg" else it }

    private fun fileName(uri: Uri): String {
        val original = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && it.moveToFirst()) it.getString(column) else null
            }
        }.getOrNull().orEmpty()
        val safe = original.map { if (it == '/' || it == '\\' || it.isISOControl()) '_' else it }
            .joinToString("").trim().take(100)
        return safe.takeUnless { it in setOf("", ".", "..") } ?: "attachment"
    }

    private class Request(
        val session: GeckoSession,
        val prompt: PromptDelegate.FilePrompt,
        val result: GeckoResult<PromptDelegate.PromptResponse>,
        val requestCode: Int,
        var galleryTypes: List<String>? = null,
        var launched: Boolean = false,
        var selection: List<Uri>? = null,
        var local: Array<Uri>? = null,
        var copying: Job? = null,
    )
}
