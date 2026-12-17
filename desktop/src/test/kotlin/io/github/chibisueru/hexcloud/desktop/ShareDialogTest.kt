package io.github.chibisueru.hexcloud.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.sun.net.httpserver.HttpServer
import io.github.chibisueru.hexcloud.desktop.ui.HexCloudTheme
import io.github.chibisueru.hexcloud.shared.nextcloud.NcAccount
import io.github.chibisueru.hexcloud.shared.nextcloud.Nextcloud
import io.github.chibisueru.hexcloud.shared.ui.SharePanel
import io.github.chibisueru.hexcloud.shared.ui.ShareTarget
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** The share panel shows a folder's shares, and stops one when asked. */
@OptIn(androidx.compose.ui.InternalComposeUiApi::class)
class ShareDialogTest {
    private val calls = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            calls += "${ex.requestMethod} ${ex.requestURI.rawPath}"
            val shares = """[
                {"id":"7","share_type":1,"share_with":"shared","share_with_displayname":"shared","permissions":15,"path":"/Shared","uid_owner":"me"},
                {"id":"8","share_type":0,"share_with":"knoig","share_with_displayname":"Knoig","permissions":1,"path":"/Shared","uid_owner":"me"},
                {"id":"9","share_type":3,"share_with":null,"share_with_displayname":"(Shared link)","permissions":1,"expiration":"2027-01-31 00:00:00","password":"redacted","url":"https://cloud.example/s/Abc","path":"/Shared","uid_owner":"me"}]"""
            val text = """{"ocs":{"meta":{"status":"ok","statuscode":200,"message":"OK"},"data":${if (ex.requestMethod == "GET") shares else "[]"}}}""".toByteArray()
            ex.sendResponseHeaders(200, text.size.toLong()); ex.responseBody.use { it.write(text) }
        }
        start()
    }
    @AfterTest fun stop() = server.stop(0)

    @Test fun showsAndStops() {
        val nc = Nextcloud(NcAccount("http://127.0.0.1:${server.address.port}", "me", "pw"))
        val scene = ImageComposeScene(900, 1100, Density(1f)) {
            HexCloudTheme(1) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                SharePanel(nc, listOf(ShareTarget("/Shared", "Shared", folder = true)), onChanged = {}, onDone = {})
            } }
        }
        var t = 0L
        // State set off the UI thread (after a request) shows once the change is announced, as the app does by itself.
        fun settle() = repeat(60) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); scene.render(t); t += 16_000_000L; Thread.sleep(25) }
        try {
            settle()
            assertTrue(calls.any { it.startsWith("GET ") && it.endsWith("/shares") }, "$calls")
            // Knoig's row (the second): the ✕ at its end.
            for (type in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release))
                scene.sendPointerEvent(type, Offset(852f, 280f), buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press))
            settle()
            assertTrue("DELETE /ocs/v2.php/apps/files_sharing/api/v1/shares/8" in calls, "$calls")
            assertTrue(calls.count { it.startsWith("GET ") } == 2, "and it loads them again: $calls")
        } finally { scene.close() }
    }
}
