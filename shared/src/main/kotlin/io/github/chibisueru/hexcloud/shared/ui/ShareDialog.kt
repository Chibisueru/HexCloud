package io.github.chibisueru.hexcloud.shared.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.chibisueru.hexcloud.shared.nextcloud.NcShare
import io.github.chibisueru.hexcloud.shared.nextcloud.NcSharee
import io.github.chibisueru.hexcloud.shared.nextcloud.Nextcloud
import io.github.chibisueru.hexcloud.shared.nextcloud.ShareKind
import io.github.chibisueru.hexcloud.shared.nextcloud.SharePermission
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Something to share: its path on the server. */
data class ShareTarget(val path: String, val name: String, val folder: Boolean)

/**
 * Nextcloud sharing: with people and groups (who can view, or edit), and by links (with a
 * password and an end date if wanted). One item shows its shares and lets them be changed;
 * several get the same people, and a link each.
 */
@Composable
fun ShareDialog(client: Nextcloud, targets: List<ShareTarget>, onDismiss: () -> Unit, onChanged: () -> Unit = {}) {
    if (targets.isEmpty()) return onDismiss()
    // Done, or a tap outside: the drive learns of the change (its shared marks) once.
    var changed by remember { mutableStateOf(false) }
    fun close() { if (changed) onChanged(); onDismiss() }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(0.94f)) {
            SharePanel(client, targets, onChanged = { changed = true }, onDone = ::close)
        }
    }
}

/** What [ShareDialog] holds. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharePanel(client: Nextcloud, targets: List<ShareTarget>, onChanged: () -> Unit, onDone: () -> Unit) {
    val single = targets.singleOrNull()
    val anyFolder = targets.any { it.folder }
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    var shares by remember { mutableStateOf<List<NcShare>?>(if (single == null) emptyList() else null) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }

    fun work(block: suspend () -> Unit) = scope.launch {
        busy++; error = null
        try { block() } catch (e: Exception) { error = e.message ?: "Something went wrong" } finally { busy-- }
    }
    fun refresh() { onChanged(); reload++ }
    LaunchedEffect(reload) { if (single != null) work { shares = client.shares(single.path) } }

    // Adding people: what's typed, the matches, and what they may do.
    var query by remember { mutableStateOf("") }
    var matches by remember { mutableStateOf<List<NcSharee>>(emptyList()) }
    var edit by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        matches = emptyList()
        if (query.isBlank()) return@LaunchedEffect
        delay(250)
        matches = runCatching { client.sharees(query.trim(), anyFolder) }.getOrElse { error = it.message; emptyList() }
    }
    fun add(who: NcSharee) = work {
        for (t in targets) client.share(t.path, who.kind, who.shareWith, SharePermission.of(edit, t.folder))
        query = ""
        note = "Shared with ${who.name}"
        refresh()
    }

    // A new link's settings.
    var newLink by remember { mutableStateOf(false) }
    var linkPassword by remember { mutableStateOf("") }
    var linkExpires by remember { mutableStateOf<String?>(null) }
    var linkEdit by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf<((String) -> Unit)?>(null) }
    fun createLinks() = work {
        val made = targets.map { t ->
            client.share(t.path, ShareKind.LINK, permissions = if (linkEdit && t.folder) SharePermission.of(true, true) else SharePermission.READ,
                password = linkPassword.ifEmpty { null }, expires = linkExpires)
        }
        clipboard.setText(AnnotatedString(made.mapNotNull { it.url }.joinToString("\n")))
        note = if (made.size == 1) "Link made and copied" else "${made.size} links made and copied"
        newLink = false; linkPassword = ""; linkExpires = null; linkEdit = false
        refresh()
    }

    run {
        run {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp)) {
                Text(if (single != null) "Share “${single.name}”" else "Share ${targets.size} items", style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (busy > 0) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp)) else Spacer(Modifier.padding(top = 16.dp))

                // ---- People ----
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Add people or groups") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("New people:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
                    FilterChip(!edit, { edit = false }, label = { Text("Can view") })
                    Spacer(Modifier.width(8.dp))
                    FilterChip(edit, { edit = true }, label = { Text(if (anyFolder) "Can edit, add and delete" else "Can edit") })
                }
                for (m in matches) Line(if (m.kind == ShareKind.GROUP) Icons.Filled.Group else Icons.Filled.Person, m.name, listOfNotNull(if (m.kind == ShareKind.GROUP) "Group" else null, m.detail).joinToString(" · ").ifEmpty { null },
                    Modifier.clickable { add(m) })
                if (query.isNotBlank() && matches.isEmpty()) Text("No one found yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))

                val list = shares
                if (single != null && list == null) Text("Loading the shares…", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp))
                if (list != null) {
                    val owners = list.map { it.owner }.filter { it != client.account.user }.distinct()
                    if (owners.isNotEmpty()) Text("Shared with you by ${owners.joinToString()}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                    val people = list.filter { it.kind == ShareKind.USER || it.kind == ShareKind.GROUP || it.kind == ShareKind.EMAIL || it.kind == ShareKind.FEDERATED }
                    for (s in people) {
                        val mine = s.owner == client.account.user
                        Line(if (s.kind == ShareKind.GROUP) Icons.Filled.Group else Icons.Filled.Person, s.shareWithName ?: s.shareWith.orEmpty(),
                            if (s.kind == ShareKind.GROUP) "Group" else null) {
                            if (mine) {
                                PermissionMenu(s.canEdit, single!!.folder) { e -> work { client.updateShare(s.id, permissions = SharePermission.of(e, single.folder)); refresh() } }
                                IconButton({ work { client.unshare(s.id); note = "Stopped sharing with ${s.shareWithName ?: s.shareWith}"; refresh() } }) { Icon(Icons.Filled.Close, "Stop sharing") }
                            } else Text(if (s.canEdit) "Can edit" else "Can view", style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    // ---- Links ----
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text("Links", style = MaterialTheme.typography.titleMedium)
                    Text("Anyone with a link can open it, without an account.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (s in list.filter { it.kind == ShareKind.LINK }) LinkRow(s, single?.folder == true, onCopy = { s.url?.let { clipboard.setText(AnnotatedString(it)); note = "Link copied" } },
                        onPassword = { p -> work { client.updateShare(s.id, password = p); note = if (p.isEmpty()) "Password removed" else "Password set"; refresh() } },
                        onExpires = { d -> work { client.updateShare(s.id, expires = d); refresh() } },
                        onPickDate = { pickDate = it },
                        onEdit = { e -> work { client.updateShare(s.id, permissions = SharePermission.of(e, true)); refresh() } },
                        onDelete = { work { client.unshare(s.id); note = "Link deleted"; refresh() } })
                    if (!newLink) TextButton({ newLink = true }, Modifier.padding(top = 4.dp)) {
                        Icon(Icons.Filled.Link, null, Modifier.size(18.dp)); Text(if (single != null) "  New link" else "  New links, one each")
                    } else Column(Modifier.padding(top = 8.dp)) {
                        OutlinedTextField(linkPassword, { linkPassword = it }, singleLine = true, label = { Text("Password (optional)") },
                            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            Checkbox(linkExpires != null, { on -> if (on) pickDate = { linkExpires = it } else linkExpires = null })
                            Text(linkExpires?.let { "Ends after $it" } ?: "Ends on a date", Modifier.clickable { pickDate = { d -> linkExpires = d } })
                        }
                        if (anyFolder) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(linkEdit, { linkEdit = it })
                            Text("Others can add, change and delete", Modifier.clickable { linkEdit = !linkEdit })
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton({ newLink = false }) { Text("Cancel") }
                            Button(::createLinks, enabled = busy == 0) { Text("Make and copy") }
                        }
                    }
                }

                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp)) }
                note?.takeIf { error == null }?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp)) }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) { TextButton(onDone) { Text("Done") } }
            }
        }
    }

    pickDate?.let { onPicked ->
        val today = LocalDate.now(ZoneOffset.UTC)
        val state = rememberDatePickerState(
            initialSelectedDateMillis = today.plusDays(7).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= today.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickDate = null },
            confirmButton = { TextButton({ state.selectedDateMillis?.let { onPicked(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }; pickDate = null }) { Text("OK") } },
            dismissButton = { TextButton({ pickDate = null }) { Text("Cancel") } },
        ) { DatePicker(state, title = { Text("The link works until", Modifier.padding(start = 24.dp, top = 16.dp)) }) }
    }
}

@Composable
private fun Line(icon: ImageVector, title: String, sub: String?, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        end()
    }
}

@Composable
private fun PermissionMenu(canEdit: Boolean, folder: Boolean, onChange: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }) { Text(if (canEdit) "Can edit" else "Can view") }
    DropdownMenu(open, { open = false }) {
        DropdownMenuItem(text = { Text("Can view") }, onClick = { open = false; if (canEdit) onChange(false) })
        DropdownMenuItem(text = { Text(if (folder) "Can edit, add and delete" else "Can edit") }, onClick = { open = false; if (!canEdit) onChange(true) })
    }
}

@Composable
private fun LinkRow(
    s: NcShare, folder: Boolean, onCopy: () -> Unit, onPassword: (String) -> Unit, onExpires: (String) -> Unit,
    onPickDate: (((String) -> Unit)) -> Unit, onEdit: (Boolean) -> Unit, onDelete: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val about = listOfNotNull(
        if (s.canEdit) "others can change it" else null,
        if (s.hasPassword) "password" else null,
        s.expires?.let { "until $it" },
    ).joinToString(" · ").ifEmpty { "Anyone with the link can view" }
    Line(Icons.Filled.Link, s.label ?: s.url ?: "Link", about, Modifier.clickable { open = !open }) {
        IconButton(onCopy) { Icon(Icons.Filled.ContentCopy, "Copy link") }
    }
    if (!open) return
    var password by remember { mutableStateOf("") }
    Column(Modifier.padding(start = 40.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(password, { password = it }, singleLine = true, label = { Text(if (s.hasPassword) "New password" else "Password") },
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
            TextButton({ onPassword(password); password = "" }, enabled = password.isNotEmpty()) { Text("Set") }
        }
        if (s.hasPassword) TextButton({ onPassword("") }) { Text("Remove the password") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(s.expires != null, { on -> if (on) onPickDate(onExpires) else onExpires("") })
            Text(s.expires?.let { "Ends after $it" } ?: "Ends on a date", Modifier.clickable { onPickDate(onExpires) })
        }
        if (folder) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(s.canEdit, onEdit)
            Text("Others can add, change and delete", Modifier.clickable { onEdit(!s.canEdit) })
        }
        TextButton(onDelete) { Text("Delete link", color = MaterialTheme.colorScheme.error) }
    }
}
