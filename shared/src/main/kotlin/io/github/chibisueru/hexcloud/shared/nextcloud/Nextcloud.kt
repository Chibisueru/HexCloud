package io.github.chibisueru.hexcloud.shared.nextcloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import org.w3c.dom.Element
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** A signed-in Nextcloud account: the server, the user, and an app password made for this device. */
@Serializable
data class NcAccount(val server: String, val user: String, val appPassword: String, val displayName: String = "")

/** A file or folder on the server. [path] is relative to the user's files, starts with "/", and is decoded. */
data class NcItem(
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val modified: Long,
    val mimeType: String,
    val fileId: Long,
    val etag: String,
    val favorite: Boolean,
    val hasPreview: Boolean,
    /** Shared with other people, or shared with this user by someone else (the top folder of the share). */
    val shared: Boolean = false,
) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/')
    val parent: String get() = parentOf(path)
}

/** An item in the server's trash bin. [trashName] is its name inside the trash (e.g. "x.mkv.d1765000000"). */
data class NcTrashItem(
    val trashName: String,
    val name: String,
    val originalPath: String,
    val deletedAt: Long,
    val isDir: Boolean,
    val size: Long,
    val mimeType: String,
    val fileId: Long,
)

/** How something is shared: with a person, a group, by a link anyone can open, or something this app only lists. */
enum class ShareKind(val code: Int) {
    USER(0), GROUP(1), LINK(3), EMAIL(4), FEDERATED(6), OTHER(-1);
    companion object { fun of(code: Int) = entries.firstOrNull { it.code == code } ?: OTHER }
}

/** What a share allows, as Nextcloud counts it. */
object SharePermission {
    const val READ = 1; const val UPDATE = 2; const val CREATE = 4; const val DELETE = 8; const val SHARE = 16
    /** Read only, or able to change things: in a folder, also add and delete. */
    fun of(edit: Boolean, folder: Boolean) = if (!edit) READ else if (folder) READ or UPDATE or CREATE or DELETE else READ or UPDATE
    fun canEdit(permissions: Int) = permissions and UPDATE != 0
}

/** One share of a file or folder. [expires] is "yyyy-MM-dd". */
data class NcShare(
    val id: String,
    val kind: ShareKind,
    val shareWith: String?,
    val shareWithName: String?,
    val permissions: Int,
    val expires: String?,
    val url: String?,
    val hasPassword: Boolean,
    val label: String?,
    val path: String,
    val owner: String,
) {
    val canEdit get() = SharePermission.canEdit(permissions)
}

/** Someone (or a group) a file can be shared with. */
data class NcSharee(val kind: ShareKind, val shareWith: String, val name: String, val detail: String?)

/** A note in the Notes app (it's a file too: [id] is its file ID, [path] where it is). */
@Serializable
data class NcNote(
    val id: Long,
    val etag: String = "",
    val title: String = "",
    val content: String = "",
    val category: String = "",
    val favorite: Boolean = false,
    /** Seconds. */
    val modified: Long = 0,
    val readonly: Boolean = false,
    @kotlinx.serialization.SerialName("internalPath") val path: String = "",
)

/** The Notes app's settings: where notes are and what ending their files get. */
@Serializable
data class NcNotesSettings(val notesPath: String = "Notes", val fileSuffix: String = ".md")

/** The note changed on the server since [NcNote.etag] was read: here's how it is now. */
class NoteChangedException(val current: NcNote) : IOException("The note was changed elsewhere")

class NcException(message: String, val code: Int = 0) : IOException(message) {
    val unauthorized get() = code == 401
}

/** "/a/b/c" -> "/a/b"; "/a" -> "/". */
fun parentOf(path: String): String {
    val p = path.trimEnd('/')
    val i = p.lastIndexOf('/')
    return if (i <= 0) "/" else p.substring(0, i)
}

fun childPath(parent: String, name: String) = if (parent == "/" || parent.isEmpty()) "/$name" else "${parent.trimEnd('/')}/$name"

/** What [NcLogin.start] gives: open [loginUrl] in a browser, then poll until the user approves. */
data class NcLoginStart(val loginUrl: String, val pollEndpoint: String, val token: String)

/** Nextcloud's browser login (Login Flow v2): the user approves in their browser, the app gets its own app password. */
class NcLogin(private val http: OkHttpClient = Nextcloud.defaultHttp()) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Adds https:// when no scheme is given and drops trailing slashes. */
    fun normalize(server: String): String {
        var s = server.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        return s
    }

    suspend fun start(server: String): NcLoginStart = withContext(Dispatchers.IO) {
        val base = normalize(server)
        val req = Request.Builder().url("$base/index.php/login/v2").post(ByteArray(0).toRequestBody())
            .header("User-Agent", Nextcloud.USER_AGENT).build()
        val body = http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw NcException(
                if (r.code == 404) "No Nextcloud found at $base" else "The server answered ${r.code}", r.code,
            )
            r.body.string()
        }
        val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: throw NcException("No Nextcloud found at $base")
        val poll = o["poll"]!!.jsonObject
        NcLoginStart(o.str("login")!!, poll.str("endpoint")!!, poll.str("token")!!)
    }

    /** The account once the user has approved in the browser; null while still waiting. */
    suspend fun poll(start: NcLoginStart): NcAccount? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(start.pollEndpoint)
            .post("token=${start.token}".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .header("User-Agent", Nextcloud.USER_AGENT).build()
        http.newCall(req).execute().use { r ->
            when {
                r.code == 404 -> null
                !r.isSuccessful -> throw NcException("Login failed (${r.code})", r.code)
                else -> {
                    val o = json.parseToJsonElement(r.body.string()).jsonObject
                    NcAccount(normalize(o.str("server")!!), o.str("loginName")!!, o.str("appPassword")!!)
                }
            }
        }
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
}

/** WebDAV and OCS calls for one account. All calls block; the suspend ones move to the IO dispatcher. */
/** See [Nextcloud.quota]. */
data class NcQuota(val used: Long, val free: Long, val limited: Boolean, val reserved: Long = 0) {
    val total get() = used + free
    val fraction get() = if (total > 0) used.toFloat() / total else 0f
}

class Nextcloud(val account: NcAccount, private val http: OkHttpClient = defaultHttp()) {
    private val auth = Credentials.basic(account.user, account.appPassword, Charsets.UTF_8)
    private val davRoot = "${account.server}/remote.php/dav"
    private val filesRoot = "$davRoot/files/${encodeSegment(account.user)}"
    /** The href prefix of the user's files as the server writes it (path only, encoded). */
    private val filesHrefPrefix = java.net.URI(filesRoot).rawPath.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }

    fun fileUrl(path: String) = filesRoot + encodePath(path)

    /** Headers a player needs to fetch [fileUrl] itself. */
    val authHeader: String get() = auth

    private fun request(url: String) = Request.Builder().url(url).header("Authorization", auth).header("User-Agent", USER_AGENT)

    private fun call(req: Request): Response {
        val r = http.newCall(req).execute()
        if (!r.isSuccessful && r.code != 207) {
            val code = r.code
            val msg = r.body.string().let { davError(it) } ?: r.message.ifBlank { "HTTP $code" }
            r.close()
            throw NcException(
                when (code) {
                    401 -> "Signed out by the server. Sign in again."
                    403 -> "Not allowed: $msg"
                    404 -> "Not found"
                    405, 409 -> msg
                    412 -> "Something with that name already exists"
                    423 -> "The file is locked"
                    507 -> "The server is out of space"
                    else -> "Server error $code: $msg"
                }, code,
            )
        }
        return r
    }

    private fun davError(body: String): String? =
        Regex("<s:message>(.*?)</s:message>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    // ---- Listing ----

    /** The folder itself (first) and its direct children. */
    suspend fun list(path: String): List<NcItem> = withContext(Dispatchers.IO) { propfind(fileUrl(path), depth = "1") }

    /** One item, or null if it doesn't exist. */
    suspend fun stat(path: String): NcItem? = withContext(Dispatchers.IO) {
        try { propfind(fileUrl(path), depth = "0").firstOrNull() } catch (e: NcException) { if (e.code == 404) null else throw e }
    }

    /** Changes whenever anything below the user's root changes. */
    suspend fun rootEtag(): String = withContext(Dispatchers.IO) {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/></d:prop></d:propfind>"""
        val r = call(request(fileUrl("/")).method("PROPFIND", body.toRequestBody(XML)).header("Depth", "0").build())
        val text = r.use { it.body.string() }
        Regex("<d:getetag>\"?([^<\"]*)\"?</d:getetag>").find(text)?.groupValues?.get(1) ?: ""
    }

    /**
     * Every file and folder the user has, external storages included, read folder by folder.
     * (Nextcloud's SEARCH would be one request, but it leaves out most of what's on external
     * storages. Visiting each folder also makes the server notice changes made on such disks.)
     */
    suspend fun listAll(): List<NcItem> = withContext(Dispatchers.IO) { crawl() }

    private suspend fun crawl(): List<NcItem> = coroutineScope {
        val out = java.util.concurrent.ConcurrentLinkedQueue<NcItem>()
        val gate = Semaphore(8)
        suspend fun visit(path: String) {
            val children = gate.withPermit { propfind(fileUrl(path), depth = "1") }.filter { it.path != path }
            out += children
            children.filter { it.isDir }.map { async { visit(it.path) } }.awaitAll()
        }
        visit("/")
        out.toList()
    }

    private fun propfind(url: String, depth: String): List<NcItem> {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns" xmlns:nc="http://nextcloud.org/ns"><d:prop>$PROPS</d:prop></d:propfind>"""
        val r = call(request(url).method("PROPFIND", body.toRequestBody(XML)).header("Depth", depth).build())
        return r.use { parseItems(it.body.byteStream()) }
    }

    private fun parseItems(input: InputStream): List<NcItem> {
        val doc = xmlFactory().newDocumentBuilder().parse(input)
        val out = ArrayList<NcItem>()
        val responses = doc.getElementsByTagNameNS(DAV, "response")
        for (i in 0 until responses.length) {
            val resp = responses.item(i) as Element
            val href = resp.child(DAV, "href")?.textContent ?: continue
            val prop = okProp(resp) ?: continue
            val path = hrefToPath(href) ?: continue
            val isDir = prop.child(DAV, "resourcetype")?.child(DAV, "collection") != null
            out += NcItem(
                path = if (path.length > 1) path.trimEnd('/') else path,
                isDir = isDir,
                size = (if (isDir) prop.text(OC, "size") else prop.text(DAV, "getcontentlength"))?.toLongOrNull() ?: 0,
                modified = prop.text(DAV, "getlastmodified")?.let(::parseHttpDate) ?: 0,
                mimeType = if (isDir) "inode/directory" else prop.text(DAV, "getcontenttype") ?: "application/octet-stream",
                fileId = prop.text(OC, "fileid")?.toLongOrNull() ?: 0,
                etag = prop.text(DAV, "getetag")?.trim('"') ?: "",
                favorite = prop.text(OC, "favorite") == "1",
                hasPreview = prop.text(NC, "has-preview") == "true",
                shared = prop.child(OC, "share-types")?.getElementsByTagNameNS(OC, "share-type")?.length.let { (it ?: 0) > 0 } ||
                    (prop.text(NC, "mount-type") == "shared" && prop.text(NC, "is-mount-root") == "true"),
            )
        }
        return out
    }

    private fun hrefToPath(href: String): String? {
        val raw = runCatching { java.net.URI(href).rawPath }.getOrNull() ?: href
        if (!raw.startsWith(filesHrefPrefix)) return null
        return decodePath(raw.removePrefix(filesHrefPrefix)).ifEmpty { "/" }
    }

    // ---- Changes ----

    suspend fun createFolder(path: String) = withContext(Dispatchers.IO) {
        call(request(fileUrl(path)).method("MKCOL", null).build()).close()
    }

    /** Renames or moves. Fails if something already has the new path. */
    suspend fun move(from: String, to: String) = withContext(Dispatchers.IO) {
        call(request(fileUrl(from)).method("MOVE", null).header("Destination", fileUrl(to)).header("Overwrite", "F").build()).close()
    }

    /** Copies a file, or a folder with everything inside. Fails if something already has the new path. */
    suspend fun copy(from: String, to: String) = withContext(Dispatchers.IO) {
        call(request(fileUrl(from)).method("COPY", null).header("Destination", fileUrl(to)).header("Overwrite", "F").header("Depth", "infinity").build()).close()
    }

    /** Moves to the server's trash bin (or deletes, where the trash bin is off). */
    suspend fun delete(path: String) = withContext(Dispatchers.IO) {
        call(request(fileUrl(path)).delete().build()).close()
    }

    suspend fun setFavorite(path: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        val body = """<?xml version="1.0"?><d:propertyupdate xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns"><d:set><d:prop><oc:favorite>${if (favorite) 1 else 0}</oc:favorite></d:prop></d:set></d:propertyupdate>"""
        call(request(fileUrl(path)).method("PROPPATCH", body.toRequestBody(XML)).build()).close()
    }

    // ---- Reading ----

    /** Opens the file from byte [start] on. The caller closes the response. */
    fun open(path: String, start: Long = 0): Response {
        val b = request(fileUrl(path)).get()
        if (start > 0) b.header("Range", "bytes=$start-")
        val r = call(b.build())
        if (start > 0 && r.code != 206) { r.close(); throw NcException("The server can't seek in this file") }
        return r
    }

    /** Reads [length] bytes from [offset]. */
    suspend fun readRange(path: String, offset: Long, length: Int): ByteArray = withContext(Dispatchers.IO) {
        val r = call(request(fileUrl(path)).get().header("Range", "bytes=$offset-${offset + length - 1}").build())
        r.use { if (it.code == 206) it.body.bytes() else it.body.byteStream().use { s -> s.skipFully(offset); s.readNBytesCompat(length) } }
    }

    /** Downloads the whole file to [dest] (replacing it). [onProgress] gets 0..1. */
    suspend fun download(path: String, dest: File, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        dest.parentFile?.mkdirs()
        val part = File(dest.parentFile, dest.name + ".part")
        call(request(fileUrl(path)).get().build()).use { r ->
            val total = r.body.contentLength()
            r.body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActiveCompat()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        if (!part.renameTo(dest)) { dest.delete(); if (!part.renameTo(dest)) throw IOException("Couldn't save ${dest.name}") }
    }

    /** A text file's text and its etag (version). */
    suspend fun readText(path: String): Pair<String, String> = withContext(Dispatchers.IO) {
        call(request(fileUrl(path)).get().build()).use { r -> r.body.string() to (r.header("ETag") ?: r.header("OC-ETag") ?: "").trim('"') }
    }

    /**
     * Writes a text file; its new etag. [ifMatch]: only if it's still at that version, [create]:
     * only if there's no file there yet. Either refused throws [NcException] with code 412.
     */
    suspend fun writeText(path: String, text: String, ifMatch: String? = null, create: Boolean = false): String = withContext(Dispatchers.IO) {
        val b = request(fileUrl(path)).put(text.toRequestBody("text/markdown; charset=utf-8".toMediaType()))
        if (!ifMatch.isNullOrEmpty()) b.header("If-Match", "\"$ifMatch\"")
        if (create) b.header("If-None-Match", "*")
        call(b.build()).use { r -> (r.header("ETag") ?: r.header("OC-ETag") ?: "").trim('"') }
    }

    /** A preview image (PNG/JPEG bytes), or null if the server has none for this file. */
    suspend fun preview(fileId: Long, size: Int): ByteArray? = withContext(Dispatchers.IO) {
        val url = "${account.server}/index.php/core/preview?fileId=$fileId&x=$size&y=$size&a=1&forceIcon=0"
        runCatching { http.newCall(request(url).get().build()).execute().use { if (it.isSuccessful) it.body.bytes() else null } }.getOrNull()
    }

    // ---- Uploading ----

    /**
     * Uploads [file] to [path], replacing what's there. Files over [CHUNK] go up in chunks, so
     * there's no size limit and a dropped connection only repeats one chunk.
     */
    suspend fun upload(file: File, path: String, onProgress: (Float) -> Unit = {}): NcItem = withContext(Dispatchers.IO) {
        val total = file.length()
        val mtime = (file.lastModified() / 1000).toString()
        if (total <= CHUNK) {
            call(request(fileUrl(path)).put(fileBody(file, 0, total) { onProgress(it.toFloat() / total.coerceAtLeast(1)) })
                .header("X-OC-Mtime", mtime).build()).close()
        } else {
            val dir = "$davRoot/uploads/${encodeSegment(account.user)}/hexcloud-${UUID.randomUUID()}"
            val dest = fileUrl(path)
            call(request(dir).method("MKCOL", null).header("Destination", dest).build()).close()
            try {
                var offset = 0L
                var n = 1
                while (offset < total) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActiveCompat()
                    val len = minOf(CHUNK, total - offset)
                    val base = offset
                    var attempt = 0
                    while (true) {
                        try {
                            call(request("$dir/${"%05d".format(n)}").put(fileBody(file, base, len) { onProgress((base + it).toFloat() / total) })
                                .header("Destination", dest).header("OC-Total-Length", total.toString()).build()).close()
                            break
                        } catch (e: IOException) {
                            if (e is NcException && e.code in 400..499 || ++attempt >= 3) throw e
                        }
                    }
                    offset += len; n++
                }
                call(request("$dir/.file").method("MOVE", null).header("Destination", dest)
                    .header("OC-Total-Length", total.toString()).header("X-OC-Mtime", mtime).build()).close()
            } catch (e: Throwable) {
                runCatching { http.newCall(request(dir).delete().build()).execute().close() }
                throw e
            }
        }
        onProgress(1f)
        stat(path) ?: throw NcException("The upload didn't arrive")
    }

    private fun fileBody(file: File, offset: Long, length: Long, progress: (Long) -> Unit) = object : RequestBody() {
        override fun contentType() = OCTET
        override fun contentLength() = length
        override fun writeTo(sink: BufferedSink) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(offset)
                val buf = ByteArray(256 * 1024)
                var left = length
                var sent = 0L
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw IOException("${file.name} got shorter while uploading")
                    sink.write(buf, 0, n)
                    left -= n; sent += n
                    progress(sent)
                }
            }
        }
    }

    // ---- Trash bin ----

    suspend fun trash(): List<NcTrashItem> = withContext(Dispatchers.IO) {
        val url = "$davRoot/trashbin/${encodeSegment(account.user)}/trash"
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns" xmlns:nc="http://nextcloud.org/ns"><d:prop>
<nc:trashbin-filename/><nc:trashbin-original-location/><nc:trashbin-deletion-time/><d:getcontentlength/><d:getcontenttype/><d:resourcetype/><oc:fileid/><oc:size/>
</d:prop></d:propfind>"""
        val r = call(request(url).method("PROPFIND", body.toRequestBody(XML)).header("Depth", "1").build())
        val doc = r.use { xmlFactory().newDocumentBuilder().parse(it.body.byteStream()) }
        val out = ArrayList<NcTrashItem>()
        val responses = doc.getElementsByTagNameNS(DAV, "response")
        for (i in 0 until responses.length) {
            val resp = responses.item(i) as Element
            val href = resp.child(DAV, "href")?.textContent ?: continue
            val prop = okProp(resp) ?: continue
            val name = prop.text(NC, "trashbin-filename") ?: continue // the trash folder itself has none
            val isDir = prop.child(DAV, "resourcetype")?.child(DAV, "collection") != null
            out += NcTrashItem(
                trashName = decodePath(java.net.URI(href).rawPath.trimEnd('/').substringAfterLast('/')),
                name = name,
                originalPath = "/" + (prop.text(NC, "trashbin-original-location") ?: name).trimStart('/'),
                deletedAt = (prop.text(NC, "trashbin-deletion-time")?.toLongOrNull() ?: 0) * 1000,
                isDir = isDir,
                size = (if (isDir) prop.text(OC, "size") else prop.text(DAV, "getcontentlength"))?.toLongOrNull() ?: 0,
                mimeType = if (isDir) "inode/directory" else prop.text(DAV, "getcontenttype") ?: "application/octet-stream",
                fileId = prop.text(OC, "fileid")?.toLongOrNull() ?: 0,
            )
        }
        out
    }

    /** Puts a trashed item back where it was. */
    suspend fun restore(item: NcTrashItem) = withContext(Dispatchers.IO) {
        val user = encodeSegment(account.user)
        call(request("$davRoot/trashbin/$user/trash/${encodeSegment(item.trashName)}").method("MOVE", null)
            .header("Destination", "$davRoot/trashbin/$user/restore/${encodeSegment(item.trashName)}").build()).close()
    }

    suspend fun deleteForever(item: NcTrashItem) = withContext(Dispatchers.IO) {
        call(request("$davRoot/trashbin/${encodeSegment(account.user)}/trash/${encodeSegment(item.trashName)}").delete().build()).close()
    }

    suspend fun emptyTrash() = withContext(Dispatchers.IO) {
        call(request("$davRoot/trashbin/${encodeSegment(account.user)}/trash").delete().build()).close()
    }

    // ---- Account ----

    /** The user's display name (empty if the server won't say). */
    suspend fun displayName(): String = withContext(Dispatchers.IO) {
        runCatching {
            val r = call(request("${account.server}/ocs/v2.php/cloud/user?format=json").header("OCS-APIRequest", "true").get().build())
            val o = json.parseToJsonElement(r.use { it.body.string() }).jsonObject
            o["ocs"]!!.jsonObject["data"]!!.jsonObject["display-name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        }.getOrDefault("")
    }

    /**
     * How much room the account has on the server: [NcQuota.used] by its files and [NcQuota.free] left.
     * An account with a limit gets the server's own numbers. One without (the owner's) counts
     * everything it keeps, folders mounted from the server's disk too, and has the disk's free
     * space minus what the accounts with a limit may still fill (needs an admin account; the
     * server alone answers "unknown" there). Null if the server won't say.
     */
    suspend fun quota(): NcQuota? = withContext(Dispatchers.IO) {
        runCatching {
            fun ocs(path: String) = call(request("${account.server}/ocs/v2.php/$path").header("OCS-APIRequest", "true").get().build())
                .use { json.parseToJsonElement(it.body.string()).jsonObject["ocs"]!!.jsonObject["data"]!! }
            fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toLong()
            val me = ocs("cloud/user?format=json").jsonObject
            val q = me["quota"]!!.jsonObject
            val limit = q.long("quota") ?: -3L
            if (limit >= 0) return@runCatching NcQuota(used = q.long("used") ?: 0L, free = (q.long("free") ?: 0L).coerceAtLeast(0), limited = true)

            // No limit: what it keeps, mounted folders included.
            val used = (q.long("used") ?: 0L) + mountedSizes()
            val diskFree = ocs("apps/serverinfo/api/v1/info?format=json&skipApps=true&skipUpdate=true")
                .jsonObject["nextcloud"]!!.jsonObject["system"]!!.jsonObject.long("freespace") ?: return@runCatching null
            // What the others may still fill.
            val myId = me["id"]?.jsonPrimitive?.contentOrNull
            val users = ocs("cloud/users?format=json").jsonObject["users"]!!.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }
            val reserved = users.filter { it != myId }.sumOf { id ->
                runCatching {
                    val uq = ocs("cloud/users/${java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")}?format=json").jsonObject["quota"]!!.jsonObject
                    val l = uq.long("quota") ?: -3L
                    if (l > 0) (l - (uq.long("used") ?: 0L)).coerceAtLeast(0) else 0L
                }.getOrDefault(0L)
            }
            NcQuota(used = used, free = (diskFree - reserved).coerceAtLeast(0), limited = false, reserved = reserved)
        }.getOrNull()
    }

    /** The sizes of the folders mounted into the account from elsewhere (external storage), which its own usage leaves out. */
    private fun mountedSizes(): Long {
        val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:" xmlns:nc="http://nextcloud.org/ns"><d:prop><d:quota-used-bytes/><nc:mount-type/></d:prop></d:propfind>"""
        val r = call(request(fileUrl("/")).method("PROPFIND", body.toRequestBody(XML)).header("Depth", "1").build())
        val doc = r.use { xmlFactory().newDocumentBuilder().parse(it.body.byteStream()) }
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        var total = 0L
        for (i in 0 until responses.length) {
            val prop = okProp(responses.item(i) as Element) ?: continue
            if (prop.text("http://nextcloud.org/ns", "mount-type") != "external") continue
            total += prop.text("DAV:", "quota-used-bytes")?.toLongOrNull()?.coerceAtLeast(0) ?: 0L
        }
        return total
    }

    /** Signs this device out: the server forgets its app password. */
    // ---- Sharing (OCS) ----

    private fun ocsUrl(path: String) = "${account.server}/ocs/v2.php/apps/files_sharing/api/v1/$path"

    /** An OCS call's data; its own message when it fails ("Path already shared with this user"). */
    private fun ocs(req: Request.Builder): kotlinx.serialization.json.JsonElement {
        http.newCall(req.header("Authorization", auth).header("User-Agent", USER_AGENT).header("OCS-APIRequest", "true").header("Accept", "application/json").build()).execute().use { r ->
            val text = r.body.string()
            val o = runCatching { json.parseToJsonElement(text).jsonObject["ocs"]!!.jsonObject }.getOrNull()
            if (!r.isSuccessful || o == null) {
                val msg = o?.get("meta")?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                throw NcException(when {
                    r.code == 401 -> "Signed out by the server. Sign in again."
                    msg != null -> msg
                    r.code == 404 -> "Not found"
                    else -> "Server error ${r.code}"
                }, r.code)
            }
            return o["data"] ?: kotlinx.serialization.json.JsonNull
        }
    }

    private fun parseShare(e: kotlinx.serialization.json.JsonElement): NcShare {
        val o = e.jsonObject
        fun str(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
        return NcShare(
            id = str("id")!!, kind = ShareKind.of(str("share_type")?.toIntOrNull() ?: -1),
            shareWith = str("share_with"), shareWithName = str("share_with_displayname"),
            permissions = str("permissions")?.toIntOrNull() ?: SharePermission.READ,
            expires = str("expiration")?.substringBefore(' '), url = str("url"), hasPassword = str("password") != null,
            label = str("label"), path = str("path") ?: "/", owner = str("uid_owner").orEmpty(),
        )
    }

    private fun form(vararg fields: Pair<String, String?>) = okhttp3.FormBody.Builder().apply { fields.forEach { (k, v) -> if (v != null) add(k, v) } }.build()

    /** The shares of [path]: those this user made, and those others made of it (reshares). */
    suspend fun shares(path: String): List<NcShare> = withContext(Dispatchers.IO) {
        val q = "path=${java.net.URLEncoder.encode(path, "UTF-8")}&reshares=true&format=json"
        ocs(Request.Builder().url(ocsUrl("shares?$q")).get()).jsonArray.map { parseShare(it) }
    }

    /**
     * Shares [path] with a user or a group ([shareWith]), or makes a link ([ShareKind.LINK], with an
     * optional [password] and [expires] "yyyy-MM-dd").
     */
    suspend fun share(path: String, kind: ShareKind, shareWith: String? = null, permissions: Int = SharePermission.READ,
                      password: String? = null, expires: String? = null, label: String? = null): NcShare = withContext(Dispatchers.IO) {
        parseShare(ocs(Request.Builder().url(ocsUrl("shares?format=json")).post(form(
            "path" to path, "shareType" to kind.code.toString(), "shareWith" to shareWith, "permissions" to permissions.toString(),
            "password" to password, "expireDate" to expires, "label" to label,
        ))))
    }

    /** Changes what's given (an empty [password] or [expires] takes it away). */
    suspend fun updateShare(id: String, permissions: Int? = null, password: String? = null, expires: String? = null, label: String? = null): NcShare = withContext(Dispatchers.IO) {
        parseShare(ocs(Request.Builder().url(ocsUrl("shares/${encodeSegment(id)}?format=json")).put(form(
            "permissions" to permissions?.toString(), "password" to password, "expireDate" to expires, "label" to label,
        ))))
    }

    suspend fun unshare(id: String) = withContext(Dispatchers.IO) {
        ocs(Request.Builder().url(ocsUrl("shares/${encodeSegment(id)}?format=json")).delete()); Unit
    }

    /** People and groups matching [query], exact matches first. */
    suspend fun sharees(query: String, folder: Boolean): List<NcSharee> = withContext(Dispatchers.IO) {
        val q = "search=${java.net.URLEncoder.encode(query, "UTF-8")}&itemType=${if (folder) "folder" else "file"}&perPage=20&shareType[]=0&shareType[]=1&format=json"
        val data = ocs(Request.Builder().url(ocsUrl("sharees?$q")).get()).jsonObject
        fun list(o: JsonObject?, key: String) = (o?.get(key) as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { e ->
            val x = e.jsonObject
            val v = x["value"]?.jsonObject ?: return@mapNotNull null
            val with = v["shareWith"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            NcSharee(ShareKind.of(v["shareType"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: -1), with,
                x["label"]?.jsonPrimitive?.contentOrNull ?: with, x["shareWithDisplayNameUnique"]?.jsonPrimitive?.contentOrNull?.takeIf { it != with })
        }
        val exact = data["exact"]?.jsonObject
        (list(exact, "users") + list(exact, "groups") + list(data, "users") + list(data, "groups"))
            .distinctBy { it.kind to it.shareWith }.filter { it.kind != ShareKind.USER || it.shareWith != account.user }
    }

    // ---- Notes ----

    private fun notesUrl(path: String) = "${account.server}/index.php/apps/notes/api/v1/$path"
    private val noteJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    private fun notesCall(req: Request.Builder): String =
        http.newCall(req.header("Authorization", auth).header("User-Agent", USER_AGENT).header("Accept", "application/json").build()).execute().use { r ->
            val text = r.body.string()
            if (r.code == 412) throw NoteChangedException(noteJson.decodeFromString(NcNote.serializer(), text))
            if (!r.isSuccessful) {
                val msg = runCatching { json.parseToJsonElement(text).jsonObject["message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                throw NcException(when (r.code) {
                    401 -> "Signed out by the server. Sign in again."
                    404 -> msg ?: "The Notes app isn't on the server, or the note is gone"
                    else -> msg ?: "Server error ${r.code}"
                }, r.code)
            }
            text
        }

    /** Every note, with its text. */
    suspend fun notes(): List<NcNote> = withContext(Dispatchers.IO) {
        noteJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(NcNote.serializer()), notesCall(Request.Builder().url(notesUrl("notes")).get()))
    }

    suspend fun note(id: Long): NcNote = withContext(Dispatchers.IO) {
        noteJson.decodeFromString(NcNote.serializer(), notesCall(Request.Builder().url(notesUrl("notes/$id")).get()))
    }

    private fun noteBody(title: String?, content: String?, category: String?, favorite: Boolean?, modified: Long?) =
        JsonObject(buildMap {
            title?.let { put("title", kotlinx.serialization.json.JsonPrimitive(it)) }
            content?.let { put("content", kotlinx.serialization.json.JsonPrimitive(it)) }
            category?.let { put("category", kotlinx.serialization.json.JsonPrimitive(it)) }
            favorite?.let { put("favorite", kotlinx.serialization.json.JsonPrimitive(it)) }
            modified?.let { put("modified", kotlinx.serialization.json.JsonPrimitive(it)) }
        }).toString().toRequestBody("application/json".toMediaType())

    suspend fun createNote(title: String, content: String, category: String, favorite: Boolean = false, modified: Long? = null): NcNote = withContext(Dispatchers.IO) {
        noteJson.decodeFromString(NcNote.serializer(), notesCall(Request.Builder().url(notesUrl("notes")).post(noteBody(title, content, category, favorite, modified))))
    }

    /** Saves what's given, if the note is still at [etag]; otherwise [NoteChangedException] with how it is now. */
    suspend fun updateNote(id: Long, etag: String?, title: String? = null, content: String? = null, category: String? = null,
                           favorite: Boolean? = null, modified: Long? = null): NcNote = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(notesUrl("notes/$id")).put(noteBody(title, content, category, favorite, modified))
        if (!etag.isNullOrEmpty()) req.header("If-Match", "\"$etag\"")
        noteJson.decodeFromString(NcNote.serializer(), notesCall(req))
    }

    suspend fun deleteNote(id: Long) = withContext(Dispatchers.IO) { notesCall(Request.Builder().url(notesUrl("notes/$id")).delete()); Unit }

    suspend fun notesSettings(): NcNotesSettings = withContext(Dispatchers.IO) {
        noteJson.decodeFromString(NcNotesSettings.serializer(), notesCall(Request.Builder().url(notesUrl("settings")).get()))
    }

    suspend fun revokeAppPassword() = withContext(Dispatchers.IO) {
        runCatching { call(request("${account.server}/ocs/v2.php/core/apppassword").header("OCS-APIRequest", "true").delete().build()).close() }
    }

    companion object {
        const val USER_AGENT = "HexCloud"
        /** Chunk size for big uploads. */
        const val CHUNK = 50L * 1024 * 1024
        private const val DAV = "DAV:"
        private const val OC = "http://owncloud.org/ns"
        private const val NC = "http://nextcloud.org/ns"
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
        private const val PROPS = "<d:getlastmodified/><d:getcontentlength/><d:getcontenttype/><d:resourcetype/><d:getetag/>" +
            "<oc:fileid/><oc:size/><oc:favorite/><nc:has-preview/><oc:share-types/><nc:mount-type/><nc:is-mount-root/>"

        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .build()

        private fun xmlFactory() = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // No external entities from the server.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }

        private fun okProp(resp: Element): Element? {
            val stats = resp.getElementsByTagNameNS(DAV, "propstat")
            for (j in 0 until stats.length) {
                val ps = stats.item(j) as Element
                if (ps.child(DAV, "status")?.textContent?.contains(" 200 ") == true) return ps.child(DAV, "prop")
            }
            return null
        }

        private fun Element.child(ns: String, name: String): Element? {
            var n = firstChild
            while (n != null) {
                if (n is Element && n.namespaceURI == ns && n.localName == name) return n
                n = n.nextSibling
            }
            return null
        }

        private fun Element.text(ns: String, name: String) = child(ns, name)?.textContent?.takeIf { it.isNotEmpty() }

        private fun parseHttpDate(s: String): Long? =
            runCatching { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(s)?.time }.getOrNull()

        /** Percent-encodes one path segment (RFC 3986 unreserved characters stay). */
        fun encodeSegment(s: String): String {
            val sb = StringBuilder()
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xff
                if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code) sb.append(c.toChar())
                else sb.append('%').append("%02X".format(c))
            }
            return sb.toString()
        }

        fun encodePath(path: String) = path.split('/').joinToString("/") { encodeSegment(it) }.let { if (it.startsWith("/")) it else "/$it" }

        /** Percent-decodes (a "+" stays a "+"). */
        fun decodePath(s: String): String {
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%' && i + 2 < s.length + 0 && i + 2 <= s.length - 1) {
                    out.write(s.substring(i + 1, i + 3).toInt(16)); i += 3
                } else { out.write(c.toString().toByteArray(Charsets.UTF_8)); i++ }
            }
            return out.toString("UTF-8")
        }

        private fun InputStream.skipFully(n: Long) { var left = n; while (left > 0) { val s = skip(left); if (s <= 0) { if (read() < 0) return; left-- } else left -= s } }
        private fun InputStream.readNBytesCompat(n: Int): ByteArray {
            val buf = ByteArray(n); var off = 0
            while (off < n) { val r = read(buf, off, n - off); if (r < 0) break; off += r }
            return if (off == n) buf else buf.copyOf(off)
        }
        private fun kotlin.coroutines.CoroutineContext.ensureActiveCompat() {
            this[kotlinx.coroutines.Job]?.let { if (!it.isActive) throw kotlinx.coroutines.CancellationException("Cancelled") }
        }
    }
}
