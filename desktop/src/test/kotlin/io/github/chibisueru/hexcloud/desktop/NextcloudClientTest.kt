package io.github.chibisueru.hexcloud.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.chibisueru.hexcloud.shared.nextcloud.NcAccount
import io.github.chibisueru.hexcloud.shared.nextcloud.Nextcloud
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Nextcloud client against a fake server that answers like Nextcloud does. */
class NextcloudClientTest {
    private val requests = CopyOnWriteArrayList<String>()
    private val uploads = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    private val content = ByteArray(1000) { (it % 251).toByte() }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex -> handle(ex) }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val nc = Nextcloud(NcAccount(base, "chi bis", "secret"))

    @AfterTest fun stop() = server.stop(0)

    @Volatile private var lastHeaders: com.sun.net.httpserver.Headers? = null

    private fun handle(ex: HttpExchange) {
        lastHeaders = ex.requestHeaders
        val method = ex.requestMethod
        val path = ex.requestURI.rawPath
        requests += "$method $path ${ex.requestHeaders.getFirst("Range") ?: ""}${ex.requestHeaders.getFirst("Destination")?.let { " -> $it" } ?: ""}"
        val auth = ex.requestHeaders.getFirst("Authorization")
        if (auth != "Basic " + Base64.getEncoder().encodeToString("chi bis:secret".toByteArray())) return reply(ex, 401, "")
        val body = ex.requestBody.readBytes()
        when {
            method == "PROPFIND" && "${path.trimEnd('/')}/" in tree && ex.requestHeaders.getFirst("Depth") == "1" ->
                reply(ex, 207, multistatus(*tree.getValue("${path.trimEnd('/')}/").toTypedArray()))
            method == "PROPFIND" && path.contains("/trashbin/") -> reply(ex, 207, """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns" xmlns:oc="http://owncloud.org/ns" xmlns:nc="http://nextcloud.org/ns">
 <d:response><d:href>/remote.php/dav/trashbin/chi%20bis/trash/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/trashbin/chi%20bis/trash/old%20notes.txt.d1765000000</d:href><d:propstat><d:prop>
  <nc:trashbin-filename>old notes.txt</nc:trashbin-filename><nc:trashbin-original-location>Notes/old notes.txt</nc:trashbin-original-location>
  <nc:trashbin-deletion-time>1765000000</nc:trashbin-deletion-time><d:getcontentlength>12</d:getcontentlength><d:getcontenttype>text/plain</d:getcontenttype>
  <d:resourcetype/><oc:fileid>99</oc:fileid></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
</d:multistatus>""")
            method == "PROPFIND" -> reply(ex, 207, multistatus(item(path, dir = path.endsWith("/"), id = 50, size = body.size.toLong())))
            method == "GET" && path.endsWith(".mkv") -> {
                val range = ex.requestHeaders.getFirst("Range")
                if (range == null) { ex.sendResponseHeaders(200, content.size.toLong()); ex.responseBody.use { it.write(content) } }
                else {
                    val (a, b) = Regex("""bytes=(\d+)-(\d*)""").find(range)!!.destructured
                    val start = a.toInt(); val end = b.toIntOrNull() ?: (content.size - 1)
                    ex.responseHeaders.add("Content-Range", "bytes $start-$end/${content.size}")
                    ex.sendResponseHeaders(206, (end - start + 1).toLong())
                    ex.responseBody.use { it.write(content, start, end - start + 1) }
                }
            }
            method == "PUT" -> { uploads[path] = body; reply(ex, 201, "") }
            method == "MKCOL" || method == "MOVE" || method == "COPY" || method == "DELETE" || method == "PROPPATCH" -> reply(ex, if (method == "PROPPATCH") 207 else 201, "")
            else -> reply(ex, 405, "")
        }
    }

    private val u = "/remote.php/dav/files/chi%20bis"
    /** Folder listings (Depth: 1): the folder itself first, then its children. */
    private val tree: Map<String, List<String>> by lazy { mapOf(
        "$u/" to listOf(item("$u/", dir = true, id = 1), item("$u/Movies/", dir = true, id = 2, fav = true), item("$u/Music/", dir = true, id = 10)),
        "$u/Movies/" to listOf(item("$u/Movies/", dir = true, id = 2, fav = true), item("$u/Movies/Yu-Gi-Oh%21%205D%27s/", dir = true, id = 3)),
        "$u/Movies/Yu-Gi-Oh%21%205D%27s/" to listOf(
            item("$u/Movies/Yu-Gi-Oh%21%205D%27s/", dir = true, id = 3),
            item("$u/Movies/Yu-Gi-Oh%21%205D%27s/%5BUraharaShop%5D%2085%2B1.mkv", id = 4, size = 1000, type = "video/x-matroska", preview = true),
        ),
        "$u/Music/" to listOf(item("$u/Music/", dir = true, id = 10), item("$u/Music/Album%20%5BFLAC%5D/", dir = true, id = 11)),
        "$u/Music/Album%20%5BFLAC%5D/" to listOf(item("$u/Music/Album%20%5BFLAC%5D/", dir = true, id = 11), item("$u/Music/Album%20%5BFLAC%5D/CD1/", dir = true, id = 12)),
        "$u/Music/Album%20%5BFLAC%5D/CD1/" to listOf(
            item("$u/Music/Album%20%5BFLAC%5D/CD1/", dir = true, id = 12),
            item("$u/Music/Album%20%5BFLAC%5D/CD1/01%20Clear%20Mind.flac", id = 13, size = 5000, type = "audio/flac"),
        ),
    ) }

    private fun reply(ex: HttpExchange, code: Int, text: String) {
        val b = text.toByteArray()
        ex.sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong())
        if (b.isNotEmpty()) ex.responseBody.use { it.write(b) } else ex.close()
    }

    private fun multistatus(vararg items: String) = """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns" xmlns:oc="http://owncloud.org/ns" xmlns:nc="http://nextcloud.org/ns">${items.joinToString("")}</d:multistatus>"""

    private fun item(href: String, dir: Boolean = false, id: Long, size: Long = 0, type: String = "", fav: Boolean = false, preview: Boolean = false) = """
 <d:response><d:href>$href</d:href>
  <d:propstat><d:prop>
   <d:getlastmodified>Sun, 06 Dec 2026 20:05:53 GMT</d:getlastmodified>
   ${if (dir) "<d:resourcetype><d:collection/></d:resourcetype><oc:size>$size</oc:size>" else "<d:resourcetype/><d:getcontentlength>$size</d:getcontentlength><d:getcontenttype>$type</d:getcontenttype>"}
   <d:getetag>&quot;etag$id&quot;</d:getetag><oc:fileid>$id</oc:fileid><oc:favorite>${if (fav) 1 else 0}</oc:favorite><nc:has-preview>$preview</nc:has-preview>
  </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
  <d:propstat><d:prop><oc:missing/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat>
 </d:response>"""

    @Test fun `lists everything, nested folders included, with decoded paths, IDs and favorites`() = runBlocking {
        val all = nc.listAll().sortedBy { it.path }
        assertEquals(listOf(
            "/Movies", "/Movies/Yu-Gi-Oh! 5D's", "/Movies/Yu-Gi-Oh! 5D's/[UraharaShop] 85+1.mkv",
            "/Music", "/Music/Album [FLAC]", "/Music/Album [FLAC]/CD1", "/Music/Album [FLAC]/CD1/01 Clear Mind.flac",
        ), all.map { it.path })
        val video = all[2]
        assertEquals(4, video.fileId); assertEquals(1000, video.size); assertEquals("video/x-matroska", video.mimeType)
        assertEquals("/Movies/Yu-Gi-Oh! 5D's", video.parent); assertEquals("[UraharaShop] 85+1.mkv", video.name)
        assertTrue(video.hasPreview); assertTrue(all.first().favorite); assertTrue(all[1].isDir)
        assertEquals("etag4", video.etag)
        assertEquals(1796587553000, video.modified)
        assertEquals("audio/flac", all.last().mimeType)
        // Every folder was visited once.
        assertEquals(6, requests.count { it.startsWith("PROPFIND") })
    }

    @Test fun `encodes names in requests`() = runBlocking {
        nc.move("/Movies/a b!.mkv", "/Movies/c'd+e.mkv")
        val req = requests.last()
        assertTrue(req.startsWith("MOVE /remote.php/dav/files/chi%20bis/Movies/a%20b%21.mkv"), req)
        assertTrue(req.endsWith("/remote.php/dav/files/chi%20bis/Movies/c%27d%2Be.mkv"), req)
    }

    @Test fun `copies with everything inside, never over something`() = runBlocking {
        nc.copy("/Trip", "/Backup/Trip (2)")
        val headers = lastHeaders
        val req = requests.last()
        assertTrue(req.startsWith("COPY /remote.php/dav/files/chi%20bis/Trip"), req)
        assertTrue(req.endsWith("/remote.php/dav/files/chi%20bis/Backup/Trip%20%282%29"), req)
        assertEquals("infinity", headers!!.getFirst("Depth")); assertEquals("F", headers!!.getFirst("Overwrite"))
    }

    @Test fun `reads ranges for seeking and for music tags`() = runBlocking {
        nc.open("/Movies/x.mkv", 900).use { r -> assertContentEquals(content.copyOfRange(900, 1000), r.body.bytes()) }
        assertContentEquals(content.copyOfRange(10, 30), nc.readRange("/Movies/x.mkv", 10, 20))
    }

    @Test fun `downloads whole files`() = runBlocking {
        val dest = File.createTempFile("ncdl", ".mkv").apply { deleteOnExit() }
        var last = 0f
        nc.download("/Movies/x.mkv", dest) { last = it }
        assertContentEquals(content, dest.readBytes()); assertEquals(1f, last)
    }

    @Test fun `reads the trash`() = runBlocking {
        val t = nc.trash().single()
        assertEquals("old notes.txt.d1765000000", t.trashName); assertEquals("old notes.txt", t.name)
        assertEquals("/Notes/old notes.txt", t.originalPath); assertEquals(1765000000000, t.deletedAt); assertEquals(99, t.fileId)
    }

    @Test fun `uploads big files in chunks`() = runBlocking {
        val src = File.createTempFile("big", ".bin").apply { deleteOnExit() }
        val data = ByteArray((Nextcloud.CHUNK + 1234).toInt()) { (it % 7).toByte() }
        src.writeBytes(data)
        nc.upload(src, "/Big file.bin")
        val chunks = uploads.keys.filter { "/uploads/" in it }.sorted()
        assertEquals(2, chunks.size, chunks.toString())
        assertContentEquals(data, chunks.map { uploads[it]!! }.reduce { a, b -> a + b })
        assertTrue(requests.any { it.startsWith("MOVE /remote.php/dav/uploads/chi%20bis/") && it.endsWith("/files/chi%20bis/Big%20file.bin") }, requests.toString())
    }

    @Test fun `small files go up in one request`() = runBlocking {
        val src = File.createTempFile("small", ".txt").apply { deleteOnExit(); writeText("hello") }
        nc.upload(src, "/Notes/hi.txt")
        assertEquals("hello", String(uploads["/remote.php/dav/files/chi%20bis/Notes/hi.txt"]!!))
    }
}
