package io.github.chibisueru.hexcloud.desktop.transfer

import com.github.luben.zstd.ZstdOutputStream
import io.github.chibisueru.hexcloud.desktop.data.Drive
import io.github.chibisueru.hexcloud.desktop.data.safeFileName
import io.github.chibisueru.hexcloud.desktop.nextcloud.NcFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.io.File
import java.util.Date

/** "Photos" → "Photos.tar.zst". */
fun archiveName(folderName: String) = safeFileName(folderName) + ".tar.zst"

/**
 * A drive folder saved as one .tar.zst: the folder at the top, with its files and subfolders
 * (empty ones too) inside, as on the server. Opens with `tar -xf` and most archive managers.
 */
object FolderArchive {
    /** Writes the archive into [dir] ("Photos (2).tar.zst" if the name is taken) and returns it. */
    suspend fun write(drive: Drive, files: NcFiles, folderId: String, dir: File, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val root = drive.folder(folderId)?.takeIf { it.deletedAt == null } ?: error("The folder no longer exists")
        val idx = drive.index.value
        val live = idx.folders.filter { it.deletedAt == null }
        val tree = drive.descendantsOf(folderId, live)
        val byId = live.associateBy { it.id }
        // Each folder's path inside the archive, "Photos/2026/Summer".
        val paths = HashMap<String, String>()
        fun pathOf(id: String): String = paths.getOrPut(id) {
            val f = byId.getValue(id)
            if (id == folderId) f.name.replace('/', '-') else pathOf(f.parentId!!) + "/" + f.name.replace('/', '-')
        }
        val folders = tree.sortedBy { pathOf(it) }
        val contents = idx.files.filter { it.deletedAt == null && it.folderId in tree }
            .sortedWith(compareBy({ pathOf(it.folderId!!) }, { it.name }))
        val total = contents.sumOf { it.size }.coerceAtLeast(1)

        dir.mkdirs()
        val dest = freeFile(dir, root.name)
        val part = File(dir, ".${dest.name}.part")
        val temp = File(dir, ".${dest.name}.download")
        try {
            ZstdOutputStream(part.outputStream().buffered(1 shl 20), 3).use { zstd ->
                // Uses the cores while big folders compress; media hardly shrinks, so it's quick anyway.
                runCatching { zstd.setWorkers(Runtime.getRuntime().availableProcessors().coerceIn(1, 8)) }
                TarArchiveOutputStream(zstd).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                    for (id in folders) {
                        val entry = TarArchiveEntry(pathOf(id) + "/")
                        byId[id]?.createdAt?.takeIf { it > 0 }?.let { entry.setModTime(Date(it)) }
                        tar.putArchiveEntry(entry); tar.closeArchiveEntry()
                    }
                    var done = 0L
                    for (f in contents) {
                        currentCoroutineContext().ensureActive()
                        val (src, isTemp) = files.fetchOnce(f, temp) { p -> onProgress(((done + p * f.size) / total).toFloat().coerceIn(0f, 0.99f)) }
                        try {
                            val entry = TarArchiveEntry(pathOf(f.folderId!!) + "/" + f.name.replace('/', '-'))
                            entry.size = src.length()
                            if (f.createdAt > 0) entry.setModTime(Date(f.createdAt))
                            tar.putArchiveEntry(entry)
                            src.inputStream().use { it.copyTo(tar, 1 shl 20) }
                            tar.closeArchiveEntry()
                        } finally {
                            if (isTemp) temp.delete()
                        }
                        done += f.size
                        onProgress((done.toFloat() / total).coerceIn(0f, 0.99f))
                    }
                }
            }
            if (!part.renameTo(dest)) error("Couldn't save ${dest.name}")
            dest
        } catch (e: Throwable) {
            part.delete(); temp.delete()
            throw e
        }
    }

    /** [dir]/"Name.tar.zst", or "Name (2).tar.zst" and so on if that exists. */
    private fun freeFile(dir: File, folderName: String): File {
        val base = safeFileName(folderName)
        var candidate = File(dir, "$base.tar.zst")
        var n = 2
        while (candidate.exists()) candidate = File(dir, "$base ($n).tar.zst").also { n++ }
        return candidate
    }
}
