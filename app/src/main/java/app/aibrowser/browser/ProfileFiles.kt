package app.aibrowser.browser

import android.app.ActivityManager
import android.content.Context
import android.os.Process
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

class BrowserFailure(val code: String) : IllegalStateException(code)

object ProfileFiles {
    private val held = mutableSetOf<Path>()

    fun clear(context: Context, storageKey: String) {
        clearLocked(context, storageKey) {}
    }

    internal suspend fun clearForDeletion(context: Context, storageKey: String, markDeleting: suspend () -> Unit) {
        clearLocked(context, storageKey) { markDeleting() }
    }

    private inline fun clearLocked(context: Context, storageKey: String, beforeClear: () -> Unit) {
        val directory = profilePath(context, storageKey)
        withLock(context, storageKey) {
            if (hasGeckoWorkers(context)) throw BrowserFailure("PROFILE_BUSY")
            beforeClear()
            try {
                deleteTree(directory)
            } catch (_: IOException) {
                throw BrowserFailure("PROFILE_BUSY")
            }
        }
    }

    internal fun open(context: Context, storageKey: String): ProfileHandle {
        val directory = profilePath(context, storageKey)
        val lock = lock(context, storageKey)
        try {
            if (hasGeckoWorkers(context)) throw BrowserFailure("PROFILE_BUSY")
            ensureDirectory(directory)
            ensureDirectory(directory.resolve("http-cache"))
            val uploads = directory.resolve("aibrowser-uploads")
            deleteTree(uploads)
            return ProfileHandle(directory.toFile(), uploads, lock)
        } catch (error: Exception) {
            lock.close()
            throw if (error is BrowserFailure) error else BrowserFailure("PROFILE_BUSY")
        }
    }

    internal fun isUnlocked(context: Context, storageKey: String): Boolean =
        runCatching { withLock(context, storageKey) { true } }.getOrDefault(false)

    private fun profilePath(context: Context, storageKey: String): Path {
        if (!isUuid(storageKey)) throw BrowserFailure("INVALID_INPUT")
        val root = context.filesDir.toPath().resolve("profiles")
        ensureDirectory(root)
        return root.resolve(storageKey).also {
            if (Files.isSymbolicLink(it)) throw BrowserFailure("PROFILE_BUSY")
        }
    }

    private inline fun <T> withLock(context: Context, storageKey: String, block: () -> T): T =
        lock(context, storageKey).use { block() }

    private fun lock(context: Context, storageKey: String): ProfileLock {
        if (!isUuid(storageKey)) throw BrowserFailure("INVALID_INPUT")
        val root = context.noBackupFilesDir.toPath().resolve("profile-locks")
        ensureDirectory(root)
        val file = root.resolve("$storageKey.lock")
        synchronized(held) {
            if (!held.add(file)) throw BrowserFailure("PROFILE_BUSY")
        }
        try {
            val channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
            try {
                val acquired = channel.tryLock() ?: throw BrowserFailure("PROFILE_BUSY")
                return ProfileLock(channel, acquired) { synchronized(held) { held.remove(file) } }
            } catch (error: Exception) {
                channel.close()
                throw error
            }
        } catch (_: Exception) {
            synchronized(held) { held.remove(file) }
            throw BrowserFailure("PROFILE_BUSY")
        }
    }

    private fun ensureDirectory(path: Path) {
        try {
            Files.createDirectories(path)
            if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw BrowserFailure("PROFILE_BUSY")
        } catch (_: IOException) {
            throw BrowserFailure("PROFILE_BUSY")
        }
    }
}

internal class ProfileHandle(
    val directory: File,
    val uploads: Path,
    private val lock: Closeable,
) : Closeable {
    override fun close() = lock.close()
}

private class ProfileLock(
    private val channel: FileChannel,
    private val fileLock: FileLock,
    private val released: () -> Unit,
) : Closeable {
    override fun close() {
        try {
            fileLock.release()
        } finally {
            try {
                channel.close()
            } finally {
                released()
            }
        }
    }
}

internal fun deleteTree(path: Path) {
    if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
    Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.delete(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) throw exc
            Files.delete(dir)
            return FileVisitResult.CONTINUE
        }
    })
}

internal fun isUuid(value: String): Boolean =
    runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

@Suppress("DEPRECATION")
internal fun hasGeckoWorkers(context: Context): Boolean {
    val manager = context.getSystemService(ActivityManager::class.java) ?: return true
    return runCatching {
        val geckoServices = manager.getRunningServices(Int.MAX_VALUE).any {
            it.service.packageName == context.packageName &&
                (it.service.className.startsWith("org.mozilla.gecko.") || it.service.className.startsWith("org.mozilla.geckoview."))
        }
        geckoServices || manager.runningAppProcesses.orEmpty().any {
            it.processName.startsWith("${context.packageName}:") &&
                it.processName !in setOf(
                    "${context.packageName}:browser",
                    "${context.packageName}:fullCore",
                    "${context.packageName}:rulesCore",
                )
        }
    }.getOrDefault(true)
}

internal fun retireGeckoCrashHelper(
    context: Context,
    processes: List<ActivityManager.RunningAppProcessInfo>? =
        runCatching { context.getSystemService(ActivityManager::class.java)?.runningAppProcesses }.getOrNull(),
): Boolean {
    val ownCrashHelper = "${context.packageName}:crashhelper_disable_art_image_"
    val helpers = processes.orEmpty().filter { it.uid == Process.myUid() && it.processName == ownCrashHelper }
    helpers.forEach { Process.killProcess(it.pid) }
    return helpers.isNotEmpty()
}
