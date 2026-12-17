@file:OptIn(UnstableApi::class)

package io.github.chibisueru.hexcloud.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import io.github.chibisueru.hexcloud.data.db.DriveDao
import io.github.chibisueru.hexcloud.nextcloud.Cloud
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import java.io.IOException
import java.io.InputStream

/**
 * Lets ExoPlayer play a drive file straight from the Nextcloud server: opening at a position asks
 * the server for the file from that byte on (an HTTP range request), so playback starts at once
 * and seeking jumps anywhere.
 *
 * URIs look like `hexcloud://<fileId>`.
 */
class CloudDataSource(private val dao: DriveDao, private val cloud: Cloud, private val pick: (String) -> String = { it }) : BaseDataSource(/* isNetwork = */ true) {

    /** [pick]: the file to read for a song kept as one with copies (the smallest on mobile data). */
    class Factory(private val dao: DriveDao, private val cloud: Cloud, private val pick: (String) -> String = { it }) : DataSource.Factory {
        override fun createDataSource(): DataSource = CloudDataSource(dao, cloud, pick)
    }

    companion object {
        const val SCHEME = "hexcloud"
        fun uriFor(fileId: String): Uri = Uri.parse("$SCHEME://$fileId")
        /** The copy chosen when a song started: seeking reads on from the same file. */
        private val chosen = java.util.concurrent.ConcurrentHashMap<String, String>()
    }

    private var uri: Uri? = null
    private var response: Response? = null
    private var input: InputStream? = null
    private var bytesRemaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val asked = dataSpec.uri.host ?: throw IOException("Bad URI ${dataSpec.uri}")
        val id = if (dataSpec.position == 0L) pick(asked).also { chosen[asked] = it } else chosen[asked] ?: asked
        val entity = runBlocking { dao.file(id) }
            ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        val size = entity.size
        if (dataSpec.position > size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else size - dataSpec.position
        if (bytesRemaining > 0) {
            val r = try { cloud.client.open(entity.remoteId, dataSpec.position) } catch (e: IOException) {
                throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
            }
            response = r
            input = r.body.byteStream()
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val n = (input ?: throw IOException("Not open")).read(buffer, offset, minOf(length.toLong(), bytesRemaining).toInt())
        if (n == -1) return C.RESULT_END_OF_INPUT
        bytesRemaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        try {
            response?.close()
        } finally {
            response = null
            input = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
