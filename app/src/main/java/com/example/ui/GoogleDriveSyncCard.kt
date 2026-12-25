package com.example.ui

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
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
                    Text("Google-Login (zeitlich begrenzt)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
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
    val isAuditing by viewModel.isAuditingOriginalReceipts.collectAsStateWithLifecycle()
    BackupColumns(left = {
        if (!isConnected) {
            BackupHero("Google Drive verbinden", "Deine lokalen Daten bleiben auch ohne Google Drive erhalten.",
                modifier = Modifier.testTag("google_drive_sync_card"))
            Ui2PrimaryButton("Mit Google Drive verbinden", launchNativeDriveLogin,
                Modifier.fillMaxWidth().testTag("connect_drive_button"), enabled = nativeLoginSession == null)
            val loginStatus = if (nativeLoginSession != null) "Google-Anmeldung läuft …" else syncStatus
            loginStatus?.let { Text(it, Modifier.testTag("drive_login_status"), style = MaterialTheme.typography.bodyMedium) }
        }
        archiveCards()
    }, right = {
        if (isConnected) Ui2Card(Modifier.testTag("google_drive_sync_card")) {
            BackupRow("Google-Konto", Icons.Outlined.Person, detail = "Verbunden", tone = Ui2Tone.Success,
                expanded = accountExpanded) { accountExpanded = !accountExpanded }
            if (accountExpanded) {
                email?.takeIf { it.isNotBlank() }?.let { BackupNote(it) }
                BackupNote("Deine lokalen Daten bleiben auch ohne Google Drive erhalten.")
                OutlinedButton(onClick = { viewModel.disconnectDrive() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = Ui2.buttonHeight).testTag("disconnect_drive_button"),
                    shape = Ui2.controlShape, border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("Trennen", style = MaterialTheme.typography.labelLarge)
                }
            }
        } else Ui2Card {
            BackupRow("Alternative Anmeldung / Erweitert", Icons.Outlined.Person, tone = Ui2Tone.Neutral,
                detail = "Zeitlich begrenzte Web-Verbindung oder Access-Token", expanded = showAdvancedDriveLogin) {
                showAdvancedDriveLogin = !showAdvancedDriveLogin
            }
            if (showAdvancedDriveLogin) {
                Ui2SecondaryButton("Zeitlich begrenzte Web-Verbindung", { showWebViewLogin = true },
                    Modifier.fillMaxWidth().testTag("connect_drive_webview_button"))
                BackupNote("Web- und manuelle Zugangstokens laufen ab. Für eine erneuerbare Verbindung die Google-Anmeldung oben verwenden.")
                // Developer / Testing Fallback
                TextButton(onClick = { showManualInput = !showManualInput }) {
                    Text(if (showManualInput) "Manuelle Verknüpfung ausblenden" else "Manuellen Access-Token eingeben")
                }
                if (showManualInput) {
                    OutlinedTextField(value = manualEmail, onValueChange = { manualEmail = it },
                        label = { Text("E-Mail-Adresse") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = manualTokenInput, onValueChange = { manualTokenInput = it },
                        label = { Text("Google OAuth Access-Token") }, placeholder = { Text("ya29.a0Ac...") },
                        modifier = Modifier.fillMaxWidth())
                    Ui2SecondaryButton("Verbinden mit Token", {
                        if (manualTokenInput.isNotEmpty()) {
                            viewModel.connectDrive(manualEmail, manualTokenInput)
                        } else {
                            viewModel.connectDrive(manualEmail)
                        }
                    }, Modifier.fillMaxWidth().testTag("connect_drive_manual_button"))
                    BackupNote("Tipp: Sie können einen Test-Token von https://developers.google.com/oauthplayground kopieren (Scope: drive.file).")
                }
            }
        }
        Ui2Card {
            BackupRow("Alte Drive-Daten übernehmen", Icons.Outlined.Restore, detail = "Ältere Sicherungen aus Drive",
                tone = Ui2Tone.Neutral, expanded = legacyExpanded) { legacyExpanded = !legacyExpanded }
            if (legacyExpanded) {
                if (isConnected) {
                    recover()
                    Ui2SecondaryButton("Drive-Bestand prüfen", { viewModel.checkForDriveRestore() },
                        Modifier.fillMaxWidth().testTag("check_drive_inventory_button"))
                    Ui2SecondaryButton("Wiederherstellung prüfen – ohne Daten zu ändern", { viewModel.runRestoreDryRun() },
                        Modifier.fillMaxWidth().testTag("restore_dry_run_button"))
                    Ui2PrimaryButton("Ältere Sicherungen wiederherstellen", { showRestoreConfirmDialog = true },
                        Modifier.fillMaxWidth().testTag("start_full_restore_button"))
                } else BackupNote("Verbinde Google Drive, um frühere Daten zu übernehmen.")
            }
            Ui2RowDivider()
            BackupRow("Diagnose und Synchronisierung", Icons.Outlined.Info, Modifier.testTag("drive_advanced"),
                "Verbindung und Bestand prüfen", tone = Ui2Tone.Neutral, expanded = advanced) { advanced = !advanced }
            if (advanced) {
                if (isConnected) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Einzelupload (bisherige Funktion)", style = MaterialTheme.typography.titleSmall)
                            BackupNote("Neue Belege sofort hochladen")
                        }
                        Switch(checked = autoBackup, onCheckedChange = { viewModel.toggleAutoBackup(it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.tertiary,
                                checkedThumbColor = MaterialTheme.colorScheme.onTertiary))
                    }
                    Ui2PrimaryButton(if (isSyncing) "Sende..." else "Synchronisieren", { viewModel.syncAllToDrive() },
                        Modifier.fillMaxWidth().testTag("sync_drive_button"), enabled = !isSyncing)
                    Ui2RowDivider()
                    Text("Google-Drive-Datenspeicherung", style = MaterialTheme.typography.titleSmall)
                    Ui2FactRow("Status", "Verbunden")
                    Ui2FactRow("Systemordner (_BelegApp-Daten)", systemFolderStatus)
                    Ui2FactRow("Letzte Stammdatensicherung", lastBackupTime)
                    syncError?.let { BackupError("Synchronisationsfehler: $it") }
                    Ui2RowDivider()
                    Ui2SecondaryButton(if (isAuditing) "Prüfe Magic-Bytes..." else "Originalbelege prüfen",
                        { viewModel.runOriginalReceiptAudit() },
                        Modifier.fillMaxWidth().testTag("audit_original_receipts_button"), enabled = !isAuditing)
                    Ui2SecondaryButton(if (isCheckingDuplicates) "Suche nach Dubletten..." else "Metadaten-Dubletten prüfen (nur lesen)",
                        { viewModel.runMetadataDuplicateReport() },
                        Modifier.fillMaxWidth().testTag("metadata_duplicate_report_button"), enabled = !isCheckingDuplicates)
                    if (isSyncing || isAuditing || isCheckingDuplicates) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                // Remains available after failures, disconnection and process restart.
                syncReport?.let { report ->
                    Ui2RowDivider()
                    Text(if (isSyncing) "Google Drive wird synchronisiert" else "Letzter Synchronisierungsbericht",
                        style = MaterialTheme.typography.titleSmall)
                    BackupNote(report.currentPhase?.label ?: report.outcome.label)
                    if (report.isCheckpoint) BackupNote("Zwischenstand vor App-Neustart; spätere Vorgänge sind unbekannt.")
                    BackupNote("${report.receiptsProcessed} von ${report.receiptsTotal} Belegen abgeglichen")
                    BackupNote("${report.unchanged} unverändert · ${report.uploaded} übertragen · ${report.metadataOnly} nur Metadaten")
                    BackupNote("${report.failed} fehlgeschlagen · ${report.blocked} gesperrt · ${report.notAttempted} ${if (report.isCheckpoint) "am Speicherpunkt offen" else "nicht versucht"}")
                    if (report.interrupted > 0) BackupNote("${report.interrupted} Belegübertragung(en) unterbrochen")
                    if (report.documents.total > 0) {
                        val docs = report.documents
                        BackupNote("Dokumente: ${docs.processed}/${docs.total} geprüft · ${docs.unchanged} unverändert · ${docs.uploaded} übertragen")
                        BackupNote("${docs.metadataOnly} nur Metadaten · ${docs.failed} fehlgeschlagen · ${docs.blocked} gesperrt · ${docs.interrupted} unterbrochen · ${docs.notAttempted} nicht versucht")
                    }
                    val seconds = report.elapsedMs / 1000
                    BackupNote("Dauer: %02d:%02d".format(seconds / 60, seconds % 60))
                    report.steps.lastOrNull { it.failure != null && it.outcome in setOf(
                        com.example.api.DriveSyncOutcome.FAILED, com.example.api.DriveSyncOutcome.BLOCKED) }?.let { step ->
                        BackupError("${step.phase.label}: ${step.failure?.description}")
                    }
                    if (isSyncing) Ui2SecondaryButton("Sicher abbrechen", viewModel::cancelDriveSynchronization,
                        Modifier.testTag("cancel_drive_sync"))
                    TextButton(onClick = { showSyncDetails = !showSyncDetails }) {
                        Text(if (showSyncDetails) "Diagnose ausblenden" else "Diagnose anzeigen")
                    }
                    if (showSyncDetails) BackupNote(report.germanText())
                    TextButton(onClick = { syncClipboard.setText(AnnotatedString(report.germanText())) },
                        modifier = Modifier.testTag("copy_drive_sync_report")) { Text("Diagnosebericht kopieren") }
                }
                syncStatus?.takeIf { isConnected }?.let { BackupBadge(it) }
                GoogleDriveDiagnoseCard(
                    isConnected = isConnected,
                    email = email,
                    driveTestState = driveTestState,
                    onRunTest = { viewModel.runRealDriveTest() }
                )
            }
        }
    })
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
                            Text("Bleibt erhalten: ${plan.activeMetadataFileId}", color = Ui2Tone.Success.colors.content)
                            Text("Nach Bestätigung werden nur diese verwaisten Dateien gelöscht:")
                            plan.orphanMetadataFileIds.forEach { Text("• $it", fontSize = 12.sp, lineHeight = 16.sp) }
                            Text(
                                "Die aktive metadataFileId wird nicht gelöscht.",
                                fontWeight = FontWeight.Bold,
                                color = Ui2Tone.Danger.colors.content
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
                            result.failures.forEach { Text("• $it", color = Ui2Tone.Danger.colors.content, fontSize = 12.sp, lineHeight = 16.sp) }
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
