package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Render before Room and the main navigation are available. */
@Composable
internal fun RestoreStatusScreen(failed: Boolean, retry: () -> Unit) {
    Surface(Modifier.fillMaxSize().testTag("offline_restore_startup_blocked"), color = SoftBackground) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(44.dp).background(AccentBlue.copy(alpha = .12f), Ui2.iconShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Home, null, Modifier.size(28.dp), tint = AccentBlue)
                }
                Text("ImmoPilot", style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold, color = DarkNavy)
            }
            Spacer(Modifier.height(24.dp))
            BackupPanel(
                title = if (failed) "Vorgang angehalten" else "Daten werden geprüft",
                icon = if (failed) Icons.Default.ErrorOutline else Icons.Default.Restore,
                tint = if (failed) CrimsonRed else AccentBlue,
                modifier = Modifier.widthIn(max = 460.dp).semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                Text(
                    if (failed) "Die Wiederherstellung konnte nicht abgeschlossen werden."
                    else "ImmoPilot schließt die Wiederherstellung ab. Bitte lass die App geöffnet.",
                    color = SlateGray, style = MaterialTheme.typography.bodyMedium
                )
                if (!failed) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().testTag("offline_restore_progress"),
                        color = AccentBlue, trackColor = AccentBlue.copy(alpha = .12f))
                }
                Row(Modifier.fillMaxWidth().background(EmeraldGreen.copy(alpha = .09f), Ui2.iconShape).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Lock, null, Modifier.size(20.dp), tint = EmeraldGreen)
                    Text("Deine Daten bleiben geschützt.", color = DarkNavy, style = MaterialTheme.typography.bodyMedium)
                }
                if (failed) {
                    Button(onClick = retry, modifier = Modifier.fillMaxWidth().testTag("offline_restore_retry"),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue, contentColor = Color.White)) {
                        Text("Erneut versuchen")
                    }
                }
            }
        }
    }
}
