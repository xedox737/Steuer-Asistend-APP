package com.example.ui

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.auth.api.signin.GoogleSignIn

@Composable
internal fun GoogleDriveSyncCard(viewModel: ReceiptViewModel, archiveCards: @Composable () -> Unit,
    recover: @Composable () -> Unit) {
    val context = LocalContext.current
    val consentRequest by viewModel.driveConsentRequest.collectAsStateWithLifecycle()
    var consentId by rememberSaveable { mutableStateOf<Long?>(null) }
    val consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        consentId?.let { viewModel.completeDriveConsent(it, result.resultCode == android.app.Activity.RESULT_OK) }
        consentId = null
    }
    LaunchedEffect(consentRequest?.id) {
        consentRequest?.let { pending ->
            viewModel.takeDriveConsent(pending.id)?.let { request ->
                consentId = request.id
                try {
                    consentLauncher.launch(request.intent)
                } catch (error: android.content.ActivityNotFoundException) {
                    viewModel.completeDriveConsent(request.id, false)
                    consentId = null
                }
            }
        }
    }
    val isConnected by viewModel.isDriveConnected.collectAsStateWithLifecycle()
    val email by viewModel.googleAccountEmail.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isDriveSyncing.collectAsStateWithLifecycle()
    val syncStatus by viewModel.driveSyncStatus.collectAsStateWithLifecycle()
    val syncReport by viewModel.driveSyncReport.collectAsStateWithLifecycle()
    val syncClipboard = LocalClipboardManager.current
    var showSyncDetails by rememberSaveable { mutableStateOf(false) }
    val autoBackup by viewModel.autoDriveBackup.collectAsStateWithLifecycle()
    val systemFolderStatus by viewModel.driveSystemFolderStatus.collectAsStateWithLifecycle()
    val lastBackupTime by viewModel.lastStammdatenBackupTime.collectAsStateWithLifecycle()
    val syncError by viewModel.driveSyncError.collectAsStateWithLifecycle()
    val driveTestState by viewModel.driveTestState.collectAsStateWithLifecycle()

    val restorePreview by viewModel.restorePreview.collectAsStateWithLifecycle()
    val restoreReport by viewModel.restoreReport.collectAsStateWithLifecycle()
    val isRestoreRequired by viewModel.isRestoreRequired.collectAsStateWithLifecycle()
    val isRestoring by viewModel.isRestoring.collectAsStateWithLifecycle()
    var showRestoreConfirmDialog by remember { mutableStateOf(false) }

    val isCheckingDuplicates by viewModel.isCheckingMetadataDuplicates.collectAsStateWithLifecycle()
    val duplicateReport by viewModel.metadataDuplicateReport.collectAsStateWithLifecycle()
    val duplicateError by viewModel.metadataDuplicateError.collectAsStateWithLifecycle()
    val metadataCleanupPreview by viewModel.metadataCleanupPreview.collectAsStateWithLifecycle()
    val metadataCleanupResult by viewModel.metadataCleanupResult.collectAsStateWithLifecycle()
    val isCleaningMetadataDuplicates by viewModel.isCleaningMetadataDuplicates.collectAsStateWithLifecycle()

    var showAdvancedDriveLogin by remember { mutableStateOf(false) }
    var showManualInput by remember { mutableStateOf(false) }
    var manualEmail by remember { mutableStateOf("") }
    var manualTokenInput by remember { mutableStateOf("") }
    var showWebViewLogin by remember { mutableStateOf(false) }

    var nativeLoginSession by rememberSaveable { mutableStateOf<Long?>(null) }
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val session = nativeLoginSession
        nativeLoginSession = null
        if (session != null) {
            viewModel.completeNativeDriveSignIn(session,
                com.example.api.NativeDriveSignIn.read(result.resultCode, result.data))
        }
    }

    val launchNativeDriveLogin = {
        if (nativeLoginSession == null) {
            nativeLoginSession = viewModel.nativeDriveSignInSession()
            try {
                launcher.launch(GoogleSignIn.getClient(context, com.example.api.NativeDriveSignIn.options()).signInIntent)
            } catch (error: android.content.ActivityNotFoundException) {
                nativeLoginSession = null
                viewModel.setSyncStatus("Google-Anmeldung kann nicht geöffnet werden. Google Play-Dienste prüfen. Phase: Start der nativen Anmeldung.")
            }
        }
    }

    if (showWebViewLogin) {
        AlertDialog(
            onDismissRequest = { showWebViewLogin = false },
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Google-Login (zeitlich begrenzt)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = DarkNavy)
                    IconButton(onClick = { showWebViewLogin = false }) {
                        Icon(Icons.Default.Close, contentDescription = "Schließen")
                    }
                }
            },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(450.dp)
                ) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                settings.setSupportZoom(true)
                                settings.userAgentString = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

                                webViewClient = object : WebViewClient() {
                                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        url?.let { currentUrl ->
                                            if (currentUrl.contains("localhost") || currentUrl.contains("firebaseapp.com") || currentUrl.contains("access_token=")) {
                                                val fragment = currentUrl.substringAfter("#", "")
                                                val params = fragment.split("&").associate {
                                                    val parts = it.split("=")
                                                    if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
                                                }
                                                val accessToken = params["access_token"]
                                                if (!accessToken.isNullOrEmpty()) {
                                                    viewModel.connectDrive(manualEmail.ifBlank { email?.takeIf(String::isNotBlank) ?: "Google-Konto (E-Mail nicht verfügbar)" }, accessToken, expiresInSeconds = params["expires_in"]?.toLongOrNull() ?: 3600L)
                                                    showWebViewLogin = false
                                                }
                                            }
                                        }
                                    }

                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                        val currentUrl = request?.url?.toString() ?: ""
                                        if (currentUrl.contains("localhost") || currentUrl.contains("firebaseapp.com") || currentUrl.contains("access_token=")) {
                                            val fragment = currentUrl.substringAfter("#", "")
                                            val params = fragment.split("&").associate {
                                                val parts = it.split("=")
                                                if (parts.size == 2) parts[0] to parts[1] else parts[0] to ""
                                            }
                                            val accessToken = params["access_token"]
                                            if (!accessToken.isNullOrEmpty()) {
                                                viewModel.connectDrive(manualEmail.ifBlank { email?.takeIf(String::isNotBlank) ?: "Google-Konto (E-Mail nicht verfügbar)" }, accessToken, expiresInSeconds = params["expires_in"]?.toLongOrNull() ?: 3600L)
                                                showWebViewLogin = false
                                                return true
                                            }
                                        }
                                        return false
                                    }
                                }

                                val authUrl = "https://accounts.google.com/o/oauth2/v2/auth?" +
                                        "client_id=262346512049-tks9rgpsc7qe27hn5l80rmqdu4obbkai.apps.googleusercontent.com" +
                                        "&redirect_uri=https://gen-lang-client-0729558537.firebaseapp.com/__/auth/handler" +
                                        "&response_type=token" +
                                        "&scope=https://www.googleapis.com/auth/drive.file" +
                                        "&prompt=consent"
                                loadUrl(authUrl)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showWebViewLogin = false }) {
                    Text("Abbrechen")
                }
            }
        )
    }

    var advanced by rememberSaveable { mutableStateOf(false) }
    var accountExpanded by remember { mutableStateOf(false) }
    var legacyExpanded by remember { mutableStateOf(false) }
    if (isConnected) {
        archiveCards()
        BackupGroup {
            BackupRow("Google-Konto", Icons.Default.Person, detail = "Verbunden", positive = true) { accountExpanded = !accountExpanded }
        }
    }
    if (!isConnected || accountExpanded) BackupPanel("Verbindung", Icons.Default.Cloud, Modifier.testTag("google_drive_sync_card"), tint = EmeraldGreen) {
        Text("Deine lokalen Daten bleiben auch ohne Google Drive erhalten.", color = SlateGray)
            if (!isConnected) {

                Button(
                    onClick = launchNativeDriveLogin,
                    enabled = nativeLoginSession == null,
                    modifier = Modifier.fillMaxWidth().testTag("connect_drive_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Icon(Icons.Default.Cloud, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Mit Google Drive verbinden", fontWeight = FontWeight.Bold, color = Color.White)
                }
                val loginStatus = if (nativeLoginSession != null) "Google-Anmeldung läuft …" else syncStatus
                loginStatus?.let { Text(it, color = SlateGray, modifier = Modifier.testTag("drive_login_status")) }

                Spacer(modifier = Modifier.height(8.dp))

                TextButton(onClick = { showAdvancedDriveLogin = !showAdvancedDriveLogin }) {
                    Text(if (showAdvancedDriveLogin) "Erweiterte Anmeldung schließen" else "Alternative Anmeldung / Erweitert")
                }
                if (showAdvancedDriveLogin) {
                OutlinedButton(
                    onClick = { showWebViewLogin = true },
                    modifier = Modifier.fillMaxWidth().testTag("connect_drive_webview_button"),
                    border = BorderStroke(1.dp, BorderColor),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = DarkNavy)
                ) {
                    Text("Zeitlich begrenzte Web-Verbindung", fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text("Web- und manuelle Zugangstokens laufen ab. Für eine erneuerbare Verbindung die Google-Anmeldung oben verwenden.",
                    fontSize = 11.sp, color = Color.Gray)

                // Developer / Testing Fallback
                TextButton(
                    onClick = { showManualInput = !showManualInput },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        if (showManualInput) "Manuelle Verknüpfung ausblenden" else "Manuellen Access-Token eingeben",
                        fontSize = 11.sp,
                        color = Color.Gray
                    )
                }

                if (showManualInput) {
                    OutlinedTextField(
                        value = manualEmail,
                        onValueChange = { manualEmail = it },
                        label = { Text("E-Mail-Adresse") },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = BorderColor
                        )
                    )
                    OutlinedTextField(
                        value = manualTokenInput,
                        onValueChange = { manualTokenInput = it },
                        label = { Text("Google OAuth Access-Token") },
                        placeholder = { Text("ya29.a0Ac...") },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = BorderColor
                        )
                    )
                    Button(
                        onClick = {
                            if (manualTokenInput.isNotEmpty()) {
                                viewModel.connectDrive(manualEmail, manualTokenInput)
                            } else {
                                viewModel.connectDrive(manualEmail)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("connect_drive_manual_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = SlateGray)
                    ) {
                        Text("Verbinden mit Token", color = Color.White)
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Tipp: Sie können einen Test-Token von https://developers.google.com/oauthplayground kopieren (Scope: drive.file).",
                        fontSize = 10.sp,
                        color = Color.Gray,
                        lineHeight = 14.sp
                    )
                }
                }
            } else {
                // Connected state
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(EmeraldGreen.copy(alpha = 0.1f))
                        .border(1.dp, EmeraldGreen.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Success",
                        tint = EmeraldGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            "Verknüpft mit Google Drive",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkNavy
                        )
                        Text(
                            email.orEmpty(),
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                    OutlinedButton(
                        onClick = { viewModel.disconnectDrive() },
                        modifier = Modifier.fillMaxWidth().testTag("disconnect_drive_button"),
                        border = BorderStroke(1.dp, CrimsonRed),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed)
                    ) {
                        Text("Trennen", fontWeight = FontWeight.Bold)
                    }

            }
    }
    if (!isConnected) archiveCards()
    BackupGroup {
        BackupRow("Alte Drive-Daten übernehmen", Icons.Default.Restore) { legacyExpanded = !legacyExpanded }
        if (legacyExpanded) {
            if (isConnected) {
                recover()
                    OutlinedButton(
                        onClick = { viewModel.checkForDriveRestore() },
                        modifier = Modifier.fillMaxWidth().testTag("check_drive_inventory_button"),
                        border = BorderStroke(1.dp, AccentBlue),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentBlue)
                    ) {
                        Text("Drive-Bestand prüfen", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }

                    Button(
                        onClick = { showRestoreConfirmDialog = true },
                        modifier = Modifier.fillMaxWidth().testTag("start_full_restore_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                    ) {
                        Text("Ältere Sicherungen wiederherstellen", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = { viewModel.runRestoreDryRun() },
                    modifier = Modifier.fillMaxWidth().testTag("restore_dry_run_button"),
                    border = BorderStroke(1.dp, SlateGray),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = SlateGray)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Wiederherstellung prüfen – ohne Daten zu ändern", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(8.dp))

            } else Text("Verbinde Google Drive, um frühere Daten zu übernehmen.", color = SlateGray)
        }
    }
    BackupGroup {
        BackupRow(if (advanced) "Diagnose schließen" else "Diagnose und Synchronisierung",
            Icons.Default.Tune, Modifier.testTag("drive_advanced")) { advanced = !advanced }
        if (advanced) {
            if (isConnected) {
                // Auto Backup Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Einzelupload (bisherige Funktion)",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkNavy
                        )
                        Text(
                            "Neue Belege sofort hochladen",
                            fontSize = 11.sp,
                            color = Color.Gray
                        )
                    }
                    Switch(
                        checked = autoBackup,
                        onCheckedChange = { viewModel.toggleAutoBackup(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = EmeraldGreen,
                            uncheckedThumbColor = Color.Gray,
                            uncheckedTrackColor = Color.LightGray
                        )
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = { viewModel.syncAllToDrive() },
                        modifier = Modifier.fillMaxWidth().testTag("sync_drive_button"),
                        enabled = !isSyncing,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Sende...", color = Color.White)
                        } else {
                            Text("Synchronisieren", fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }
                // Google-Drive-Datenspeicherung Metadata Dashboard
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SoftBackground)
                        .border(1.dp, BorderColor, RoundedCornerShape(8.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        "Google-Drive-Datenspeicherung",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkNavy
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Status:", fontSize = 11.sp, color = Color.Gray)
                        Text(
                            if (isConnected) "Verbunden" else "Nicht verbunden",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isConnected) EmeraldGreen else SlateGray
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Systemordner (_BelegApp-Daten):", fontSize = 11.sp, color = Color.Gray)
                        Text(
                            if (isConnected) systemFolderStatus else "Nicht eingerichtet",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isConnected && systemFolderStatus == "Gefunden") EmeraldGreen else Color.Gray
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Letzte Stammdatensicherung:", fontSize = 11.sp, color = Color.Gray)
                        Text(
                            if (isConnected) lastBackupTime else "Nie",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkNavy
                        )
                    }

                    syncError?.let { err ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .background(CrimsonRed.copy(alpha = 0.08f))
                                .padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Error",
                                tint = CrimsonRed,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                "Synchronisationsfehler: $err",
                                fontSize = 10.sp,
                                color = CrimsonRed,
                                fontWeight = FontWeight.Medium,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                    val isAuditing by viewModel.isAuditingOriginalReceipts.collectAsStateWithLifecycle()

                    OutlinedButton(
                        onClick = { viewModel.runOriginalReceiptAudit() },
                        modifier = Modifier.fillMaxWidth().testTag("audit_original_receipts_button"),
                        enabled = !isAuditing,
                        border = BorderStroke(1.dp, EmeraldGreen),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = EmeraldGreen)
                    ) {
                        if (isAuditing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                color = EmeraldGreen,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Prüfe Magic-Bytes...", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Originalbelege prüfen", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = { viewModel.runMetadataDuplicateReport() },
                        modifier = Modifier.fillMaxWidth().testTag("metadata_duplicate_report_button"),
                        enabled = !isCheckingDuplicates,
                        border = BorderStroke(1.dp, AccentBlue),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentBlue)
                    ) {
                        if (isCheckingDuplicates) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                color = AccentBlue,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Suche nach Dubletten...", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Metadaten-Dubletten prüfen (nur lesen)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
            }
            // Remains available after failures, disconnection and process restart.
            syncReport?.let { report ->
                Spacer(modifier = Modifier.height(12.dp))
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(SoftBackground).border(1.dp, BorderColor, RoundedCornerShape(8.dp))
                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (isSyncing) "Google Drive wird synchronisiert" else "Letzter Synchronisierungsbericht",
                        fontWeight = FontWeight.Bold, color = DarkNavy, fontSize = 13.sp)
                    Text(report.currentPhase?.label ?: report.outcome.label, fontSize = 12.sp, color = SlateGray)
                    if (report.isCheckpoint) Text("Zwischenstand vor App-Neustart; spätere Vorgänge sind unbekannt.", fontSize = 11.sp, color = SlateGray)
                    Text("${report.receiptsProcessed} von ${report.receiptsTotal} Belegen abgeglichen", fontSize = 12.sp)
                    Text("${report.unchanged} unverändert · ${report.uploaded} übertragen · ${report.metadataOnly} nur Metadaten", fontSize = 11.sp)
                    Text("${report.failed} fehlgeschlagen · ${report.blocked} gesperrt · ${report.notAttempted} ${if (report.isCheckpoint) "am Speicherpunkt offen" else "nicht versucht"}", fontSize = 11.sp)
                    if (report.interrupted > 0) Text("${report.interrupted} Belegübertragung(en) unterbrochen", fontSize = 11.sp)
                    if (report.documents.total > 0) {
                        val docs = report.documents
                        Text("Dokumente: ${docs.processed}/${docs.total} geprüft · ${docs.unchanged} unverändert · ${docs.uploaded} übertragen", fontSize = 11.sp)
                        Text("${docs.metadataOnly} nur Metadaten · ${docs.failed} fehlgeschlagen · ${docs.blocked} gesperrt · ${docs.interrupted} unterbrochen · ${docs.notAttempted} nicht versucht", fontSize = 11.sp)
                    }
                    val seconds = report.elapsedMs / 1000
                    Text("Dauer: %02d:%02d".format(seconds / 60, seconds % 60), fontSize = 11.sp)
                    report.steps.lastOrNull { it.failure != null && it.outcome in setOf(
                        com.example.api.DriveSyncOutcome.FAILED, com.example.api.DriveSyncOutcome.BLOCKED) }?.let { step ->
                        Text("${step.phase.label}: ${step.failure?.description}", color = CrimsonRed, fontSize = 11.sp)
                    }
                    if (isSyncing) OutlinedButton(onClick = viewModel::cancelDriveSynchronization,
                        modifier = Modifier.testTag("cancel_drive_sync")) { Text("Sicher abbrechen") }
                    TextButton(onClick = { showSyncDetails = !showSyncDetails }) {
                        Text(if (showSyncDetails) "Diagnose ausblenden" else "Diagnose anzeigen")
                    }
                    if (showSyncDetails) Text(report.germanText(), fontSize = 10.sp, color = SlateGray)
                    TextButton(onClick = { syncClipboard.setText(AnnotatedString(report.germanText())) },
                        modifier = Modifier.testTag("copy_drive_sync_report")) { Text("Diagnosebericht kopieren") }
                }
            }

            // Sync status message
            syncStatus?.takeIf { isConnected }?.let { status ->
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SlateGray.copy(alpha = 0.05f))
                        .padding(10.dp)
                ) {
                    Text(
                        status,
                        fontSize = 11.sp,
                        color = SlateGray,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = BorderColor)
            Spacer(modifier = Modifier.height(12.dp))

            // Google-Drive-Diagnose Karte
            GoogleDriveDiagnoseCard(
                isConnected = isConnected,
                email = email,
                driveTestState = driveTestState,
                onRunTest = { viewModel.runRealDriveTest() }
            )

        }
    }
            duplicateReport?.let { report ->
                MetadataDuplicateReportDialog(
                    report = report,
                    onDismiss = { viewModel.dismissMetadataDuplicateReport() },
                    onPrepareCleanup = { viewModel.prepareMetadataDuplicateCleanup(it) }
                )
            }

            metadataCleanupPreview?.let { plan ->
                AlertDialog(
                    onDismissRequest = { if (!isCleaningMetadataDuplicates) viewModel.cancelMetadataDuplicateCleanup() },
                    title = { Text("Verwaiste Metadaten sicher löschen", fontWeight = FontWeight.Bold) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Beleg: ${plan.internalId}")
                            Text("Bleibt erhalten: ${plan.activeMetadataFileId}", color = EmeraldGreen)
                            Text("Nach Bestätigung werden nur diese verwaisten Dateien gelöscht:")
                            plan.orphanMetadataFileIds.forEach { Text("• $it", fontSize = 11.sp) }
                            Text(
                                "Die aktive metadataFileId wird nicht gelöscht.",
                                fontWeight = FontWeight.Bold,
                                color = CrimsonRed
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = { viewModel.confirmMetadataDuplicateCleanup() },
                            enabled = !isCleaningMetadataDuplicates
                        ) {
                            Text(if (isCleaningMetadataDuplicates) "Bereinigung läuft…" else "Jetzt sicher löschen")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { viewModel.cancelMetadataDuplicateCleanup() },
                            enabled = !isCleaningMetadataDuplicates
                        ) { Text("Abbrechen") }
                    }
                )
            }

            metadataCleanupResult?.let { result ->
                AlertDialog(
                    onDismissRequest = { viewModel.dismissMetadataCleanupResult() },
                    title = {
                        Text(
                            if (result.completed) "Bereinigung abgeschlossen" else "Bereinigung teilweise fehlgeschlagen",
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Aktive Datei erhalten: ${result.activeMetadataFileId}")
                            Text("Gelöscht: ${result.deletedMetadataFileIds.size}")
                            result.failures.forEach { Text("• $it", color = CrimsonRed, fontSize = 11.sp) }
                        }
                    },
                    confirmButton = {
                        Button(onClick = { viewModel.dismissMetadataCleanupResult() }) { Text("OK") }
                    }
                )
            }

            duplicateError?.let { err ->
                AlertDialog(
                    onDismissRequest = { viewModel.dismissMetadataDuplicateReport() },
                    title = { Text("Fehler bei Dublettenprüfung", fontWeight = FontWeight.Bold) },
                    text = { Text(err) },
                    confirmButton = {
                        Button(onClick = { viewModel.dismissMetadataDuplicateReport() }) {
                            Text("OK")
                        }
                    }
                )
            }

            if (isRestoreRequired || showRestoreConfirmDialog) {
                DriveRestoreConfirmationDialog(
                    preview = restorePreview,
                    isRestoring = isRestoring,
                    onConfirm = {
                        showRestoreConfirmDialog = false
                        viewModel.performFullRestoreConfirmation()
                    },
                    onDismiss = {
                        showRestoreConfirmDialog = false
                        viewModel.dismissRestoreDialog()
                    }
                )
            }

            restoreReport?.let { report ->
                DriveRestoreReportDialog(
                    report = report,
                    onDismiss = { viewModel.clearRestoreReport() }
                )
            }

            val auditReport by viewModel.originalReceiptAuditReport.collectAsStateWithLifecycle()
            val auditError by viewModel.originalReceiptAuditError.collectAsStateWithLifecycle()

            auditReport?.let { report ->
                OriginalReceiptAuditDialog(
                    report = report,
                    onDismiss = { viewModel.dismissOriginalReceiptAuditReport() },
                    onRepairReceipt = { internalId ->
                        // Handled via main repair flow
                    },
                    onScanReceipt = { internalId ->
                        // Handled via main scan flow
                    },
                    onCorrectMetadata = { internalId, newMime, newFilename ->
                        viewModel.correctReceiptMetadata(internalId, newMime, newFilename)
                    }
                )
            }

            auditError?.let { err ->
                AlertDialog(
                    onDismissRequest = { viewModel.dismissOriginalReceiptAuditReport() },
                    title = { Text("Prüfung fehlgeschlagen", fontWeight = FontWeight.Bold) },
                    text = { Text(err) },
                    confirmButton = {
                        TextButton(onClick = { viewModel.dismissOriginalReceiptAuditReport() }) {
                            Text("OK")
                        }
                    }
                )
            }
}
