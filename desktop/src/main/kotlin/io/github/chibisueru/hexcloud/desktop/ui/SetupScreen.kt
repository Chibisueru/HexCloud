package io.github.chibisueru.hexcloud.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.chibisueru.hexcloud.desktop.AppContainer
import io.github.chibisueru.hexcloud.desktop.data.openUrl
import io.github.chibisueru.hexcloud.shared.nextcloud.NcLogin
import io.github.chibisueru.hexcloud.shared.nextcloud.NcLoginStart
import io.github.chibisueru.hexcloud.shared.nextcloud.Nextcloud
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * First start (or after signing out): the user enters their Nextcloud address and approves the
 * app in the browser (Nextcloud's Login Flow v2). The app gets its own app password, which can be
 * revoked from the web interface at any time.
 */
@Composable
fun SetupScreen(c: AppContainer, onConnected: () -> Unit) {
    val scope = rememberCoroutineScope()
    val login = remember { NcLogin() }
    var server by remember { mutableStateOf(c.settings.current.server) }
    var waiting by remember { mutableStateOf<NcLoginStart?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun cancel() { job?.cancel(); job = null; waiting = null; status = null }

    fun signIn() {
        if (server.isBlank() || job != null) return
        error = null
        job = scope.launch {
            try {
                status = "Contacting the server…"
                val start = login.start(server)
                waiting = start
                status = null
                openUrl(start.loginUrl)
                // The browser login stays valid for 20 minutes.
                val deadline = System.currentTimeMillis() + 20 * 60_000
                var account = null as io.github.chibisueru.hexcloud.shared.nextcloud.NcAccount?
                while (account == null) {
                    if (System.currentTimeMillis() > deadline) error("The login timed out. Try again.")
                    delay(2_000)
                    account = runCatching { login.poll(start) }.getOrNull()
                }
                waiting = null
                status = "Loading your files…"
                val name = Nextcloud(account).displayName()
                c.drive.clearLocal()
                c.cloud.signIn(account.copy(displayName = name))
                c.drive.syncNow()
                status = null
                onConnected()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                waiting = null
                status = null
                error = e.message ?: "Sign-in failed"
            } finally {
                job = null
            }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(Icons.Filled.Cloud, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
            Text("Welcome to HexCloud", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Your files, music and videos from your own Nextcloud server.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val w = waiting
            when {
                w != null -> {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                CircularProgressIndicator(Modifier.size(28.dp))
                                Text("Waiting for you in the browser…", style = MaterialTheme.typography.titleMedium)
                            }
                            StepLine(1, "Log in to your Nextcloud in the browser window that opened.")
                            StepLine(2, "Choose “Grant access” for HexCloud.")
                            StepLine(3, "Come back here. The app continues by itself.")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = { openUrl(w.loginUrl) }) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                                    Text("  Open the browser again")
                                }
                                TextButton(onClick = { cancel() }) { Text("Cancel") }
                            }
                        }
                    }
                }
                status != null -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                        Text(status!!, style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton(onClick = { cancel() }) { Text("Cancel") }
                }
                else -> {
                    OutlinedTextField(
                        server, { server = it.trim() }, label = { Text("Server address") },
                        placeholder = { Text("drive.example.com") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { signIn() }),
                    )
                    Text(
                        "The address you open Nextcloud at in the browser. You'll log in there, so HexCloud never sees your password.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    error?.let { ErrorText(it) }
                    Button(onClick = { signIn() }, enabled = server.isNotBlank(), modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Sign in") }
                }
            }
        }
    }
}

@Composable
private fun StepLine(n: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ErrorText(text: String) = Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
