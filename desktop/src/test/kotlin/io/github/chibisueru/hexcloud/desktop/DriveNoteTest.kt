package io.github.chibisueru.hexcloud.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.chibisueru.hexcloud.shared.nextcloud.NcAccount
import io.github.chibisueru.hexcloud.shared.nextcloud.Nextcloud
import io.github.chibisueru.hexcloud.shared.notes.DriveNote
import io.github.chibisueru.hexcloud.shared.notes.NotesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** A Markdown file in the drive, written from the app, against a WebDAV server that checks versions like Nextcloud's. */
class DriveNoteTest {
    private val files = ConcurrentHashMap<String, Pair<String, String>>() // path -> (text, etag)
    private var version = 0
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex -> handle(ex) }
        start()
    }
    private val nc = Nextcloud(NcAccount("http://127.0.0.1:${server.address.port}", "me", "pw"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest fun stop() { scope.cancel(); server.stop(0) }

    @Synchronized private fun stamp() = "v${++version}"

    private fun handle(ex: HttpExchange) {
        val path = URLDecoder.decode(ex.requestURI.rawPath.substringAfter("/remote.php/dav/files/me"), "UTF-8")
        val body = ex.requestBody.readBytes().decodeToString()
        val now = files[path]
        fun reply(code: Int, text: String = "", etag: String? = null) {
            etag?.let { ex.responseHeaders.add("ETag", "\"$it\"") }
            val b = text.toByteArray()
            ex.sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong())
            ex.responseBody.use { it.write(b) }
        }
        when (ex.requestMethod) {
            "GET" -> if (now == null) reply(404) else reply(200, now.first, now.second)
            "PUT" -> {
                val match = ex.requestHeaders.getFirst("If-Match")?.trim('"')
                if (ex.requestHeaders.getFirst("If-None-Match") == "*" && now != null) return reply(412)
                if (match != null && now?.second != match) return reply(412)
                val e = stamp(); files[path] = body to e; reply(201, etag = e)
            }
            "PROPFIND" -> if (now == null) reply(404) else reply(207, """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/remote.php/dav/files/me$path</d:href><d:propstat><d:prop><d:getetag>"${now.second}"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""")
            "MOVE" -> {
                val to = URLDecoder.decode(java.net.URI(ex.requestHeaders.getFirst("Destination")).rawPath.substringAfter("/remote.php/dav/files/me"), "UTF-8")
                files[to] = files.remove(path)!!; reply(201)
            }
            else -> reply(405)
        }
    }

    /** Someone else changes the file. */
    private fun elsewhere(path: String, text: String) { files[path] = text to stamp() }

    @Test
    fun writesMergesAndKeepsBoth() = runBlocking {
        val path = DriveNote.createIn(nc, "/Docs")
        assertEquals("/Docs/New note.md", path)
        assertEquals("/Docs/New note 2.md", DriveNote.createIn(nc, "/Docs"), "a name that's taken isn't overwritten")

        val note = DriveNote(scope, { nc }, path, "Laptop")
        note.load()
        note.edit("Trip\n- tickets\n- hotel\n- bags"); note.save()
        assertEquals("Trip\n- tickets\n- hotel\n- bags", files[path]!!.first)
        assertFalse(note.dirty)

        // Changed elsewhere on another line: put together.
        elsewhere(path, "Trip\n- tickets\n- hotel\n- bags packed")
        note.edit("Trip\n- train tickets\n- hotel\n- bags"); note.save()
        assertEquals("Trip\n- train tickets\n- hotel\n- bags packed", files[path]!!.first)
        assertEquals("Trip\n- train tickets\n- hotel\n- bags packed", note.text)
        assertNull(note.conflict)

        // The same line: waits.
        elsewhere(path, "Trip\n- train tickets\n- hostel\n- bags packed")
        note.edit("Trip\n- train tickets\n- camping\n- bags packed"); note.save()
        assertEquals("Trip\n- train tickets\n- hostel\n- bags packed", note.conflict)
        assertEquals("Trip\n- train tickets\n- hostel\n- bags packed", files[path]!!.first, "nothing overwritten")

        note.resolve(NotesStore.Keep.BOTH)
        Thread.sleep(500)
        assertEquals("Trip\n- train tickets\n- camping\n- bags packed", files["/Docs/New note (from Laptop).md"]!!.first)
        assertEquals("Trip\n- train tickets\n- hostel\n- bags packed", note.text)

        // Closing a "New note" names it after its title.
        note.close()
        assertEquals("/Docs/Trip.md", note.path)
        assertEquals("Trip\n- train tickets\n- hostel\n- bags packed", files["/Docs/Trip.md"]!!.first)
    }
}
