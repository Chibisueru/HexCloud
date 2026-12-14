package io.github.chibisueru.hexcloud.desktop.media

import io.github.chibisueru.hexcloud.desktop.data.DriveFile
import io.github.chibisueru.hexcloud.desktop.nextcloud.Cloud
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Serves drive files to the built-in players over HTTP on 127.0.0.1, straight from the
 * Nextcloud server: every range a player asks for is fetched from the server from that byte on,
 * so playback starts at once and seeking jumps anywhere. The players never see the account's
 * password. A random token in every URL keeps other programs on the computer out.
 */
class StreamServer(private val cloud: Cloud) {
    private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val known = ConcurrentHashMap<String, DriveFile>()
    private val server by lazy {
        RangeServer { path ->
            val parts = path.removePrefix("/f/").split('/')
            val file = if (parts.size == 2 && parts[0] == token) known[parts[1]] else null
            file?.let { CloudSource(it) }
        }
    }

    /** The address a player opens for [file]. */
    fun urlFor(file: DriveFile): String {
        known[file.id] = file
        return "http://127.0.0.1:${server.port}/f/$token/${file.id}"
    }

    /** Reads a drive file from the server, one HTTP range request per player request. */
    private inner class CloudSource(private val file: DriveFile) : RangeSource {
        override val size get() = file.size
        override val contentType get() = file.mimeType
        private var response: Response? = null
        private var input: InputStream? = null
        private var at = -1L

        override fun onStart(start: Long) = reopen(start)

        private fun reopen(pos: Long) {
            close()
            val r = cloud.client.open(file.remoteId, pos)
            response = r
            input = r.body.byteStream()
            at = pos
        }

        override fun read(pos: Long, buf: ByteArray, max: Int): Int {
            // A connection that drops (the server or a proxy closing it, often while the player sat
            // paused with enough buffered) is picked up again from the same byte, instead of the
            // file seeming to end there, which made the music skip to the next song.
            var attempt = 0
            while (true) {
                try {
                    if (input == null || pos != at) reopen(pos)
                    val n = input!!.read(buf, 0, max)
                    if (n < 0) throw IOException("The server ended the file early at $pos")
                    at += n
                    return n
                } catch (e: IOException) {
                    close()
                    if (++attempt > 4) throw e
                    Thread.sleep(300L * attempt)
                }
            }
        }

        override fun close() {
            runCatching { response?.close() }
            response = null; input = null; at = -1
        }
    }
}
