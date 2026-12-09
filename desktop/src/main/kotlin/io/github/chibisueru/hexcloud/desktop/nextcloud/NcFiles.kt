package io.github.chibisueru.hexcloud.desktop.nextcloud

import io.github.chibisueru.hexcloud.desktop.AppDirs
import io.github.chibisueru.hexcloud.desktop.data.DriveFile
import io.github.chibisueru.hexcloud.desktop.data.safeFileName
import io.github.chibisueru.hexcloud.shared.nextcloud.NcItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads, previews and uploads. Downloaded files are cached by file ID and modification time,
 * so an edited file is fetched again; the cache can be cleared any time.
 */
class NcFiles(private val cloud: Cloud) {
    /** Looks a drive file up by its file ID (set by the app). */
    var fileFor: (fileId: Long) -> DriveFile? = { null }

    private val filesDir get() = File(AppDirs.cache, "files")
    private val thumbsDir get() = File(AppDirs.cache, "thumbs")
    private val locks = ConcurrentHashMap<String, Mutex>()

    /**
     * The whole file on this computer, downloaded first if needed. [remoteId] is its server path,
     * [messageId] its file ID. Cancelling the coroutine stops the download.
     */
    suspend fun download(remoteId: String, priority: Int = 16, messageId: Long? = null, onProgress: (Float) -> Unit = {}): File {
        val f = messageId?.let(fileFor)
        val key = if (f != null) "${f.messageId}-${f.createdAt}-${f.size}" else remoteId.hashCode().toUInt().toString(16)
        val name = safeFileName(remoteId.substringAfterLast('/'))
        val dest = File(filesDir, "$key/$name")
        return locks.getOrPut(key) { Mutex() }.withLock {
            if (dest.isFile && (f == null || dest.length() == f.size)) return@withLock dest
            cloud.client.download(remoteId, dest, onProgress)
            dest
        }
    }

    /**
     * The file for copying elsewhere once: the cached copy if there is one, else downloaded to
     * [temp] (not kept in the cache, so a big folder doesn't fill it). Returns the file and
     * whether it's [temp], for the caller to delete.
     */
    suspend fun fetchOnce(f: DriveFile, temp: File, onProgress: (Float) -> Unit = {}): Pair<File, Boolean> {
        val cached = File(filesDir, "${f.messageId}-${f.createdAt}-${f.size}/${safeFileName(f.remoteId.substringAfterLast('/'))}")
        if (cached.isFile && cached.length() == f.size) return cached to false
        temp.parentFile?.mkdirs()
        cloud.client.download(f.remoteId, temp, onProgress)
        return temp to true
    }

    /** A preview image for [thumbRemoteId] ("fileId-etag"), cached; null if the server has none. */
    suspend fun downloadSmall(thumbRemoteId: String): File? = withContext(Dispatchers.IO) {
        val fileId = thumbRemoteId.substringBefore('-').toLongOrNull() ?: return@withContext null
        val dest = File(thumbsDir, safeFileName(thumbRemoteId))
        if (dest.isFile) return@withContext dest
        if (!cloud.signedIn) return@withContext null
        val bytes = cloud.client.preview(fileId, THUMB_SIZE) ?: return@withContext null
        dest.parentFile.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(dest)) { tmp.delete(); return@withContext null }
        dest
    }

    /** Cancelling the downloading coroutine is enough. */
    suspend fun cancelDownload(remoteId: String) {}

    /** Uploads [src] into [folderPath] as [name] (which the caller made unique). */
    suspend fun upload(src: File, folderPath: String, name: String, onProgress: (Float) -> Unit): NcItem {
        if (!src.isFile) throw IOException("The file is gone")
        val path = if (folderPath == "/") "/$name" else "${folderPath.trimEnd('/')}/$name"
        return cloud.client.upload(src, path, onProgress)
    }

    /** Deletes downloaded files and previews from this computer. */
    suspend fun clearCache() = withContext(Dispatchers.IO) {
        filesDir.deleteRecursively()
        thumbsDir.deleteRecursively()
        Unit
    }

    private companion object { const val THUMB_SIZE = 256 }
}
