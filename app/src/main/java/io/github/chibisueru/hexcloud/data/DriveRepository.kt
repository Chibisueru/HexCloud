package io.github.chibisueru.hexcloud.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import io.github.chibisueru.hexcloud.data.db.DriveDao
import io.github.chibisueru.hexcloud.data.db.FileEntity
import io.github.chibisueru.hexcloud.data.db.FolderEntity
import io.github.chibisueru.hexcloud.nextcloud.Cloud
import io.github.chibisueru.hexcloud.shared.nextcloud.childPath
import io.github.chibisueru.hexcloud.shared.nextcloud.parentOf
import io.github.chibisueru.hexcloud.util.guessMimeType
import io.github.chibisueru.hexcloud.util.safeFileName
import java.io.File
import io.github.chibisueru.hexcloud.data.db.TransferEntity
import io.github.chibisueru.hexcloud.transfer.TransferManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** Private copies of files shared into the app, waiting to be uploaded. */
const val INCOMING_DIR = "incoming"

/**
 * Changes to the drive: each one is made in the local database at once (so the screens follow
 * right away) and sent to the server through [sync], which then reloads the server's view.
 * Uploads are queued with the server path of their folder ([TransferEntity.folderId]).
 */
class DriveRepository(
    private val context: Context,
    val dao: DriveDao,
    private val cloud: Cloud,
    private val sync: CloudSync,
    private val transfers: TransferManager,
) {
    /** The server path of a folder ("/" for the top level). */
    suspend fun pathOf(folderId: String?): String = folderId?.let { dao.folder(it)?.path?.ifEmpty { null } } ?: "/"

    private suspend fun pathOfItem(id: String): String? = dao.file(id)?.remoteId?.ifEmpty { null } ?: dao.folder(id)?.path?.ifEmpty { null }

    /** A name not taken yet in [folderPath] ("x (2).jpg" if "x.jpg" exists). */
    suspend fun freeName(folderPath: String, name: String, alsoTaken: Collection<String> = emptyList()): String {
        val taken = (dao.allFolders().filter { it.deletedAt == null && parentOf(it.path) == folderPath }.map { it.name } +
            dao.allFiles().filter { it.deletedAt == null && parentOf(it.remoteId) == folderPath }.map { it.name } + alsoTaken).map { it.lowercase() }.toSet()
        if (name.lowercase() !in taken) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var n = 2
        while (true) {
            val candidate = name.substring(0, dot) + " ($n)" + name.substring(dot)
            if (candidate.lowercase() !in taken) return candidate
            n++
        }
    }

    suspend fun createFolder(parentId: String?, name: String) { createFolderAt(pathOf(parentId), name) }

    /** Creates a folder at [parentPath]; returns its path. */
    suspend fun createFolderAt(parentPath: String, name: String): String {
        val clean = name.trim().replace('/', '-').ifBlank { "Folder" }
        val path = childPath(parentPath, freeName(parentPath, clean))
        val parentId = dao.allFolders().firstOrNull { it.path == parentPath && it.deletedAt == null }?.id
        dao.insertFolder(FolderEntity("new:" + UUID.randomUUID(), parentId, path.substringAfterLast('/'), System.currentTimeMillis(), path = path))
        sync.enqueue("Couldn't create “$clean”") { cloud.client.createFolder(path) }
        return path
    }

    suspend fun renameFolder(id: String, name: String) = rename(id, name)
    suspend fun renameFile(id: String, name: String) = rename(id, name)

    private suspend fun rename(id: String, name: String) {
        val from = pathOfItem(id) ?: return
        val clean = name.trim().replace('/', '-')
        if (clean.isEmpty() || clean == from.substringAfterLast('/')) return
        val to = childPath(parentOf(from), clean)
        relocate(id, from, to, newName = clean, newParent = null, keepParent = true)
        sync.enqueue("Couldn't rename “${from.substringAfterLast('/')}”") { cloud.client.move(from, to) }
    }

    /** Updates the item and, for a folder, the paths of everything inside it. */
    private suspend fun relocate(id: String, from: String, to: String, newName: String, newParent: String?, keepParent: Boolean) {
        fun rebase(p: String) = if (p.startsWith("$from/")) to + p.removePrefix(from) else p
        val folders = dao.allFolders()
        val files = dao.allFiles()
        dao.insertFolders(folders.mapNotNull { f ->
            when {
                f.id == id -> f.copy(name = newName, path = to, parentId = if (keepParent) f.parentId else newParent)
                f.path.startsWith("$from/") -> f.copy(path = rebase(f.path))
                else -> null
            }
        })
        dao.insertFiles(files.mapNotNull { f ->
            when {
                f.id == id -> f.copy(name = newName, remoteId = to, folderId = if (keepParent) f.folderId else newParent)
                f.remoteId.startsWith("$from/") -> f.copy(remoteId = rebase(f.remoteId))
                else -> null
            }
        })
    }

    suspend fun moveFile(id: String, target: String?) { moveAll(listOf(id), emptyList(), target) }

    /** Returns false if [target] is the folder itself or one of its descendants. */
    suspend fun moveFolder(id: String, target: String?): Boolean = moveAll(emptyList(), listOf(id), target) == 0

    // ---- Trash: the server's trash bin ----

    /** Moves files and folders (with everything inside) to the server's trash. */
    suspend fun trash(fileIds: List<String>, folderIds: List<String>) {
        val now = System.currentTimeMillis()
        val allFolders = dao.allFolders()
        val paths = (fileIds + folderIds).mapNotNull { pathOfItem(it) }
        val tree = folderIds.flatMap { descendantsOf(it, allFolders) }.distinct()
        val innerFiles = tree.chunked(500).flatMap { dao.filesInFolders(it) }.filter { it.deletedAt == null }.map { it.id }
        tree.chunked(400).forEach { dao.trashFolders(it, folderIds, now) }
        (fileIds + innerFiles).distinct().chunked(400).forEach { dao.trashFiles(it, fileIds, now) }
        for (p in paths) sync.enqueue("Couldn't delete “${p.substringAfterLast('/')}”") { cloud.client.delete(p) }
    }

    /**
     * Takes items back out of the trash. Accepts trash IDs ("t:…") and, for Undo right after
     * deleting, the IDs the items had before (the server keeps them).
     */
    suspend fun restore(fileIds: List<String>, folderIds: List<String>) {
        val ids = (fileIds + folderIds).toSet()
        dao.untrashFiles(fileIds); dao.untrashFolders(folderIds)
        sync.enqueue("Couldn't restore") {
            for (t in cloud.client.trash().filter { "t:${it.trashName}" in ids || it.fileId.toString() in ids }) cloud.client.restore(t)
        }
    }

    /** Deletes trashed items for good. */
    suspend fun deleteForever(fileIds: List<String>, folderIds: List<String>) {
        val ids = (fileIds + folderIds).toSet()
        dao.deleteFiles(fileIds); dao.deleteFolders(folderIds)
        sync.enqueue("Couldn't delete") {
            for (t in cloud.client.trash().filter { "t:${it.trashName}" in ids }) cloud.client.deleteForever(t)
        }.await()
    }

    suspend fun emptyTrash() {
        dao.deleteFiles(dao.trashedFilesBefore(Long.MAX_VALUE).map { it.id })
        dao.deleteFolders(dao.trashedFoldersBefore(Long.MAX_VALUE).map { it.id })
        sync.enqueue("Couldn't empty the trash") { cloud.client.emptyTrash() }.await()
    }

    /** The server removes old trash by itself. */
    suspend fun purgeOldTrash() {}

    // ---- Favorites, recent, bulk moves ----

    suspend fun setStarred(fileIds: List<String>, folderIds: List<String>, starred: Boolean) {
        val paths = (fileIds + folderIds).mapNotNull { pathOfItem(it) }
        fileIds.chunked(500).forEach { dao.starFiles(it, starred) }
        folderIds.chunked(500).forEach { dao.starFolders(it, starred) }
        for (p in paths) sync.enqueue("Couldn't change favorites") { cloud.client.setFavorite(p, starred) }
    }

    suspend fun markOpened(fileId: String) = dao.markOpened(fileId, System.currentTimeMillis())

    /** Moves several items; folders that would end up inside themselves are skipped. Returns how many were skipped. */
    suspend fun moveAll(fileIds: List<String>, folderIds: List<String>, target: String?): Int {
        val allFolders = dao.allFolders()
        val movable = folderIds.filter { id -> target == null || target !in descendantsOf(id, allFolders) }
        val targetPath = pathOf(target)
        for (id in fileIds + movable) {
            val from = pathOfItem(id) ?: continue
            if (parentOf(from) == targetPath) continue
            val name = freeName(targetPath, from.substringAfterLast('/'))
            val to = childPath(targetPath, name)
            relocate(id, from, to, newName = name, newParent = target, keepParent = false)
            sync.enqueue("Couldn't move “${from.substringAfterLast('/')}”") { cloud.client.move(from, to) }
        }
        return folderIds.size - movable.size
    }

    /**
     * Copies items into [target]; a copy next to its original gets a free name ("x (2).jpg").
     * Folders can't go into themselves and are skipped there. The copies show once the server
     * has made them (it gives them their IDs). Returns how many were skipped.
     */
    suspend fun copyAll(fileIds: List<String>, folderIds: List<String>, target: String?): Int {
        val allFolders = dao.allFolders()
        val copyable = folderIds.filter { id -> target == null || target !in descendantsOf(id, allFolders) }
        val targetPath = pathOf(target)
        val given = ArrayList<String>()
        for (id in fileIds + copyable) {
            val from = pathOfItem(id) ?: continue
            val name = freeName(targetPath, from.substringAfterLast('/'), given).also { given += it }
            val to = childPath(targetPath, name)
            sync.enqueue("Couldn't copy “${from.substringAfterLast('/')}”") { cloud.client.copy(from, to) }
        }
        return folderIds.size - copyable.size
    }

    /** The folder plus every folder nested below it. */
    private fun descendantsOf(rootId: String, all: List<FolderEntity>): Set<String> {
        val children = all.groupBy { it.parentId }
        val result = linkedSetOf(rootId)
        val queue = ArrayDeque(listOf(rootId))
        while (queue.isNotEmpty()) {
            children[queue.removeFirst()].orEmpty().forEach { if (result.add(it.id)) queue += it.id }
        }
        return result
    }

    /**
     * Queues picked files for upload. Each file's own name, size and type are read here and
     * stored with its queue entry, so every file keeps its own name.
     */
    suspend fun enqueueUploads(uris: List<Uri>, folderId: String?) {
        val resolver = context.contentResolver
        val folderPath = pathOf(folderId)
        val items = withContext(Dispatchers.IO) {
            uris.map { uri ->
                // Lets the transfer service read the file later, even after the app was closed.
                runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                var name = "file"
                var size = -1L
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.let { name = it }
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
                val mime = resolver.getType(uri)?.takeIf { it != "application/octet-stream" } ?: guessMimeType(name)
                TransferEntity(upload = true, name = name, mimeType = mime, size = size, sourceUri = uri.toString(), folderId = folderPath)
            }
        }
        transfers.enqueue(items)
    }

    /**
     * Files shared from another app. Android only lends us access to them for a short time, so
     * they're copied into the app first; the copy is deleted once uploaded.
     */
    suspend fun importShared(uris: List<Uri>, folderId: String?): Int {
        val resolver = context.contentResolver
        val folderPath = pathOf(folderId)
        val items = withContext(Dispatchers.IO) {
            uris.mapNotNull { uri ->
                runCatching {
                    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0)?.let { name = it }
                    }
                    val dest = File(File(context.filesDir, INCOMING_DIR), UUID.randomUUID().toString()).resolve(safeFileName(name))
                    dest.parentFile?.mkdirs()
                    resolver.openInputStream(uri)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
                    val mime = resolver.getType(uri)?.takeIf { it != "application/octet-stream" } ?: guessMimeType(name)
                    TransferEntity(upload = true, name = name, mimeType = mime, size = dest.length(), sourceUri = Uri.fromFile(dest).toString(), folderId = folderPath)
                }.getOrNull()
            }
        }
        transfers.enqueue(items)
        return items.size
    }

    /**
     * Queues every file in a picked folder for upload, recreating the folder and all its
     * subfolders in the drive. Returns how many folders were created and files queued.
     */
    suspend fun enqueueFolderUpload(tree: Uri, parentId: String?): Pair<Int, Int> {
        val resolver = context.contentResolver
        // Keeps read access to everything inside, also after the app was closed.
        runCatching { resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val items = mutableListOf<TransferEntity>()
        var folderCount = 0
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
        )
        withContext(Dispatchers.IO) {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val rootName = resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, rootId), columns, null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(1) else null } ?: "Folder"
            val queue = ArrayDeque(listOf(Triple(rootId, rootName, pathOf(parentId))))
            while (queue.isNotEmpty()) {
                val (docId, name, parentPath) = queue.removeFirst()
                val folderPath = createFolderAt(parentPath, name)
                folderCount++
                resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), columns, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val childName = c.getString(1) ?: "file"
                        val mime = c.getString(2) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            queue += Triple(id, childName, folderPath)
                        } else {
                            items += TransferEntity(
                                upload = true, name = childName,
                                mimeType = mime.takeIf { it.isNotBlank() && it != "application/octet-stream" } ?: guessMimeType(childName),
                                size = if (c.isNull(3)) -1L else c.getLong(3),
                                sourceUri = DocumentsContract.buildDocumentUriUsingTree(tree, id).toString(),
                                folderId = folderPath,
                            )
                        }
                    }
                }
            }
        }
        transfers.enqueue(items)
        return folderCount to items.size
    }

    suspend fun folderName(id: String): String? = dao.folder(id)?.name
    suspend fun fileById(id: String): FileEntity? = dao.file(id)

    /** Folders and files saved as one .zip in Downloads/HexCloud, named "[name].zip". */
    suspend fun enqueueArchive(folderIds: List<String>, fileIds: List<String>, name: String) {
        val tree = folderIds.flatMap { descendantsOf(it, dao.allFolders()) }.toSet()
        val size = dao.allFiles().filter { it.deletedAt == null && (it.folderId in tree || it.id in fileIds) }.sumOf { it.size }
        transfers.enqueue(listOf(TransferEntity(upload = false, name = safeFileName(name) + ".zip", mimeType = "application/zip", size = size,
            archive = TransferEntity.archiveOf(folderIds, fileIds))))
    }

    suspend fun enqueueDownload(file: FileEntity) {
        transfers.enqueue(listOf(TransferEntity(upload = false, name = file.name, mimeType = file.mimeType, size = file.size, fileId = file.id)))
    }
}
