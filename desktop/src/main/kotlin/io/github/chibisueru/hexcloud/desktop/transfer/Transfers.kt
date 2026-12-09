package io.github.chibisueru.hexcloud.desktop.transfer

import io.github.chibisueru.hexcloud.desktop.data.Drive
import io.github.chibisueru.hexcloud.desktop.data.DriveFile
import io.github.chibisueru.hexcloud.desktop.data.SettingsStore
import io.github.chibisueru.hexcloud.desktop.data.guessMimeType
import io.github.chibisueru.hexcloud.desktop.data.safeFileName
import io.github.chibisueru.hexcloud.desktop.data.uniqueFile
import io.github.chibisueru.hexcloud.desktop.nextcloud.NcFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

enum class TransferState { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

data class Transfer(
    val id: Long,
    val upload: Boolean,
    val name: String,
    val size: Long,
    val state: TransferState = TransferState.QUEUED,
    val progress: Float = 0f,
    val error: String? = null,
    /** Upload: the local file. */
    val source: File? = null,
    /** Upload: the server folder to put it in, e.g. "/Photos". */
    val folderPath: String = "/",
    /** Download: the drive file. */
    val fileId: String? = null,
    /** Download: where it was saved. */
    val savedTo: File? = null,
    /** Download: the folder to save into, for files of a downloaded folder (else the download folder). */
    val destDir: File? = null,
) {
    val active get() = state == TransferState.QUEUED || state == TransferState.RUNNING
}

/** Uploads and downloads, one at a time, in the order they were added. */
class Transfers(
    private val scope: CoroutineScope,
    private val drive: Drive,
    private val files: NcFiles,
    private val settings: SettingsStore,
) {
    private val ids = AtomicLong(1)
    private val _list = MutableStateFlow<List<Transfer>>(emptyList())
    val list: StateFlow<List<Transfer>> = _list
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var current: Pair<Long, Job>? = null

    init {
        scope.launch {
            while (true) {
                val next = _list.value.firstOrNull { it.state == TransferState.QUEUED }
                if (next == null) { wake.receive(); continue }
                runOne(next)
            }
        }
    }

    /** Queues local files for upload into [folderId]. Folders are uploaded with their structure. */
    fun upload(paths: List<File>, folderId: String?) {
        val items = mutableListOf<Transfer>()
        fun add(file: File, target: String) {
            when {
                file.isDirectory -> {
                    val (_, sub) = drive.createFolderAt(target, file.name)
                    file.listFiles()?.sortedBy { it.name.lowercase() }?.forEach { add(it, sub) }
                }
                file.isFile -> items += Transfer(ids.getAndIncrement(), upload = true, name = file.name, size = file.length(), source = file, folderPath = target)
            }
        }
        paths.forEach { add(it, drive.pathOf(folderId)) }
        enqueue(items)
    }

    fun download(fileIds: List<String>) = download(fileIds, emptyList())

    /**
     * Queues files, and folders with everything inside them, for download. Each folder becomes a
     * folder in the download folder ("Photos (2)" if there already is one), with its subfolders
     * (empty ones too) recreated inside. Returns how many files were queued.
     */
    fun download(fileIds: List<String>, folderIds: List<String>): Int {
        val items = fileIds.mapNotNull { drive.file(it) }.filter { it.deletedAt == null }.map {
            Transfer(ids.getAndIncrement(), upload = false, name = it.name, size = it.size, fileId = it.id)
        }.toMutableList()
        if (folderIds.isNotEmpty()) {
            val idx = drive.index.value
            val base = settings.current.downloadFolder.apply { mkdirs() }
            for (id in folderIds) {
                val root = drive.folder(id) ?: continue
                // Made now, so a second folder of the same name gets its own.
                val top = uniqueFile(base, safeFileName(root.name)).apply { mkdirs() }
                val tree = drive.descendantsOf(id, idx.folders.filter { it.deletedAt == null })
                val dirs = HashMap<String, File>()
                fun dirOf(folderId: String): File = dirs.getOrPut(folderId) {
                    val f = drive.folder(folderId)
                    if (folderId == id || f == null) top else File(dirOf(f.parentId ?: id), safeFileName(f.name))
                }
                tree.forEach { dirOf(it).mkdirs() }
                idx.files.filter { it.deletedAt == null && it.folderId in tree }
                    .sortedWith(compareBy({ dirOf(it.folderId!!).path }, { it.name.lowercase() }))
                    .forEach { items += Transfer(ids.getAndIncrement(), upload = false, name = it.name, size = it.size, fileId = it.id, destDir = dirOf(it.folderId!!)) }
            }
        }
        enqueue(items)
        return items.size
    }

    private fun enqueue(items: List<Transfer>) {
        if (items.isEmpty()) return
        _list.update { it + items }
        wake.trySend(Unit)
    }

    fun cancel(id: Long) {
        current?.let { (cid, job) -> if (cid == id) job.cancel() }
        set(id) { if (it.active) it.copy(state = TransferState.CANCELLED) else it }
    }

    fun cancelAll() = _list.value.filter { it.active }.forEach { cancel(it.id) }

    fun retry(id: Long) {
        set(id) { it.copy(state = TransferState.QUEUED, progress = 0f, error = null) }
        wake.trySend(Unit)
    }

    fun clearFinished() = _list.update { list -> list.filter { it.active } }

    private val TransferState.errored get() = this == TransferState.FAILED || this == TransferState.CANCELLED

    fun retryAllErrored() {
        _list.update { list -> list.map { if (it.state.errored) it.copy(state = TransferState.QUEUED, progress = 0f, error = null) else it } }
        wake.trySend(Unit)
    }

    /** Takes one failed or cancelled transfer off the list. */
    fun removeErrored(id: Long) = _list.update { list -> list.filterNot { it.id == id && it.state.errored } }
    fun clearErrored() = _list.update { list -> list.filterNot { it.state.errored } }
    fun clearCompleted() = _list.update { list -> list.filterNot { it.state == TransferState.DONE } }

    val activeCount get() = _list.value.count { it.active }

    private fun set(id: Long, change: (Transfer) -> Transfer) =
        _list.update { list -> list.map { if (it.id == id) change(it) else it } }

    private suspend fun runOne(t: Transfer) {
        // Not if it was cancelled just now.
        set(t.id) { if (it.state == TransferState.QUEUED) it.copy(state = TransferState.RUNNING, progress = 0f) else it }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val savedTo = if (t.upload) doUpload(t) else doDownload(t)
                set(t.id) { it.copy(state = TransferState.DONE, progress = 1f, savedTo = savedTo) }
            } catch (e: CancellationException) {
                set(t.id) { it.copy(state = TransferState.CANCELLED) }
                throw e
            } catch (e: Exception) {
                set(t.id) { it.copy(state = TransferState.FAILED, error = e.message ?: "Failed") }
            }
        }
        current = t.id to job
        if (_list.value.none { it.id == t.id && it.state == TransferState.RUNNING }) job.cancel() else job.start()
        job.join()
        current = null
    }

    private suspend fun doUpload(t: Transfer): File? {
        val src = t.source ?: error("No file")
        if (!src.exists()) error("The file is gone")
        // Folders made for this upload must exist on the server first.
        drive.awaitChanges()
        val name = drive.freeName(t.folderPath, t.name)
        val item = files.upload(src, t.folderPath, name) { p -> set(t.id) { it.copy(progress = p) } }
        val parent = drive.liveFolders().firstOrNull { it.path == t.folderPath }?.id
        drive.addFile(
            DriveFile(
                id = item.fileId.toString(), folderId = parent, name = item.name,
                mimeType = if (item.mimeType == "application/octet-stream") guessMimeType(item.name) else item.mimeType,
                size = item.size, createdAt = item.modified, messageId = item.fileId, remoteId = item.path,
                thumbRemoteId = if (item.hasPreview) "${item.fileId}-${item.etag}" else null,
            )
        )
        drive.requestSync()
        return null
    }

    private suspend fun doDownload(t: Transfer): File {
        val f = drive.file(t.fileId!!) ?: error("The file no longer exists")
        try {
            val cached = files.download(f.remoteId, priority = 16, messageId = f.messageId) { p -> set(t.id) { it.copy(progress = p * 0.97f) } }
            return withContext(Dispatchers.IO) {
                val dir = (t.destDir ?: settings.current.downloadFolder).apply { mkdirs() }
                val dest = uniqueFile(dir, f.name)
                cached.copyTo(dest)
                dest
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { files.cancelDownload(f.remoteId) }
            throw e
        }
    }
}
