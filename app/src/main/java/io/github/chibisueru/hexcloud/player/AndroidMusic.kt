package io.github.chibisueru.hexcloud.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.chibisueru.hexcloud.AppContainer
import io.github.chibisueru.hexcloud.shared.music.ByteSource
import io.github.chibisueru.hexcloud.shared.music.FolderCovers
import io.github.chibisueru.hexcloud.shared.music.MusicData
import io.github.chibisueru.hexcloud.shared.music.MusicPlatform
import io.github.chibisueru.hexcloud.shared.music.TrackFile
import io.github.chibisueru.hexcloud.shared.music.TrackFolder
import io.github.chibisueru.hexcloud.util.FileKind
import io.github.chibisueru.hexcloud.util.kindOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.RandomAccessFile

/** The music library's way to the drive, the server and the player. */
class AndroidMusic(private val c: AppContainer) : MusicPlatform {
    override val files = c.dao.liveFiles().map { list ->
        list.filter { kindOf(it.mimeType, it.name) == FileKind.AUDIO }.map { TrackFile(it.id, it.folderId, it.name, it.mimeType, it.size, it.createdAt, it.starred) }
    }.distinctUntilChanged()
    override val folders = combine(c.dao.liveFoldersFlow(), c.dao.liveFiles()) { list, files ->
        val plain = list.map { TrackFolder(it.id, it.parentId, it.name) }
        val covers = FolderCovers.pick(files.map { TrackFile(it.id, it.folderId, it.name, it.mimeType, it.size, it.createdAt, it.starred) }, plain)
        plain.map { it.copy(cover = covers[it.id]) }
    }.distinctUntilChanged()
    override val data get() = c.musicStore.data
    override fun change(sync: Boolean, change: (MusicData) -> MusicData) {
        c.musicStore.update(change)
        if (sync) c.sync.requestMusicSync()
    }
    override val control get() = c.music
    override val online = combine(c.cloud.account, c.settings.flow) { acc, s -> acc != null && s.isConfigured }
    override val networkAllowed = combine(c.network.onWifi, c.settings.flow) { wifi, s -> wifi || s.musicMobileData }

    override suspend fun open(id: String): ByteSource {
        val file = c.dao.file(id) ?: throw IOException("The file is gone")
        val client = c.cloud.client
        return object : ByteSource {
            override val size = file.size
            override suspend fun read(offset: Long, length: Int): ByteArray {
                val want = minOf(length.toLong(), size - offset).toInt()
                if (want <= 0) return ByteArray(0)
                // Fetches just this part of the file.
                val bytes = client.readRange(file.remoteId, offset, want)
                if (bytes.size < want) throw IOException("Part of the file didn't arrive")
                return bytes
            }
        }
    }

    override fun trash(id: String) { c.scope.launch { c.repository.trash(listOf(id), emptyList()) } }
    override fun untrash(id: String) { c.scope.launch { c.repository.restore(listOf(id), emptyList()) } }
    override fun download(ids: List<String>) { c.scope.launch { ids.forEach { id -> c.repository.fileById(id)?.let { c.repository.enqueueDownload(it) } } } }

    override fun decode(image: ByteArray): ImageBitmap? = BitmapFactory.decodeByteArray(image, 0, image.size)?.asImageBitmap()

    override fun shrink(image: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        val side = minOf(bounds.outWidth, bounds.outHeight)
        if (side <= 0) return null
        var sample = 1
        while (side / (sample * 2) >= SIZE) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(image, 0, image.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = minOf(1f, SIZE.toFloat() / minOf(bmp.width, bmp.height))
        val small = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }

    override val dataDir get() = c.context.filesDir
    override val cacheDir get() = c.context.cacheDir

    private companion object { const val SIZE = 500 }
}
