package io.github.chibisueru.hexcloud.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import io.github.chibisueru.hexcloud.desktop.data.DriveFile
import io.github.chibisueru.hexcloud.desktop.data.ViewMode
import io.github.chibisueru.hexcloud.desktop.ui.BrowserState
import io.github.chibisueru.hexcloud.desktop.ui.HexCloudTheme
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The desktop file manager: clicks, history and folder downloads. */
class FileManagerTest {
    private val c by lazy {
        AppDirs.ensure()
        AppContainer().also { c ->
            c.settings.update { it.copy(server = "https://cloud.example.com", user = "test", accountName = "Test", viewMode = ViewMode.LIST) }
        }
    }

    @org.junit.Before
    fun freshDrive() = c.drive.clearLocal()

    @Test
    fun backAndForward() {
        val state = BrowserState(c)
        val a = c.drive.createFolder(null, "A")
        val b = c.drive.createFolder(a, "B")
        state.openFolder(a)
        state.openFolder(b)
        assertTrue(a in state.expanded, "the tree opens down to the folder")
        state.goBack(); assertEquals(a, state.folderId)
        state.goBack(); assertEquals(null, state.folderId)
        assertTrue(!state.canGoBack)
        state.goForward(); state.goForward(); assertEquals(b, state.folderId)
        assertTrue(!state.canGoForward)
        state.openSpecial(io.github.chibisueru.hexcloud.desktop.ui.Special.TRASH)
        state.goBack(); assertEquals(b, state.folderId); assertEquals(null, state.special)
    }

    @Test
    fun downloadsAFolderWithItsSubfolders() {
        val out = Files.createTempDirectory("hexcloud-dl").toFile()
        c.settings.update { it.copy(downloadDir = out.path) }
        val top = c.drive.createFolder(null, "Trip")
        val sub = c.drive.createFolder(top, "Day 1")
        c.drive.createFolder(top, "Empty")
        c.drive.addFile(DriveFile("t1", top, "map.png", "image/png", 10, 0, 1, "/Trip/map.png"))
        c.drive.addFile(DriveFile("t2", sub, "beach.jpg", "image/jpeg", 10, 0, 2, "/Trip/Day 1/beach.jpg"))
        c.drive.addFile(DriveFile("t3", null, "loose.txt", "text/plain", 10, 0, 3, "/loose.txt"))
        c.transfers.cancelAll()
        val before = c.transfers.list.value.size
        val queued = c.transfers.download(listOf("t3"), listOf(top))
        assertEquals(3, queued)
        val added = c.transfers.list.value.drop(before)
        assertEquals(setOf("loose.txt", "map.png", "beach.jpg"), added.map { it.name }.toSet())
        assertEquals(File(out, "Trip"), added.first { it.name == "map.png" }.destDir)
        assertEquals(File(out, "Trip/Day 1"), added.first { it.name == "beach.jpg" }.destDir)
        assertEquals(null, added.first { it.name == "loose.txt" }.destDir)
        assertTrue(File(out, "Trip/Empty").isDirectory, "empty folders are made too")
        // A second download of it gets its own folder.
        c.transfers.download(emptyList(), listOf(top))
        assertTrue(File(out, "Trip (2)/Day 1").isDirectory)
        c.transfers.cancelAll()
        out.deleteRecursively()
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun clickSelectsAndDoubleClickOpens() {
        val state = BrowserState(c)
        val folder = c.drive.createFolder(null, "Aaa first")
        state.openFolder(null)
        val scene = ImageComposeScene(1280, 800, Density(1.25f)) {
            HexCloudTheme(1) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { App(c, state) } }
        }
        var t = 0L
        fun frames(n: Int = 10) = repeat(n) { scene.render(t); t += 16_000_000L }
        frames(30)
        // The first row of the list (folders come first, "Aaa first" sorts first).
        val row = Offset(600f, 218f)
        fun click() {
            scene.sendPointerEvent(PointerEventType.Press, row); frames(2)
            scene.sendPointerEvent(PointerEventType.Release, row); frames(2)
        }
        scene.sendPointerEvent(PointerEventType.Move, row); frames(2)
        click()
        assertEquals(setOf(folder), state.selection, "a click selects")
        assertEquals(null, state.folderId, "a click doesn't open")
        click()
        assertEquals(folder, state.folderId, "a double click opens")
        scene.close()
    }
}
