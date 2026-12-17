package io.github.chibisueru.hexcloud.desktop.data

import io.github.chibisueru.hexcloud.desktop.AppDirs
import io.github.chibisueru.hexcloud.desktop.nextcloud.Cloud
import io.github.chibisueru.hexcloud.shared.music.MusicData
import io.github.chibisueru.hexcloud.shared.nextcloud.NcException
import io.github.chibisueru.hexcloud.shared.nextcloud.NcItem
import io.github.chibisueru.hexcloud.shared.nextcloud.NcTrashItem
import io.github.chibisueru.hexcloud.shared.nextcloud.childPath
import io.github.chibisueru.hexcloud.shared.nextcloud.parentOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** How long the server keeps trashed items by default. */
const val TRASH_DAYS = 30

sealed interface SyncState {
    data object Idle : SyncState
    data object Syncing : SyncState
    data class Failed(val message: String) : SyncState
}

/**
 * The folder tree and file list, read from the Nextcloud server. The screens work on [index], a
 * local copy kept in memory and on disk (so the app starts at once); every change is applied to
 * it right away and sent to the server in order, then the index is reloaded so it shows the
 * server's truth.
 *
 * IDs are Nextcloud's file IDs, which stay the same across renames and moves, so favorites,
 * Recent and the music library keep pointing at the right files. [DriveFile.remoteId] and
 * [Folder.path] hold the current server path. Trashed items come from the server's trash bin
 * ("t:" + their name in the trash).
 *
 * The music library (playlists, likes) lives in [MUSIC_FILE] on the server, merged three ways
 * like before, so all devices share it.
 */
@OptIn(FlowPreview::class)
class Drive(
    private val scope: CoroutineScope,
    private val cloud: Cloud,
    private val settings: SettingsStore,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = true; encodeDefaults = true }
    private val indexFile = File(AppDirs.data, "index.json")
    /** The music library as last read from or written to the server: the base for merges. */
    private val musicBaseFile = File(AppDirs.data, "music.base.json")
    /** Exists while music changes made here haven't reached the server yet. */
    private val musicPendingFile = File(AppDirs.data, "music.pending")

    private val _index = MutableStateFlow(load())
    val index: StateFlow<DriveIndex> = _index

    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState

    private val saves = Channel<Unit>(Channel.CONFLATED)
    private val fileLock = Any()
    private var saved: DriveIndex? = _index.value

    /** Server changes, one after another, in the order they were made. */
    private val ops = Channel<Op>(Channel.UNLIMITED)
    private class Op(val label: String, val run: suspend () -> Unit, val done: CompletableDeferred<Unit>)
    private val opsPending = AtomicInteger(0)

    private val loadMutex = Mutex()
    @Volatile private var lastEtag = ""
    @Volatile private var musicEtag = ""
    private val musicTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Problems the screens should show (e.g. a rename the server refused). */
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch(Dispatchers.IO) { for (x in saves) persist() }
        runCatching { Runtime.getRuntime().addShutdownHook(Thread { persist() }) }
        scope.launch {
            for (op in ops) {
                try {
                    op.run()
                    op.done.complete(Unit)
                } catch (e: Exception) {
                    op.done.completeExceptionally(e)
                    report(e, op.label)
                }
                // Show the server's view once a burst of changes is through.
                if (opsPending.decrementAndGet() == 0) runCatching { reload() }
            }
        }
        scope.launch { musicTrigger.debounce(2_500).collect { runCatching { syncMusic() } } }
    }

    private fun load(): DriveIndex = runCatching { json.decodeFromString<DriveIndex>(indexFile.readText()) }.getOrDefault(DriveIndex())

    private fun persist() = synchronized(fileLock) {
        val idx = _index.value
        if (idx !== saved) runCatching {
            val tmp = File(indexFile.parentFile, "index.json.tmp")
            tmp.writeText(json.encodeToString(idx))
            if (!tmp.renameTo(indexFile)) { indexFile.delete(); tmp.renameTo(indexFile) }
            saved = idx
        }
    }

    private fun local(change: (DriveIndex) -> DriveIndex) {
        synchronized(this) { _index.value = change(_index.value) }
        saves.trySend(Unit)
    }

    private fun enqueue(label: String, run: suspend () -> Unit): CompletableDeferred<Unit> {
        val done = CompletableDeferred<Unit>()
        opsPending.incrementAndGet()
        ops.trySend(Op(label, run, done))
        return done
    }

    private fun report(e: Exception, what: String) {
        if (e is NcException && e.unauthorized) cloud.reportUnauthorized()
        val msg = "$what: ${e.message ?: e.javaClass.simpleName}"
        _syncState.value = SyncState.Failed(msg)
        errors.tryEmit(msg)
    }

    /** Waits until every change made so far has reached the server. */
    suspend fun awaitChanges() { runCatching { enqueue("Wait") {}.await() } }

    // ---- Lookups ----

    fun liveFolders() = index.value.folders.filter { it.deletedAt == null }
    fun file(id: String) = index.value.files.firstOrNull { it.id == id }
    fun folder(id: String) = index.value.folders.firstOrNull { it.id == id }

    /** The server path of a folder ("/" for the top level). */
    fun pathOf(folderId: String?): String = if (folderId == null) "/" else folder(folderId)?.path?.ifEmpty { null } ?: "/"

    private fun pathOfItem(id: String): String? = file(id)?.remoteId?.ifEmpty { null } ?: folder(id)?.path?.ifEmpty { null }

    /** A name that isn't taken yet in [folderPath] ("x (2).mkv" if "x.mkv" exists). */
    fun freeName(folderPath: String, name: String, alsoTaken: Collection<String> = emptyList()): String {
        val idx = index.value
        val taken = (idx.folders.filter { it.deletedAt == null && parentOf(it.path) == folderPath }.map { it.name } +
            idx.files.filter { it.deletedAt == null && parentOf(it.remoteId) == folderPath }.map { it.name } + alsoTaken).map { it.lowercase() }.toSet()
        if (name.lowercase() !in taken) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var n = 2
        while (true) {
            val candidate = name.substring(0, dot) + " ($n)" + name.substring(dot)
            if (candidate.lowercase() !in taken) return candidate
            n++
        }
    }

    // ---- Changes ----

    /** Returns the new folder's ID (a temporary one until the server has it). */
    fun createFolder(parentId: String?, name: String): String = createFolderAt(pathOf(parentId), name).first

    /** Like [createFolder], by path. Returns the temporary ID and the new folder's path. */
    fun createFolderAt(parentPath: String, name: String): Pair<String, String> {
        val parentId = index.value.folders.firstOrNull { it.path == parentPath && it.deletedAt == null }?.id
        val clean = name.trim().replace('/', '-')
        val path = childPath(parentPath, freeName(parentPath, clean))
        val id = "new:" + UUID.randomUUID()
        local { it.copy(folders = it.folders + Folder(id, parentId, path.substringAfterLast('/'), System.currentTimeMillis(), path = path)) }
        enqueue("Couldn't create “$clean”") { cloud.client.createFolder(path) }
        return id to path
    }

    fun rename(id: String, name: String) {
        val from = pathOfItem(id) ?: return
        val clean = name.trim().replace('/', '-')
        if (clean.isEmpty() || clean == from.substringAfterLast('/')) return
        val to = childPath(parentOf(from), clean)
        local { idx -> idx.copy(
            folders = idx.folders.map { if (it.id == id) it.copy(name = clean, path = to) else it.copy(path = rebase(it.path, from, to)) },
            files = idx.files.map { if (it.id == id) it.copy(name = clean, remoteId = to) else it.copy(remoteId = rebase(it.remoteId, from, to)) },
        ) }
        enqueue("Couldn't rename “${from.substringAfterLast('/')}”") { cloud.client.move(from, to) }
    }

    private fun rebase(path: String, from: String, to: String) = if (path.startsWith("$from/")) to + path.removePrefix(from) else path

    /** Moves items; folders that would end up inside themselves are skipped. Returns how many were skipped. */
    fun move(fileIds: Collection<String>, folderIds: Collection<String>, target: String?): Int {
        val idx = index.value
        val movable = folderIds.filter { id -> target == null || target !in descendantsOf(id, idx.folders) }
        val targetPath = pathOf(target)
        for (id in fileIds + movable) {
            val from = pathOfItem(id) ?: continue
            if (parentOf(from) == targetPath) continue
            val to = childPath(targetPath, freeName(targetPath, from.substringAfterLast('/')))
            local { cur -> cur.copy(
                folders = cur.folders.map { if (it.id == id) it.copy(parentId = target, path = to) else it.copy(path = rebase(it.path, from, to)) },
                files = cur.files.map { if (it.id == id) it.copy(folderId = target, remoteId = to) else it.copy(remoteId = rebase(it.remoteId, from, to)) },
            ) }
            enqueue("Couldn't move “${from.substringAfterLast('/')}”") { cloud.client.move(from, to) }
        }
        return folderIds.size - movable.size
    }

    /**
     * Copies items into [target]; a copy next to its original gets a free name ("x (2).jpg").
     * Folders can't go into themselves and are skipped there. The copies show once the server
     * has made them (it gives them their IDs). Returns how many were skipped.
     */
    fun copy(fileIds: Collection<String>, folderIds: Collection<String>, target: String?): Int {
        val idx = index.value
        val copyable = folderIds.filter { id -> target == null || target !in descendantsOf(id, idx.folders) }
        val targetPath = pathOf(target)
        val given = ArrayList<String>()
        for (id in fileIds + copyable) {
            val from = pathOfItem(id) ?: continue
            val name = freeName(targetPath, from.substringAfterLast('/'), given).also { given += it }
            val to = childPath(targetPath, name)
            enqueue("Couldn't copy “${from.substringAfterLast('/')}”") { cloud.client.copy(from, to) }
        }
        return folderIds.size - copyable.size
    }

    fun setStarred(ids: Collection<String>, starred: Boolean) {
        val paths = ids.mapNotNull { pathOfItem(it) }
        local { idx -> idx.copy(
            folders = idx.folders.map { if (it.id in ids) it.copy(starred = starred) else it },
            files = idx.files.map { if (it.id in ids) it.copy(starred = starred) else it },
        ) }
        for (p in paths) enqueue("Couldn't change favorites") { cloud.client.setFavorite(p, starred) }
    }

    /** Adds a file the server already has (after an upload). */
    fun addFile(file: DriveFile) = local { idx -> idx.copy(files = idx.files.filterNot { it.id == file.id } + file) }

    /** Moves files and folders to the server's trash bin. */
    fun trash(fileIds: Collection<String>, folderIds: Collection<String>) {
        val now = System.currentTimeMillis()
        val idx = index.value
        val paths = (fileIds + folderIds).mapNotNull { pathOfItem(it) }
        val tree = folderIds.flatMap { descendantsOf(it, idx.folders) }.toSet()
        local { cur -> cur.copy(
            folders = cur.folders.map { if (it.id in tree) it.copy(deletedAt = now, trashedRoot = it.id in folderIds) else it },
            files = cur.files.map { if (it.id in fileIds || it.folderId in tree) it.copy(deletedAt = now, trashedRoot = it.id in fileIds) else it },
        ) }
        for (p in paths) enqueue("Couldn't delete “${p.substringAfterLast('/')}”") { cloud.client.delete(p) }
    }

    /**
     * Takes items back out of the trash. Accepts trash IDs ("t:…") and, for Undo right after
     * deleting, the IDs the items had before (the server keeps them).
     */
    fun restore(fileIds: Collection<String>, folderIds: Collection<String>) {
        val ids = (fileIds + folderIds).toSet()
        local { idx -> idx.copy(
            folders = idx.folders.map { if (it.id in ids) it.copy(deletedAt = null, trashedRoot = false) else it },
            files = idx.files.map { if (it.id in ids) it.copy(deletedAt = null, trashedRoot = false) else it },
        ) }
        enqueue("Couldn't restore") {
            val trash = cloud.client.trash()
            for (t in trash.filter { t -> "t:${t.trashName}" in ids || t.fileId.toString() in ids }) cloud.client.restore(t)
        }
    }

    /** Deletes trashed items for good. */
    suspend fun deleteForever(fileIds: Collection<String>, folderIds: Collection<String>) {
        val ids = (fileIds + folderIds).toSet()
        local { idx -> idx.copy(folders = idx.folders.filterNot { it.id in ids }, files = idx.files.filterNot { it.id in ids }) }
        enqueue("Couldn't delete") {
            val trash = cloud.client.trash()
            for (t in trash.filter { "t:${it.trashName}" in ids }) cloud.client.deleteForever(t)
        }.await()
    }

    suspend fun emptyTrash() {
        local { idx -> idx.copy(folders = idx.folders.filter { it.deletedAt == null }, files = idx.files.filter { it.deletedAt == null }) }
        enqueue("Couldn't empty the trash") { cloud.client.emptyTrash() }.await()
    }

    /** The server removes old trash by itself. */
    suspend fun purgeOldTrash() {}

    fun markOpened(id: String) = settings.update { s ->
        s.copy(recent = (s.recent + (id to System.currentTimeMillis())).entries.sortedByDescending { it.value }.take(60).associate { it.toPair() })
    }

    /** The folder plus every folder nested below it. */
    fun descendantsOf(rootId: String, all: List<Folder>): Set<String> {
        val children = all.groupBy { it.parentId }
        val result = linkedSetOf(rootId)
        val queue = ArrayDeque(listOf(rootId))
        while (queue.isNotEmpty()) children[queue.removeFirst()].orEmpty().forEach { if (result.add(it.id)) queue += it.id }
        return result
    }

    // ---- Loading from the server ----

    fun requestSync() { scope.launch { runCatching { reload() } } }

    /** Reloads everything from the server and saves the music library. */
    suspend fun syncNow() {
        reload(force = true)
        syncMusic()
    }

    /** Reloads if anything changed on the server (cheap to call often). */
    suspend fun refreshIfChanged(): Boolean {
        if (!cloud.signedIn || opsPending.get() > 0) return false
        val etag = try { cloud.client.rootEtag() } catch (e: Exception) { report(e, "Couldn't reach the server"); return false }
        if (etag == lastEtag && index.value.files.isNotEmpty()) return false
        reload(force = true)
        runCatching { syncMusic() }
        return true
    }

    /** Re-reads one folder (and makes the server look for changes made outside Nextcloud, e.g. on an external disk). */
    fun refreshFolder(folderId: String?) {
        if (!cloud.signedIn || folderId?.startsWith("new:") == true) return
        scope.launch {
            val path = pathOf(folderId)
            val listed = runCatching { cloud.client.list(path) }.getOrNull() ?: return@launch
            val children = listed.drop(1).filterNot { hidden(it.path) }
            val before = index.value
            val known = before.folders.filter { it.deletedAt == null && parentOf(it.path) == path }.map { it.path }.toSet() +
                before.files.filter { it.deletedAt == null && parentOf(it.remoteId) == path }.map { it.remoteId }
            val changed = known != children.map { it.path }.toSet() || children.any { c ->
                val f = before.files.firstOrNull { it.remoteId == c.path }
                f != null && (f.size != c.size || f.createdAt != c.modified)
            }
            if (changed) runCatching { reload() }
        }
    }

    private suspend fun reload(force: Boolean = false) = loadMutex.withLock {
        if (!cloud.signedIn) return@withLock
        if (!force && opsPending.get() > 0) return@withLock
        _syncState.value = SyncState.Syncing
        try {
            val client = cloud.client
            val etag = runCatching { client.rootEtag() }.getOrDefault("")
            val items = client.listAll().filterNot { hidden(it.path) }
            val trash = runCatching { client.trash() }.getOrDefault(emptyList())
            val fresh = build(items, trash)
            // Changes made meanwhile would be undone on screen; the reload after them shows them.
            if (opsPending.get() == 0) local { cur -> fresh.copy(music = cur.music) }
            lastEtag = etag
            settings.update { it.copy(lastSyncAt = System.currentTimeMillis()) }
            _syncState.value = SyncState.Idle
        } catch (e: Exception) {
            report(e, "Couldn't load the drive")
        }
    }

    /** The app's own folder, and hidden files and folders (names starting with a dot), like Nextcloud's web interface by default. */
    private fun hidden(path: String) = path.split('/').any { it.startsWith(".") }

    private fun build(items: List<NcItem>, trash: List<NcTrashItem>): DriveIndex {
        val folderIds = items.filter { it.isDir }.associate { it.path to it.fileId.toString() }
        fun parentId(path: String) = parentOf(path).let { if (it == "/") null else folderIds[it] }
        val folders = items.filter { it.isDir }.map {
            Folder(it.fileId.toString(), parentId(it.path), it.name, it.modified, starred = it.favorite, path = it.path, shared = it.shared)
        }
        val files = items.filter { !it.isDir }.map {
            DriveFile(
                id = it.fileId.toString(), folderId = parentId(it.path), name = it.name, mimeType = betterMime(it.mimeType, it.name),
                size = it.size, createdAt = it.modified, messageId = it.fileId, remoteId = it.path,
                thumbRemoteId = if (it.hasPreview) "${it.fileId}-${it.etag}" else null, starred = it.favorite,
            )
        }
        val trashedFolders = trash.filter { it.isDir }.map {
            Folder("t:${it.trashName}", null, it.name, it.deletedAt, deletedAt = it.deletedAt, trashedRoot = true, path = "")
        }
        val trashedFiles = trash.filter { !it.isDir }.map {
            DriveFile(
                id = "t:${it.trashName}", folderId = null, name = it.name, mimeType = betterMime(it.mimeType, it.name), size = it.size,
                createdAt = it.deletedAt, messageId = it.fileId, remoteId = "", deletedAt = it.deletedAt, trashedRoot = true,
            )
        }
        return DriveIndex(folders = folders + trashedFolders, files = files + trashedFiles)
    }

    /** The server calls some media "application/octet-stream" (e.g. .ass); the app's own guess is better then. */
    private fun betterMime(server: String, name: String) =
        if (server == "application/octet-stream" || server.isBlank()) guessMimeType(name) else server

    /** Forgets the local copy (sign-out, or before signing in). */
    fun clearLocal() {
        musicBaseFile.delete(); musicPendingFile.delete()
        lastEtag = ""; musicEtag = ""
        local { DriveIndex() }
        persist()
    }

    // ---- Music library ----

    val music: StateFlow<MusicData> = _index.map { it.music ?: MusicData() }.stateIn(scope, SharingStarted.Eagerly, _index.value.music ?: MusicData())

    /** Without [sync] the change is only saved here for now. */
    @Synchronized
    fun changeMusic(sync: Boolean, change: (MusicData) -> MusicData) {
        local { idx -> idx.copy(music = change(idx.music ?: MusicData())) }
        if (sync) { runCatching { musicPendingFile.createNewFile() }; musicTrigger.tryEmit(Unit) }
    }

    /** Merges the server's music library with this computer's and saves the result on both. */
    private suspend fun syncMusic() = withContext(Dispatchers.IO) {
        if (!cloud.signedIn) return@withContext
        val client = cloud.client
        val remoteItem = client.stat(MUSIC_FILE)
        val remote: MusicData? = if (remoteItem != null && remoteItem.etag != musicEtag) {
            val tmp = File(AppDirs.cache, "music.remote.json")
            client.download(MUSIC_FILE, tmp)
            runCatching { json.decodeFromString<MusicData>(tmp.readText()) }.getOrNull().also { tmp.delete() }
        } else null
        val base = runCatching { json.decodeFromString<MusicData>(musicBaseFile.readText()) }.getOrNull()
        val pending = musicPendingFile.exists()
        if (remote != null) {
            local { idx ->
                val cur = idx.music ?: MusicData()
                idx.copy(music = if (pending) MusicData.merge(base, cur, remote) else MusicData.adopt(cur, remote))
            }
            musicEtag = remoteItem!!.etag
        }
        if (pending || remoteItem == null) {
            val ours = (index.value.music ?: MusicData()).pruned(index.value.files.mapTo(HashSet()) { it.id })
            val text = json.encodeToString(ours)
            val out = File(AppDirs.cache, "music.json").apply { parentFile.mkdirs(); writeText(text) }
            if (client.stat(APP_FOLDER) == null) runCatching { client.createFolder(APP_FOLDER) }
            musicEtag = client.upload(out, MUSIC_FILE).etag
            out.delete()
            musicBaseFile.writeText(text)
            musicPendingFile.delete()
        } else if (remote != null) {
            musicBaseFile.writeText(json.encodeToString(remote))
        }
    }

    companion object {
        /** The app's own folder on the server, hidden from the file list. */
        const val APP_FOLDER = "/.hexcloud"
        const val MUSIC_FILE = "$APP_FOLDER/music.json"
    }
}
