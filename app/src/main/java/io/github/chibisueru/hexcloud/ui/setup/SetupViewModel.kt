package io.github.chibisueru.hexcloud.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.chibisueru.hexcloud.AppContainer
import io.github.chibisueru.hexcloud.shared.nextcloud.NcAccount
import io.github.chibisueru.hexcloud.shared.nextcloud.NcLogin
import io.github.chibisueru.hexcloud.shared.nextcloud.NcLoginStart
import io.github.chibisueru.hexcloud.shared.nextcloud.Nextcloud
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SetupState(
    val server: String = "",
    /** Set while the user is approving the app in the browser. */
    val waiting: NcLoginStart? = null,
    val status: String? = null,
    val error: String? = null,
    val connected: Boolean = false,
) {
    val busy get() = waiting != null || status != null
}

/**
 * Signing in with Nextcloud's browser login (Login Flow v2): the user approves HexCloud in their
 * browser and the app gets its own app password. HexCloud never sees the account's password.
 */
class SetupViewModel(private val c: AppContainer) : ViewModel() {
    val state = MutableStateFlow(SetupState())
    val sessionLost = c.cloud.sessionLost
    private val login = NcLogin()
    private var job: Job? = null

    init {
        viewModelScope.launch { state.update { it.copy(server = c.settings.current().server) } }
    }

    fun setServer(v: String) = state.update { it.copy(server = v.trim(), error = null) }

    /** Starts the browser login; [openBrowser] gets the page to open. */
    fun signIn(openBrowser: (String) -> Unit) {
        val server = state.value.server
        if (server.isBlank() || job?.isActive == true) return
        job = viewModelScope.launch {
            try {
                state.update { it.copy(status = "Contacting the server…", error = null) }
                val start = login.start(server)
                state.update { it.copy(waiting = start, status = null) }
                openBrowser(start.loginUrl)
                // The browser login stays valid for 20 minutes.
                val deadline = System.currentTimeMillis() + 20 * 60_000
                var account: NcAccount? = null
                while (account == null) {
                    if (System.currentTimeMillis() > deadline) error("The login timed out. Try again.")
                    delay(2_000)
                    account = runCatching { login.poll(start) }.getOrNull()
                }
                state.update { it.copy(waiting = null, status = "Loading your files…") }
                val name = Nextcloud(account).displayName()
                c.sync.forgetLocal()
                c.cloud.signIn(account.copy(displayName = name))
                runCatching { c.sync.syncNow() }
                state.update { it.copy(status = null, connected = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(waiting = null, status = null, error = e.message ?: "Sign-in failed") }
            }
        }
    }

    fun cancel() {
        job?.cancel()
        state.update { it.copy(waiting = null, status = null) }
    }
}
