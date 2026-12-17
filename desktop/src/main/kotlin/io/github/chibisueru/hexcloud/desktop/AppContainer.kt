package io.github.chibisueru.hexcloud.desktop

import io.github.chibisueru.hexcloud.shared.notes.notesApi
import io.github.chibisueru.hexcloud.desktop.data.Drive
import io.github.chibisueru.hexcloud.desktop.data.SettingsStore
import io.github.chibisueru.hexcloud.desktop.nextcloud.Cloud
import io.github.chibisueru.hexcloud.desktop.nextcloud.NcFiles
import io.github.chibisueru.hexcloud.desktop.transfer.Transfers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything the app shares, created once at start. */
class AppContainer {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore()
    val cloud = Cloud(settings)
    val files = NcFiles(cloud)
    val drive = Drive(scope, cloud, settings)
    val transfers = Transfers(scope, drive, files, settings)
    /** Feeds the built-in players straight from the server. */
    val stream = io.github.chibisueru.hexcloud.desktop.media.StreamServer(cloud)
    val music = io.github.chibisueru.hexcloud.desktop.media.Music(
        scope, stream, settings.current.volume, saveVolume = { v -> settings.update { it.copy(volume = v) } }, fileFor = { id -> drive.file(id) },
    )
    /** The music library. */
    val musicCenter = io.github.chibisueru.hexcloud.shared.music.MusicCenter(scope, io.github.chibisueru.hexcloud.desktop.media.DesktopMusic(this))

    /** This computer's name, put after a kept copy of a note ("Plan (from Laptop)"). */
    val deviceName: String = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()?.substringBefore('.')?.ifBlank { null } ?: "this computer"
    /** Notes, kept here too so they work offline. */
    val notes = io.github.chibisueru.hexcloud.shared.notes.NotesStore(
        scope, java.io.File(AppDirs.data, "notes.json"),
        api = { if (cloud.signedIn) cloud.client.notesApi() else null }, device = deviceName,
    )

    /** The video on screen, if any: pauses when its window goes away. */
    @Volatile var video: io.github.chibisueru.hexcloud.desktop.media.MediaEngine? = null

    init {
        files.fileFor = { fileId -> drive.file(fileId.toString()) }
        scope.launch { notes.load() }
        musicCenter.start()
        scope.launch {
            // Pick up changes made in the web interface, on phones or other computers.
            while (true) {
                if (cloud.signedIn) runCatching { drive.refreshIfChanged() }
                if (cloud.signedIn) runCatching { notes.sync() }
                delay(30_000)
            }
        }
    }

    /** Called when the window gets focus: check right away instead of waiting. */
    fun refreshSoon() {
        if (cloud.signedIn) scope.launch { runCatching { drive.refreshIfChanged() }; runCatching { notes.sync() } }
    }
}
