package io.github.chibisueru.hexcloud.shared.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import io.github.chibisueru.hexcloud.shared.nextcloud.NcQuota
import io.github.chibisueru.hexcloud.shared.nextcloud.Nextcloud
import kotlinx.coroutines.delay

/** The account's space, asked of the server now and every couple of minutes after. */
@Composable
fun rememberQuota(client: () -> Nextcloud?): NcQuota? {
    val q by produceState<NcQuota?>(null) {
        while (true) {
            client()?.quota()?.let { value = it }
            delay(120_000)
        }
    }
    return q
}

/** "1.2 GB free of 2 GB", or for an account without a limit, what's left on the server. */
fun storageText(q: NcQuota): String =
    if (q.limited) "${bytes(q.free)} free of ${bytes(q.total)}"
    else "${bytes(q.free)} free on the server · ${bytes(q.used)} used"

/** Line under the text: how full it is (only for accounts with a limit). */
@Composable
fun StorageBar(q: NcQuota, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val full by animateFloatAsState(q.fraction.coerceIn(0f, 1f))
    LinearProgressIndicator(
        progress = { full }, modifier = modifier.fillMaxWidth().height(6.dp),
        color = if (full > 0.9f) c.error else c.primary, trackColor = c.surfaceContainerHighest,
        strokeCap = StrokeCap.Round, gapSize = 2.dp, drawStopIndicator = {},
    )
}

/** A small "Storage" block: the text, and the bar for accounts with a limit. */
@Composable
fun StorageMeter(q: NcQuota?, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text("Storage", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            q?.let(::storageText) ?: "Checking…", Modifier.padding(top = 2.dp, bottom = 6.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
        )
        if (q != null) StorageBar(q)
    }
}

internal fun bytes(n: Long): String {
    if (n < 1024) return "$n B"
    val units = listOf("KB", "MB", "GB", "TB")
    var v = n / 1024.0
    var i = 0
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return if (v >= 100 || v == Math.floor(v)) "%.0f %s".format(v, units[i]) else "%.1f %s".format(v, units[i])
}
