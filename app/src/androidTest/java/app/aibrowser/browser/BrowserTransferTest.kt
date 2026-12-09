package app.aibrowser.browser

import android.content.ClipData
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PathPermission
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.PatternMatcher
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrowserTransferTest {
    @Test
    fun ungrantedSelectionRequiresPublicReadAccessToTheSpecificPath() {
        val provider = ProviderInfo().apply {
            applicationInfo = ApplicationInfo().apply { uid = Process.myUid() + 1 }
            exported = true
            pathPermissions = arrayOf(PathPermission("/private", PatternMatcher.PATTERN_PREFIX, "test.READ", null))
        }
        assertTrue(publiclyReadable(provider, "/public/file"))
        assertFalse(publiclyReadable(provider, "/private/file"))
        provider.readPermission = "test.READ"
        assertFalse(publiclyReadable(provider, "/public/file"))
        provider.readPermission = null
        provider.forceUriPermissions = true
        assertFalse(publiclyReadable(provider, "/public/file"))
        provider.forceUriPermissions = false
        provider.exported = false
        assertFalse(publiclyReadable(provider, "/public/file"))
        provider.exported = true
        provider.applicationInfo.uid = Process.myUid()
        assertFalse(publiclyReadable(provider, "/public/file"))
    }

    @Test
    fun oneInvalidItemRejectsTheWholeSelection() {
        val first = Uri.parse("content://example/one")
        val second = Uri.parse("content://example/two")
        val result = Intent().setData(first).apply {
            clipData = ClipData.newRawUri("", first).also { it.addItem(ClipData.Item(second)) }
        }
        assertEquals(listOf(first, second), pickerSelection(result) { true })
        assertNull(pickerSelection(result) { it == first })
        result.clipData!!.addItem(ClipData.Item("text without a URI"))
        assertNull(pickerSelection(result) { true })
    }

    @Test
    fun canceledResponseDeletesFileEvenWhenProviderFinishesCreatingItAfterCancellation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("interrupted-", ".bin", context.cacheDir)
        val created = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val provider = object : DocumentsProvider() {
            override fun onCreate() = true
            override fun queryRoots(projection: Array<out String>?): Cursor = error("unused")
            override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = error("unused")
            override fun queryChildDocuments(parentId: String, projection: Array<out String>?, sort: String?): Cursor = error("unused")
            override fun isChildDocument(parentDocumentId: String, documentId: String) = true
            override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
                created.countDown()
                check(resume.await(10, TimeUnit.SECONDS))
                return "item"
            }
            override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)
            override fun deleteDocument(documentId: String) { check(file.delete()) }
        }
        val authority = "app.aibrowser.test.slow"
        provider.attachInfo(context, ProviderInfo().apply {
            this.authority = authority
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        })
        val pipe = ParcelFileDescriptor.createReliablePipe()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Throwable?> {
                runCatching {
                    saveDocument(ContentResolver.wrap(provider), DocumentsContract.buildTreeDocumentUri(authority, "root"),
                        "download.bin", "application/octet-stream", pipe[0])
                }.exceptionOrNull()
            }
            assertTrue(created.await(10, TimeUnit.SECONDS))
            ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use {
                it.write(byteArrayOf(1, 2, 3))
                pipe[1].closeWithError("Download canceled")
            }
            resume.countDown()
            assertTrue(result.get(10, TimeUnit.SECONDS) is IOException)
            assertFalse(file.exists())
        } finally {
            resume.countDown()
            pipe.forEach { it.close() }
            executor.shutdownNow()
            file.delete()
        }
    }
}
