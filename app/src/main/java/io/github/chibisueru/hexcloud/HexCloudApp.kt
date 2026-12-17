package io.github.chibisueru.hexcloud

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import io.github.chibisueru.hexcloud.backup.CameraBackup
import io.github.chibisueru.hexcloud.data.CloudSync
import io.github.chibisueru.hexcloud.data.DriveRepository
import io.github.chibisueru.hexcloud.data.SettingsStore
import io.github.chibisueru.hexcloud.data.db.AppDatabase
import io.github.chibisueru.hexcloud.nextcloud.Cloud
import io.github.chibisueru.hexcloud.nextcloud.NcFiles
import io.github.chibisueru.hexcloud.player.CloudDataSource
import io.github.chibisueru.hexcloud.security.AppLock
import io.github.chibisueru.hexcloud.transfer.NetworkMonitor
import io.github.chibisueru.hexcloud.transfer.TransferManager
import io.github.chibisueru.hexcloud.transfer.TransferNotifications
import io.github.chibisueru.hexcloud.transfer.TransferQueue
import io.github.chibisueru.hexcloud.transfer.TransferRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HexCloudApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(TRANSFER_CHANNEL, "Uploads & downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(AnimatedImageDecoder.Factory()) }
            .build()

    companion object {
        const val TRANSFER_CHANNEL = "transfers"
    }
}

val Context.container: AppContainer get() = (applicationContext as HexCloudApp).container

/** Hand-rolled dependency container: one instance of each service for the whole process. */
class AppContainer(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(context)
    val db: AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "drive.db")
        .addMigrations(AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6, AppDatabase.MIGRATION_6_7)
        .fallbackToDestructiveMigration(dropAllTables = true) // only for very old builds; the drive is reloaded from the server
        .build()
    val dao = db.dao()
    val network = NetworkMonitor(context)
    val cloud = Cloud(context, settings)
    val files = NcFiles(context, cloud, dao)
    val musicStore = io.github.chibisueru.hexcloud.data.MusicStore(java.io.File(context.filesDir, "music.json"))
    val sync = CloudSync(context, scope, dao, cloud, settings, musicStore)
    val transferRunner: TransferRunner = TransferRunner(context, dao, files, cloud, sync) { repository }
    val transfers = TransferManager(context, scope, db.transfers(), transferRunner)
    val sharing = io.github.chibisueru.hexcloud.transfer.Sharing(context, dao, files, transferRunner)
    val transferQueue = TransferQueue(scope, transfers, transferRunner, settings, network, TransferNotifications(context))
    val repository: DriveRepository = DriveRepository(context, dao, cloud, sync, transfers)
    val appLock = AppLock(scope, settings)
    /** This phone's name, put after a kept copy of a note ("Plan (from Pixel)"). */
    val deviceName: String = runCatching { android.provider.Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()?.ifBlank { null }
        ?: android.os.Build.MODEL
    /** Notes, kept here too so they work offline. */
    val notes = io.github.chibisueru.hexcloud.shared.notes.NotesStore(
        scope, java.io.File(context.filesDir, "notes.json"),
        api = { if (cloud.signedIn) io.github.chibisueru.hexcloud.shared.notes.notesApiOf(cloud.client) else null }, device = deviceName,
    )
    /** A Markdown file from the drive, open for writing (over everything). */
    val editingNote = kotlinx.coroutines.flow.MutableStateFlow<io.github.chibisueru.hexcloud.shared.notes.DriveNote?>(null)
    fun driveNote(path: String) = io.github.chibisueru.hexcloud.shared.notes.DriveNote(scope, { cloud.client }, path, deviceName)
    /** The built-in music player (playback runs in MusicService). */
    val music by lazy {
        io.github.chibisueru.hexcloud.player.Music(context, { musicStore.data.value.tags[it] }) { id ->
            musicCenter.coverFile(id)?.let { android.net.Uri.fromFile(it) }
        }
    }
    /** The music library; scans songs from when the app is first on screen. */
    val musicCenter by lazy {
        io.github.chibisueru.hexcloud.shared.music.MusicCenter(scope, io.github.chibisueru.hexcloud.player.AndroidMusic(this)).apply { start() }
    }
    @get:OptIn(UnstableApi::class)
    val mediaDataSourceFactory: CloudDataSource.Factory by lazy {
        // A song kept as one with copies: on Wi-Fi the best (the song itself), on mobile data the smallest.
        CloudDataSource.Factory(dao, cloud) { id ->
            val song = musicCenter.library.value.all[id]
            if (song == null || song.copies.isEmpty() || network.onWifi.value) id else (song.copies + song.file).minBy { it.size }.id
        }
    }

    init {
        scope.launch {
            val s = settings.current()
            if (s.isConfigured && cloud.signedIn) CameraBackup.schedule(context, s)
        }
    }
}
