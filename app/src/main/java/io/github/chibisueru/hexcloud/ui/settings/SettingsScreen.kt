package io.github.chibisueru.hexcloud.ui.settings

import io.github.chibisueru.hexcloud.container
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.foundation.layout.windowInsetsPadding
import io.github.chibisueru.hexcloud.shared.ui.Choice
import io.github.chibisueru.hexcloud.shared.ui.SettingsState
import io.github.chibisueru.hexcloud.shared.ui.SettingRow
import io.github.chibisueru.hexcloud.shared.ui.SettingGroup
import io.github.chibisueru.hexcloud.shared.ui.SettingPage
import io.github.chibisueru.hexcloud.shared.ui.SettingsPages
import io.github.chibisueru.hexcloud.shared.music.PlayerColorsChoice
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Videocam
import io.github.chibisueru.hexcloud.backup.CameraBackup
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.ui.platform.LocalContext
import io.github.chibisueru.hexcloud.data.LockTimeout
import io.github.chibisueru.hexcloud.security.canUseBiometrics
import io.github.chibisueru.hexcloud.security.findFragmentActivity
import io.github.chibisueru.hexcloud.security.promptBiometric
import io.github.chibisueru.hexcloud.ui.security.ConfirmPinDialog
import io.github.chibisueru.hexcloud.ui.security.NewPinDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SignalCellularAlt
import io.github.chibisueru.hexcloud.shared.music.MusicFoldersDialog
import io.github.chibisueru.hexcloud.shared.music.ScanState
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.chibisueru.hexcloud.AppContainer
import io.github.chibisueru.hexcloud.data.SyncState
import io.github.chibisueru.hexcloud.ui.appViewModel
import io.github.chibisueru.hexcloud.util.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val settings = c.settings.flow.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val totalSize = c.dao.totalSize().stateIn(viewModelScope, SharingStarted.Eagerly, 0L)
    val fileCount = c.dao.fileCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)
    val syncState = c.sync.state
    val busy = MutableStateFlow(false)

    private val _events = Channel<String>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    fun setDynamicColor(v: Boolean) = viewModelScope.launch { c.settings.setDynamicColor(v) }
    fun setThemeMode(v: Int) = viewModelScope.launch { c.settings.setThemeMode(v) }
    fun setWifiOnly(v: Boolean) = viewModelScope.launch { c.settings.setWifiOnly(v) }
    val music get() = c.musicCenter
    fun setMusicMobileData(v: Boolean) = viewModelScope.launch { c.settings.setMusicMobileData(v) }
    /** The Scan button; says why when there's nothing to do. */
    fun scanMusic() {
        music.scanNow()
        music.message.value?.let { showMessage(it.text); music.message.value = null }
    }
    fun setLockTimeout(v: LockTimeout) = viewModelScope.launch { c.settings.setLockTimeout(v) }
    fun setBiometric(v: Boolean) = viewModelScope.launch { c.settings.setBiometricUnlock(v) }
    fun setPin(pin: String) = run("PIN saved. The app now locks when you leave it.") { c.appLock.setPin(pin) }
    fun removePin() = run("PIN removed") { c.appLock.removePin() }
    suspend fun verifyPin(pin: String) = c.appLock.verify(pin)

    /** Turns camera backup on; [includeExisting] also queues the photos already on the phone. */
    fun enableCameraBackup(includeExisting: Boolean) = run(
        if (includeExisting) "Camera backup is on. Existing photos are being queued." else "Camera backup is on. New photos will be uploaded."
    ) {
        val last = if (includeExisting) 0L else withContext(Dispatchers.IO) { CameraBackup.newestMediaId(c.context) }
        c.settings.setCameraBackup(true, last)
        CameraBackup.schedule(c.context, c.settings.current())
        if (includeExisting && CameraBackup.queueNewMedia(c) > 0) c.transfers.start()
    }

    fun disableCameraBackup() = viewModelScope.launch {
        c.settings.setCameraBackup(false)
        CameraBackup.schedule(c.context, c.settings.current())
    }

    fun setCameraOption(update: suspend () -> Unit) = viewModelScope.launch {
        update()
        CameraBackup.schedule(c.context, c.settings.current())
    }
    fun setCameraVideos(v: Boolean) = setCameraOption { c.settings.setCameraVideos(v) }
    fun setCameraWifiOnly(v: Boolean) = setCameraOption { c.settings.setCameraWifiOnly(v) }
    fun setCameraChargingOnly(v: Boolean) = setCameraOption { c.settings.setCameraChargingOnly(v) }

    fun syncNow() = run("Drive reloaded") { c.sync.syncNow() }

    fun clearCache() = run("Cache cleared") {
        c.files.clearCache()
        withContext(Dispatchers.IO) { java.io.File(c.context.cacheDir, "upload").deleteRecursively() }
    }

    /** Signs out: the server forgets this phone's app password; the files stay on the server. */
    fun signOut(onDone: () -> Unit) = run(null) {
        c.sync.awaitChanges()
        c.music.stop()
        c.transfers.cancelAll()
        c.transfers.clearFinished()
        c.appLock.removePin()
        c.settings.setCameraBackup(false)
        CameraBackup.schedule(c.context, c.settings.current())
        c.cloud.signOut()
        c.sync.forgetLocal()
        onDone()
    }

    fun showMessage(message: String) = viewModelScope.launch { _events.send(message) }

    private fun run(success: String?, block: suspend () -> Unit) = viewModelScope.launch {
        busy.value = true
        try {
            block()
            success?.let { _events.send(it) }
        } catch (e: Exception) {
            _events.send(e.message ?: "Something went wrong")
        } finally {
            busy.value = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: SettingsState, onSignedOut: () -> Unit, onDuplicates: () -> Unit = {}) {
    val vm = appViewModel { c, _ -> SettingsViewModel(c) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val total by vm.totalSize.collectAsStateWithLifecycle()
    val count by vm.fileCount.collectAsStateWithLifecycle()
    val sync by vm.syncState.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirm by remember { mutableStateOf<String?>(null) }
    var musicFolders by remember { mutableStateOf(false) }
    if (musicFolders) MusicFoldersDialog(vm.music) { musicFolders = false }
    val library by vm.music.library.collectAsStateWithLifecycle()
    val scan by vm.music.scan.collectAsStateWithLifecycle()
    val dupes by vm.music.duplicates.collectAsStateWithLifecycle()

    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it) } }
    val settings = s ?: return

    val mediaPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[Manifest.permission.READ_MEDIA_IMAGES] == true) confirm = "camera_existing"
        else vm.showMessage("Camera backup needs access to all photos and videos")
    }

    fun toggleCameraBackup(enable: Boolean) {
        if (!enable) { vm.disableCameraBackup(); return }
        val granted = context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        if (granted) confirm = "camera_existing"
        else mediaPermission.launch(arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO))
    }

    /** Turning biometrics on requires one successful scan, so we know it works. */
    fun toggleBiometric(enable: Boolean) {
        if (!enable) { vm.setBiometric(false); return }
        context.findFragmentActivity()?.promptBiometric(
            title = "Turn on biometric unlock",
            subtitle = "Confirm with your fingerprint or face",
            onSuccess = { vm.setBiometric(true) },
        )
    }

    val biometricAvailable = remember { canUseBiometrics(context) }
    val timeouts = listOf(LockTimeout.IMMEDIATELY to "Immediately", LockTimeout.ONE_MINUTE to "1 min", LockTimeout.FIVE_MINUTES to "5 min")
    val quota = io.github.chibisueru.hexcloud.shared.ui.rememberQuota { runCatching { context.container.cloud.client }.getOrNull() }
    val pages = listOf(
        SettingPage("Look", listOf(
            SettingGroup("Colors", listOf(
                SettingRow(Icons.Default.DarkMode, "Theme", below = { Choice(listOf("System", "Light", "Dark"), settings.themeMode) { vm.setThemeMode(it) } }),
                SettingRow(Icons.Default.Palette, "Dynamic color", "Use colors from your wallpaper (Material You)", checked = settings.dynamicColor) { vm.setDynamicColor(!settings.dynamicColor) },
                SettingRow(Icons.Default.LibraryMusic, "Music player colors", "From each song's album art, or the same as everywhere else in the app",
                    below = { PlayerColorsChoice(vm.music, if (settings.dynamicColor) "Material You" else "App colors") }),
            )),
        )),
        SettingPage("Music", listOf(
            SettingGroup("Library", listOf(
                SettingRow(Icons.Default.FolderOpen, "Music folders", if (library.roots.isEmpty()) "Not chosen yet" else library.roots.joinToString { library.folderName(it) }) { musicFolders = true },
                SettingRow(Icons.Default.Sync, "Scan songs", when (val st = scan) {
                    is ScanState.Running -> "Reading titles, artists and covers: ${st.done} of ${st.total}"
                    is ScanState.Waiting -> st.reason
                    ScanState.Idle -> "Reads titles, artists and covers of new songs. Happens by itself, too."
                }) { vm.scanMusic() },
                SettingRow(Icons.Default.ContentCopy, "Duplicates", dupes.let { g -> if (g.isEmpty()) "No songs look like copies" else "${g.size} to look at: keep one, keep all as one, or not the same" }) { onDuplicates() },
                SettingRow(Icons.Default.SignalCellularAlt, "Scan on mobile data", "Off: songs are only scanned on Wi-Fi. Scanning downloads a part of each song once.",
                    checked = settings.musicMobileData) { vm.setMusicMobileData(!settings.musicMobileData) },
            )),
        )),
        SettingPage("Transfers", listOf(
            SettingGroup("Uploads and downloads", listOf(
                SettingRow(Icons.Default.Wifi, "Wi-Fi only", "Upload and download only on Wi-Fi. On mobile data, transfers wait until you connect.", checked = settings.wifiOnly) { vm.setWifiOnly(!settings.wifiOnly) },
            )),
            SettingGroup("Camera backup", listOfNotNull(
                SettingRow(Icons.Default.PhotoCamera, "Back up camera photos", "New photos from the camera folder are uploaded to the “${CameraBackup.FOLDER_NAME}” folder automatically",
                    checked = settings.cameraBackup) { toggleCameraBackup(!settings.cameraBackup) },
                if (settings.cameraBackup) SettingRow(Icons.Default.Videocam, "Include videos", checked = settings.cameraVideos) { vm.setCameraVideos(!settings.cameraVideos) } else null,
                if (settings.cameraBackup) SettingRow(Icons.Default.Wifi, "Only on Wi-Fi", checked = settings.cameraWifiOnly) { vm.setCameraWifiOnly(!settings.cameraWifiOnly) } else null,
                if (settings.cameraBackup) SettingRow(Icons.Default.BatteryChargingFull, "Only while charging", checked = settings.cameraChargingOnly) { vm.setCameraChargingOnly(!settings.cameraChargingOnly) } else null,
            )),
        )),
        SettingPage("Security", listOf(
            SettingGroup("App lock", listOfNotNull(
                SettingRow(Icons.Default.Pin, if (settings.pinEnabled) "Change PIN" else "Lock with a PIN",
                    if (settings.pinEnabled) "The app asks for your PIN when you open it" else "Ask for a PIN before anyone can open the app") { confirm = if (settings.pinEnabled) "pin_change" else "pin_new" },
                if (settings.pinEnabled) SettingRow(Icons.Default.Fingerprint, "Unlock with fingerprint or face",
                    if (biometricAvailable) "Your PIN still works if biometrics fail" else "Set up a fingerprint or face unlock in Android settings first",
                    checked = settings.biometricUnlock, enabled = biometricAvailable) { toggleBiometric(!settings.biometricUnlock) } else null,
                if (settings.pinEnabled) SettingRow(Icons.Default.Timer, "Lock after leaving the app",
                    below = { Choice(timeouts.map { it.second }, timeouts.indexOfFirst { it.first == settings.lockTimeout }) { vm.setLockTimeout(timeouts[it].first) } }) else null,
                if (settings.pinEnabled) SettingRow(Icons.Default.LockOpen, "Remove PIN") { confirm = "pin_remove" } else null,
            )),
        )),
        SettingPage("Account", listOf(
            SettingGroup("Nextcloud", listOf(
                SettingRow(Icons.Default.AccountCircle, settings.accountName.ifBlank { settings.user.ifBlank { "Nextcloud account" } }, "${settings.user} on ${settings.server.removePrefix("https://")}"),
                SettingRow(
                    Icons.Default.Storage, quota?.let { io.github.chibisueru.hexcloud.shared.ui.storageText(it) } ?: "Checking free space…",
                    listOfNotNull(quota?.let { io.github.chibisueru.hexcloud.shared.ui.storageNote(it) }, "$count file${if (count == 1) "" else "s"} · ${formatSize(total)} in your drive").joinToString(". "),
                    below = quota?.let { q -> { io.github.chibisueru.hexcloud.shared.ui.StorageBar(q, androidx.compose.ui.Modifier.padding(top = 10.dp)) } },
                ),
            )),
            SettingGroup("Sync", listOf(
                SettingRow(Icons.Default.CloudSync, "Reload from the server", when (val st = sync) {
                    SyncState.Syncing -> "Loading…"
                    is SyncState.Failed -> "Last attempt failed: ${st.message}"
                    SyncState.Idle -> if (settings.lastSyncAt > 0) {
                        "Up to date as of " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(settings.lastSyncAt))
                    } else "Changes made elsewhere show up by themselves"
                }, enabled = !busy, error = sync is SyncState.Failed) { vm.syncNow() },
                SettingRow(Icons.Default.CleaningServices, "Clear cache", "Delete thumbnails, previews and streamed media stored on this phone", enabled = !busy) { vm.clearCache() },
            )),
            SettingGroup("Session", listOf(
                SettingRow(Icons.AutoMirrored.Filled.Logout, "Sign out", "Removes this phone's access. Your files stay on the server.", danger = true, enabled = !busy) { confirm = "signout" },
            )),
        )),
    )
    SettingsPages(pages, state, busy, snackbar, Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))

    when (confirm) {
        "camera_existing" -> AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(Icons.Default.PhotoCamera, null) },
            title = { Text("Back up existing photos too?") },
            text = { Text("Choose whether to upload only photos you take from now on, or also everything already in your camera folder.") },
            confirmButton = { TextButton(onClick = { confirm = null; vm.enableCameraBackup(includeExisting = true) }) { Text("Include existing") } },
            dismissButton = { TextButton(onClick = { confirm = null; vm.enableCameraBackup(includeExisting = false) }) { Text("Only new photos") } },
        )
        "pin_new" -> NewPinDialog(onDismiss = { confirm = null }) { vm.setPin(it); confirm = null }
        "pin_change" -> ConfirmPinDialog("Change PIN", onDismiss = { confirm = null }, onVerify = vm::verifyPin) { confirm = "pin_new" }
        "pin_remove" -> ConfirmPinDialog("Remove PIN", onDismiss = { confirm = null }, onVerify = vm::verifyPin) { vm.removePin(); confirm = null }
        "signout" -> AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Sign out?") },
            text = { Text("This phone's access to your Nextcloud is removed. Running transfers are cancelled. Your files stay on the server.") },
            confirmButton = { TextButton(onClick = { confirm = null; vm.signOut(onSignedOut) }) { Text("Sign out") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}
