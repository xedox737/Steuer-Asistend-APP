package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun maskEmailAddress(email: String?): String {
    if (email.isNullOrBlank()) return "Nicht angemeldet"
    if (!email.contains("@")) return email
    val parts = email.split("@", limit = 2)
    val user = parts[0]
    val domain = parts[1]
    val maskedUser = when {
        user.length <= 2 -> "${user.take(1)}***"
        user.length <= 4 -> "${user.take(2)}***"
        else -> "${user.take(3)}***"
    }
    return "$maskedUser@$domain"
}

fun shortenDriveId(id: String?): String {
    if (id.isNullOrBlank() || id == "Nicht gefunden" || id == "Nicht erstellt") return id ?: "-"
    if (id.length <= 10) return id
    return "${id.take(4)}…${id.takeLast(4)}"
}

@Composable
fun GoogleDriveDiagnoseCard(
    isConnected: Boolean,
    email: String?,
    driveTestState: DriveTestState?,
    onRunTest: () -> Unit
) {
    var isDiagnoseExpanded by remember { mutableStateOf(false) }
    var showTechDetails by remember { mutableStateOf(false) }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current

    val maskedAccount = maskEmailAddress(email)
    val lastTestTime = driveTestState?.testRunTime ?: "Noch nicht durchgeführt"

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("google_drive_diagnose_card"),
        colors = CardDefaults.cardColors(containerColor = SoftBackground),
        border = BorderStroke(1.dp, BorderColor)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Header Row (Klickbar zum Auf-/Zuklappen)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isDiagnoseExpanded = !isDiagnoseExpanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Build,
                        contentDescription = null,
                        tint = AccentBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        "Google-Drive-Diagnose",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkNavy
                    )
                }
                Icon(
                    imageVector = if (isDiagnoseExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (isDiagnoseExpanded) "Einklappen" else "Ausklappen",
                    tint = SlateGray,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (!isDiagnoseExpanded) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Google Drive:", fontSize = 11.sp, color = Color.Gray)
                        Text(
                            if (isConnected) "Verbunden" else "Nicht verbunden",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isConnected) EmeraldGreen else SlateGray
                        )
                    }
                    Text(
                        "Letzte Prüfung: $lastTestTime",
                        fontSize = 10.sp,
                        color = SlateGray
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = BorderColor.copy(alpha = 0.6f))
                Spacer(modifier = Modifier.height(8.dp))

                // 1. Konto
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("Konto", fontSize = 11.sp, color = Color.Gray)
                    Text(maskedAccount, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DarkNavy)
                }

                Spacer(modifier = Modifier.height(6.dp))

                // 2. Verbindungsstatus
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("Verbindungsstatus", fontSize = 11.sp, color = Color.Gray)
                    Text(
                        if (isConnected) "Verbunden" else "Nicht verbunden",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isConnected) EmeraldGreen else SlateGray
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                // 3. Letzte Prüfung
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text("Letzte Prüfung", fontSize = 11.sp, color = Color.Gray)
                    Text(lastTestTime, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = DarkNavy)
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Test-Button
                Button(
                    onClick = onRunTest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("run_real_drive_test_button"),
                    enabled = driveTestState?.isRunning != true,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    if (driveTestState?.isRunning == true) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Prüfe Drive mit Diagnosedateien...", color = Color.White, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Drive-Schreib-/Lesetest starten", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                // Ergänzung Testergebnis
                driveTestState?.let { state ->
                    if (!state.isRunning) {
                        Spacer(modifier = Modifier.height(12.dp))

                        if (state.isSuccess) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(EmeraldGreen.copy(alpha = 0.08f))
                                    .border(1.dp, EmeraldGreen.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                    .padding(10.dp)
                            ) {
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(18.dp))
                                        Text("✓ Google-Drive-Test erfolgreich", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = EmeraldGreen)
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Upload:", fontSize = 11.sp, color = Color.DarkGray)
                                        Text("Erfolgreich", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = EmeraldGreen)
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Download:", fontSize = 11.sp, color = Color.DarkGray)
                                        Text("Erfolgreich", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = EmeraldGreen)
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Datenprüfung:", fontSize = 11.sp, color = Color.DarkGray)
                                        Text("Identisch", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = EmeraldGreen)
                                    }
                                    state.testRunTime?.let { timeStr ->
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Geprüft am:", fontSize = 11.sp, color = Color.DarkGray)
                                            Text(timeStr, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = DarkNavy)
                                        }
                                    }
                                }
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CrimsonRed.copy(alpha = 0.08f))
                                    .border(1.dp, CrimsonRed.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                                    .padding(10.dp)
                            ) {
                                Column {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Default.Warning, contentDescription = null, tint = CrimsonRed, modifier = Modifier.size(18.dp))
                                        Text("⚠ Google-Drive-Test fehlgeschlagen", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = CrimsonRed)
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    state.affectedAction?.let { act ->
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text("Fehler bei:", fontSize = 11.sp, color = CrimsonRed, fontWeight = FontWeight.Bold)
                                            Text(act, fontSize = 11.sp, color = CrimsonRed, fontWeight = FontWeight.Medium)
                                        }
                                    }

                                    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                                        Text("Beschreibung:", fontSize = 11.sp, color = CrimsonRed, fontWeight = FontWeight.Bold)
                                        Text(
                                            state.errorMessage ?: "Unbekannter Fehler",
                                            fontSize = 11.sp,
                                            color = CrimsonRed,
                                            lineHeight = 15.sp
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        TextButton(
                            onClick = { showTechDetails = !showTechDetails },
                            modifier = Modifier.fillMaxWidth().testTag("toggle_tech_details_button")
                        ) {
                            Text(
                                if (showTechDetails) "Technische Details verbergen" else "Technische Details anzeigen",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AccentBlue
                            )
                        }

                        if (showTechDetails) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.White)
                                    .border(1.dp, BorderColor, RoundedCornerShape(6.dp))
                                    .padding(10.dp)
                            ) {
                                Text("Technische Details", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = DarkNavy)
                                Spacer(modifier = Modifier.height(6.dp))

                                Text("Vollständiges Konto:", fontSize = 10.sp, color = Color.Gray)
                                Text(email ?: "Nicht angemeldet", fontSize = 11.sp, color = DarkNavy)
                                Spacer(modifier = Modifier.height(4.dp))

                                TechDetailIdRow(
                                    label = "Hauptordner-ID",
                                    fullId = state.mainFolderId,
                                    shortenedId = shortenDriveId(state.mainFolderId),
                                    onCopy = {
                                        clipboardManager.setText(AnnotatedString(state.mainFolderId))
                                        android.widget.Toast.makeText(context, "Hauptordner-ID kopiert", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                )

                                TechDetailIdRow(
                                    label = "Systemordner-ID",
                                    fullId = state.systemFolderId,
                                    shortenedId = shortenDriveId(state.systemFolderId),
                                    onCopy = {
                                        clipboardManager.setText(AnnotatedString(state.systemFolderId))
                                        android.widget.Toast.makeText(context, "Systemordner-ID kopiert", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                )

                                TechDetailIdRow(
                                    label = "Testdatei-ID",
                                    fullId = state.testFileId,
                                    shortenedId = shortenDriveId(state.testFileId),
                                    onCopy = {
                                        clipboardManager.setText(AnnotatedString(state.testFileId))
                                        android.widget.Toast.makeText(context, "Testdatei-ID kopiert", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                )

                                if (state.testReceiptMetadataFileId.isNotBlank()) {
                                    TechDetailIdRow(
                                        label = "Beleg-Metadaten-ID",
                                        fullId = state.testReceiptMetadataFileId,
                                        shortenedId = shortenDriveId(state.testReceiptMetadataFileId),
                                        onCopy = {
                                            clipboardManager.setText(AnnotatedString(state.testReceiptMetadataFileId))
                                            android.widget.Toast.makeText(context, "Beleg-Metadaten-ID kopiert", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }

                                state.httpStatusCode?.let { code ->
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("HTTP-Statuscode:", fontSize = 10.sp, color = Color.Gray)
                                        Text(code.toString(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = DarkNavy)
                                    }
                                }

                                if (state.isReAuthRequired) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Erneute Anmeldung:", fontSize = 10.sp, color = CrimsonRed)
                                        Text("Erforderlich", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = CrimsonRed)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TechDetailIdRow(
    label: String,
    fullId: String,
    shortenedId: String,
    onCopy: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, fontSize = 10.sp, color = Color.Gray)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                shortenedId,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = DarkNavy
            )
            if (fullId.isNotBlank() && fullId != "Nicht gefunden" && fullId != "Nicht erstellt") {
                TextButton(
                    onClick = onCopy,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(24.dp)
                ) {
                    Text("ID kopieren", fontSize = 10.sp, color = AccentBlue)
                }
            }
        }
    }
}
