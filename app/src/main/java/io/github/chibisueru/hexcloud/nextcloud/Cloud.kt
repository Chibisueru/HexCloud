package io.github.chibisueru.hexcloud.nextcloud

import android.content.Context
import io.github.chibisueru.hexcloud.data.SettingsStore
import io.github.chibisueru.hexcloud.shared.nextcloud.NcAccount
import io.github.chibisueru.hexcloud.shared.nextcloud.Nextcloud
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The signed-in Nextcloud account. Its app password is kept in the app's private storage (not
 * in backups); the server and user are also in the settings.
 */
class Cloud(context: Context, private val settings: SettingsStore) {
    private val file = File(context.noBackupFilesDir, "account.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val http = Nextcloud.defaultHttp()

    private val _account = MutableStateFlow(load())
    val account: StateFlow<NcAccount?> = _account

    /** True once the server has refused the app password (revoked in the web interface, for example). */
    private val _sessionLost = MutableStateFlow(false)
    val sessionLost: StateFlow<Boolean> = _sessionLost

    @Volatile private var cached: Nextcloud? = null

    val signedIn: Boolean get() = _account.value != null && !_sessionLost.value

    /** The server connection. Throws when signed out. */
    val client: Nextcloud
        get() {
            val acc = _account.value ?: throw IllegalStateException("Not signed in")
            cached?.takeIf { it.account == acc }?.let { return it }
            return Nextcloud(acc, http).also { cached = it }
        }

    private fun load(): NcAccount? = runCatching { json.decodeFromString<NcAccount>(file.readText()) }.getOrNull()

    suspend fun signIn(account: NcAccount) {
        val tmp = File(file.parentFile, "account.json.tmp")
        tmp.writeText(json.encodeToString(account))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        _account.value = account
        _sessionLost.value = false
        settings.saveConnection(account.server, account.user, account.displayName.ifBlank { account.user })
    }

    /** Signs out here and asks the server to forget this phone's app password. */
    suspend fun signOut() {
        if (_account.value != null && !_sessionLost.value) runCatching { client.revokeAppPassword() }
        file.delete()
        cached = null
        _account.value = null
        _sessionLost.value = false
        settings.clearConnection()
    }

    fun reportUnauthorized() { if (_account.value != null) _sessionLost.value = true }
}
