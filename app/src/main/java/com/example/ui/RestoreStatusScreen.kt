package com.example.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

// Only an in-memory image of the dashboard may remain behind the maintenance gate.
internal val LocalFreezeDashboard = staticCompositionLocalOf<() -> Unit> { {} }

internal data class RestoreNotice(val title: String, val message: String, val running: Boolean = false)

internal fun restoreCounts(counts: Map<String, Long>): String {
    val properties = counts["property_metadata"] ?: 0L
    val receipts = counts["receipts"] ?: 0L
    return "$properties " + (if (properties == 1L) "Immobilie" else "Immobilien") +
        " · $receipts " + (if (receipts == 1L) "Beleg" else "Belege")
}

@Composable
internal fun RestoreStatusScreen(failed: Boolean, backdrop: Bitmap? = null, retry: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (backdrop != null) Image(backdrop.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
    RestoreStatusDialog(if (failed) RestoreNotice("Vorgang angehalten",
        "Die Wiederherstellung konnte nicht abgeschlossen werden. Deine Daten bleiben geschützt.")
        else null, retry = if (failed) retry else null)
}

@Composable
internal fun RestoreStatusDialog(notice: RestoreNotice?, retry: (() -> Unit)? = null, close: (() -> Unit)? = null) {
    val running = notice == null || notice.running
    val dismiss = { if (!running) close?.invoke(); Unit }
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("offline_restore_startup_blocked"),
        onDismissRequest = dismiss,
        title = { Text(notice?.title ?: "Wiederherstellung läuft") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (running) {
                    Text("Deine Daten werden wiederhergestellt und geprüft.")
                    LinearProgressIndicator(Modifier.fillMaxWidth().testTag("offline_restore_progress"),
                        color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.primary.copy(alpha = .12f))
                    Text("Bitte lass die App geöffnet.")
                } else Text(requireNotNull(notice).message)
            }
        },
        confirmButton = {
            if (retry != null) Button(onClick = retry, modifier = Modifier.testTag("offline_restore_retry")) { Text("Erneut versuchen") }
            else if (!running) Button(onClick = dismiss, modifier = Modifier.fillMaxWidth()) { Text("Fertig") }
        }
    )
}
