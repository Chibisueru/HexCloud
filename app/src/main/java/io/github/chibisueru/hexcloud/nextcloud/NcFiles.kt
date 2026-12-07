package io.github.chibisueru.hexcloud.nextcloud

import android.content.Context
import io.github.chibisueru.hexcloud.data.db.DriveDao
import io.github.chibisueru.hexcloud.util.safeFileName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Downloads and previews. Downloaded files are cached by file ID, modification time and size, so
 * an edited file is fetched again; the cache can be cleared any time.
 */
class NcFiles(context: Context, private val cloud: Cloud, private val dao: DriveDao) {
    private val filesDir = File(context.cacheDir, "files")
    private val thumbsDir = File(context.cacheDir, "thumbs")
    private val locks = ConcurrentHashMap<String, Mutex>()

    /**
     * The whole file on this phone, downloaded first if needed. [remoteId] is its server path,
     * [messageId] its file ID. Cancelling the coroutine stops the download.
     */
    suspend fun download(remoteId: String, priority: Int = 16, messageId: Long? = null, onProgress: (Float) -> Unit = {}): File {
        val f = messageId?.let { dao.file(it.toString()) }
        val key = if (f != null) "${f.messageId}-${f.createdAt}-${f.size}" else remoteId.hashCode().toUInt().toString(16)
        val dest = File(filesDir, "$key/${safeFileName(remoteId.substringAfterLast('/'))}")
        return locks.getOrPut(key) { Mutex() }.withLock {
            if (dest.isFile && (f == null || dest.length() == f.size)) return@withLock dest
            cloud.client.download(remoteId, dest, onProgress)
            dest
        }
    }

    /** A preview image for [thumbRemoteId] ("fileId-etag"), cached; null if the server has none. */
    suspend fun downloadSmall(thumbRemoteId: String): File? = withContext(Dispatchers.IO) {
        val fileId = thumbRemoteId.substringBefore('-').toLongOrNull() ?: return@withContext null
        val dest = File(thumbsDir, safeFileName(thumbRemoteId))
        if (dest.isFile) return@withContext dest
        if (!cloud.signedIn) return@withContext null
        val bytes = runCatching { cloud.client.preview(fileId, THUMB_SIZE) }.getOrNull() ?: return@withContext null
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(dest)) { tmp.delete(); return@withContext null }
        dest
    }

    /** Cancelling the downloading coroutine is enough. */
    suspend fun cancelDownload(remoteId: String) {}

    /** Deletes downloaded files and previews from this phone. */
    suspend fun clearCache() = withContext(Dispatchers.IO) {
        filesDir.deleteRecursively()
        thumbsDir.deleteRecursively()
        Unit
    }

    private companion object { const val THUMB_SIZE = 384 }
}
