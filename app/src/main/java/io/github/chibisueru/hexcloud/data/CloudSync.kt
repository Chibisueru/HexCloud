package io.github.chibisueru.hexcloud.data

import android.content.Context
import io.github.chibisueru.hexcloud.data.db.DriveDao
import io.github.chibisueru.hexcloud.data.db.FileEntity
import io.github.chibisueru.hexcloud.data.db.FolderEntity
import io.github.chibisueru.hexcloud.nextcloud.Cloud
import io.github.chibisueru.hexcloud.shared.music.MusicData
import io.github.chibisueru.hexcloud.shared.nextcloud.NcException
import io.github.chibisueru.hexcloud.shared.nextcloud.NcItem
import io.github.chibisueru.hexcloud.shared.nextcloud.NcTrashItem
import io.github.chibisueru.hexcloud.shared.nextcloud.parentOf
import io.github.chibisueru.hexcloud.util.guessMimeType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** How long the server keeps trashed items by default. */
const val TRASH_DAYS = 30

sealed interface SyncState {
    data object Idle : SyncState
    data object Syncing : SyncState
    data class Failed(val message: String) : SyncState
}

/**
 * Keeps the local database in step with the Nextcloud server. The screens read the database;
 * [DriveRepository] changes it right away and hands the matching server change to [enqueue].
 * Changes run one after another in order; once a burst is through, everything is reloaded from
 * the server so the database shows the server's truth (the server wins on conflicts).
 *
 * The music library (playlists, likes, tags) lives in [MUSIC_FILE] on the server, merged three
 * ways with this phone's copy, so all devices share it.
 */
@OptIn(FlowPreview::class)
class CloudSync(
    context: Context,
    private val scope: CoroutineScope,
    private val dao: DriveDao,
    private val cloud: Cloud,
    private val settings: SettingsStore,
    private val music: MusicStore,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val musicBaseFile = File(context.filesDir, "music.base.json")
    private val musicPendingFile = File(context.filesDir, "music.pending")
    private val cacheDir = context.cacheDir

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state

    /** Problems the screens should show (e.g. a rename the server refused). */
    val errors = MutableSharedFlow<String>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private class Op(val label: String, val run: suspend () -> Unit, val done: CompletableDeferred<Unit>)
    private val ops = Channel<Op>(Channel.UNLIMITED)
    private val pending = AtomicInteger(0)
    private val loadMutex = Mutex()
    @Volatile private var lastEtag = ""
    @Volatile private var musicEtag = ""
    private val reloads = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val musicChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        scope.launch {
            for (op in ops) {
                try {
                    op.run()
                    op.done.complete(Unit)
                } catch (e: Exception) {
                    op.done.completeExceptionally(e)
                    report(e, op.label)
                }
                if (pending.decrementAndGet() == 0) runCatching { reload() }
            }
        }
        scope.launch { reloads.debounce(1_500).collect { runCatching { reload() } } }
        scope.launch { musicChanges.debounce(2_500).collect { runCatching { syncMusic() } } }
    }

    private fun report(e: Exception, what: String) {
        if (e is NcException && e.unauthorized) cloud.reportUnauthorized()
        val msg = "$what: ${e.message ?: e.javaClass.simpleName}"
        _state.value = SyncState.Failed(msg)
        errors.tryEmit(msg)
    }

    /** Sends a server change; it runs after the ones before it. */
    fun enqueue(label: String, run: suspend () -> Unit): CompletableDeferred<Unit> {
        val done = CompletableDeferred<Unit>()
        pending.incrementAndGet()
        ops.trySend(Op(label, run, done))
        return done
    }

    /** Waits until every change made so far has reached the server. */
    suspend fun awaitChanges() { runCatching { enqueue("Wait") {}.await() } }

    /** Reloads from the server soon (several calls in a row make one reload). */
    fun requestSync() { reloads.tryEmit(Unit) }

    /** The music library changed here: save it on the server soon. */
    fun requestMusicSync() {
        runCatching { musicPendingFile.createNewFile() }
        musicChanges.tryEmit(Unit)
    }

    /** Forgets this phone's copy (at sign-out, or before signing in). */
    suspend fun forgetLocal() = withContext(Dispatchers.IO) {
        lastEtag = ""; musicEtag = ""
        musicBaseFile.delete(); musicPendingFile.delete()
        music.update { MusicData() }
        dao.clearAll()
    }

    /** Reloads if anything changed on the server (cheap to call often). */
    suspend fun refreshIfChanged(): Boolean {
        if (!cloud.signedIn || pending.get() > 0) return false
        val etag = try { cloud.client.rootEtag() } catch (e: Exception) { report(e, "Couldn't reach the server"); return false }
        if (etag == lastEtag) return false
        reload(force = true)
        runCatching { syncMusic() }
        return true
    }

    /** Reloads everything from the server and saves the music library. */
    suspend fun syncNow() {
        reload(force = true)
        syncMusic()
    }

    /** Re-reads one folder (the server also looks for changes made outside Nextcloud there). */
    fun refreshFolder(path: String) {
        if (!cloud.signedIn) return
        scope.launch {
            val listed = runCatching { cloud.client.list(path) }.getOrNull() ?: return@launch
            val children = listed.filter { it.path != path && !hidden(it.path) }
            val folders = dao.allFolders().filter { it.deletedAt == null && parentOf(it.path) == path }.map { it.path }
            val files = dao.allFiles().filter { it.deletedAt == null && parentOf(it.remoteId) == path }
            val known = folders.toSet() + files.map { it.remoteId }
            val changed = known != children.map { it.path }.toSet() || children.any { c ->
                files.firstOrNull { it.remoteId == c.path }?.let { it.size != c.size || it.createdAt != c.modified } == true
            }
            if (changed) requestSync()
        }
    }

    private suspend fun reload(force: Boolean = false) = loadMutex.withLock {
        if (!cloud.signedIn) return@withLock
        if (!force && pending.get() > 0) return@withLock
        _state.value = SyncState.Syncing
        try {
            val client = cloud.client
            val etag = runCatching { client.rootEtag() }.getOrDefault("")
            val items = client.listAll().filterNot { hidden(it.path) }
            val trash = runCatching { client.trash() }.getOrDefault(emptyList())
            val (folders, files) = build(items, trash)
            if (pending.get() == 0) {
                // "Recently opened" is this phone's own.
                val opened = dao.allFiles().mapNotNull { f -> f.lastOpenedAt?.let { f.id to it } }.toMap()
                dao.replaceAll(folders, files.map { f -> opened[f.id]?.let { f.copy(lastOpenedAt = it) } ?: f })
            }
            lastEtag = etag
            settings.setLastSync(System.currentTimeMillis())
            _state.value = SyncState.Idle
        } catch (e: Exception) {
            report(e, "Couldn't load the drive")
        }
    }

    /** Hidden files and folders (names starting with a dot, the app's own folder too), like Nextcloud's web interface. */
    private fun hidden(path: String) = path.split('/').any { it.startsWith(".") }

    private fun build(items: List<NcItem>, trash: List<NcTrashItem>): Pair<List<FolderEntity>, List<FileEntity>> {
        val folderIds = items.filter { it.isDir }.associate { it.path to it.fileId.toString() }
        fun parentId(path: String) = parentOf(path).let { if (it == "/") null else folderIds[it] }
        val folders = items.filter { it.isDir }.map {
            FolderEntity(it.fileId.toString(), parentId(it.path), it.name, it.modified, starred = it.favorite, path = it.path, shared = it.shared)
        } + trash.filter { it.isDir }.map {
            FolderEntity("t:${it.trashName}", null, it.name, it.deletedAt, deletedAt = it.deletedAt, trashedRoot = true)
        }
        val files = items.filter { !it.isDir }.map {
            FileEntity(
                id = it.fileId.toString(), folderId = parentId(it.path), name = it.name, mimeType = betterMime(it.mimeType, it.name),
                size = it.size, createdAt = it.modified, messageId = it.fileId, remoteId = it.path,
                thumbRemoteId = if (it.hasPreview) "${it.fileId}-${it.etag}" else null, starred = it.favorite,
            )
        } + trash.filter { !it.isDir }.map {
            FileEntity(
                id = "t:${it.trashName}", folderId = null, name = it.name, mimeType = betterMime(it.mimeType, it.name), size = it.size,
                createdAt = it.deletedAt, messageId = it.fileId, remoteId = "", deletedAt = it.deletedAt, trashedRoot = true,
            )
        }
        return folders to files
    }

    private fun betterMime(server: String, name: String) =
        if (server == "application/octet-stream" || server.isBlank()) guessMimeType(name) else server

    /** Merges the server's music library with this phone's and saves the result on both. */
    private suspend fun syncMusic() = withContext(Dispatchers.IO) {
        if (!cloud.signedIn) return@withContext
        val client = cloud.client
        val remoteItem = client.stat(MUSIC_FILE)
        val remote: MusicData? = if (remoteItem != null && remoteItem.etag != musicEtag) {
            val tmp = File(cacheDir, "music.remote.json")
            client.download(MUSIC_FILE, tmp)
            runCatching { json.decodeFromString<MusicData>(tmp.readText()) }.getOrNull().also { tmp.delete() }
        } else null
        val base = runCatching { json.decodeFromString<MusicData>(musicBaseFile.readText()) }.getOrNull()
        val changedHere = musicPendingFile.exists()
        if (remote != null) {
            music.update { cur -> if (changedHere) MusicData.merge(base, cur, remote) else MusicData.adopt(cur, remote) }
            musicEtag = remoteItem!!.etag
        }
        if (changedHere || remoteItem == null) {
            val ours = music.data.value.pruned(dao.allFiles().mapTo(HashSet()) { it.id })
            val text = json.encodeToString(ours)
            val out = File(cacheDir, "music.json").apply { writeText(text) }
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
