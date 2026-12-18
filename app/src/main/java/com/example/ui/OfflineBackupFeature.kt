package com.example.ui

import com.example.R
import androidx.compose.material3.HorizontalDivider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import com.example.data.CloudArchivePlan
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.OfflineBackupRestoreInspector
import com.example.data.OfflineBackupService
import com.example.data.OfflineBackupValidationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

@Composable
internal fun OfflineBackupCard(viewModel: ReceiptViewModel, onExit: () -> Unit = {}, onPageChanged: () -> Unit = {}) {
    var page by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(BackupPage.HOME) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val service = remember(viewModel) { viewModel.offlineBackupServiceForUi() }
    val controller = remember(viewModel) { viewModel.offlineBackupControllerForUi() }
    val backupState by controller.state.collectAsState()
    val localMigration by viewModel.localOriginalMigration.collectAsState()
    val driveConnected by viewModel.isDriveConnected.collectAsState()
    val localRecoveryStatus by viewModel.localOriginalRecoveryStatus.collectAsState()
    var setupPassword by remember { mutableStateOf(false) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val selection = controller.selectFolder(uri)
            if (selection != null) scope.launch {
                selection.join()
                val saved = controller.state.value
                if (page == BackupPage.LOCAL && !saved.operationFailed && saved.folderReady) {
                    saved.schedule?.config?.takeIf { it.enabled }?.let { controller.setSchedule(true, it.rule, it.warningDays) }
                }
                if (page == BackupPage.HOME && !saved.operationFailed && saved.folderReady && !saved.configured && saved.keyProblem == null)
                    setupPassword = true
            }
        }
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    var exportArchive by remember { mutableStateOf<File?>(null) }
    var prepared by remember { mutableStateOf<OfflineBackupService.Prepared?>(null) }
    var restoreUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var driveArchives by remember { mutableStateOf<List<com.example.api.DriveBackupArchiveTransport.RemoteArchive>?>(null) }
    var driveRestoreFile by remember { mutableStateOf<File?>(null) }
    var inspected by remember { mutableStateOf<OfflineBackupRestoreInspector.Prepared?>(null) }
    var inspectStatus by remember { mutableStateOf<String?>(null) }
    var inspectJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose {
        inspectJob?.cancel()
        val owned = inspected
        if (owned != null) scope.launch(Dispatchers.IO + NonCancellable) {
            try { owned.close() } catch (_: Exception) {
                com.example.util.DiagnosticLog.e("OfflineBackup", "Private restore inspection cleanup failed")
            }
        }
        prepared?.close(); exportArchive?.delete(); driveRestoreFile?.delete()
    } }
    fun closeInspected() {
        val owned = inspected ?: return
        inspected = null
        busy = true
        scope.launch(Dispatchers.IO + NonCancellable) {
            try { owned.close() }
            catch (_: Exception) { inspectStatus = "Die privaten Prüfdaten konnten nicht vollständig entfernt werden." }
            finally { busy = false }
        }
    }
    val inspectPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy && !backupState.busy && inspected == null) restoreUri = uri
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val temporary = exportArchive
        if (uri == null || temporary == null) {
            temporary?.delete(); exportArchive = null; busy = false
            if (uri != null) exportStatus = "Die vorbereitete Sicherung ist nicht mehr verfügbar. Bitte erneut speichern."
        } else scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Zieldatei konnte nicht geöffnet werden." }.use { output ->
                        temporary.inputStream().use { it.copyTo(output) }
                    }
                    requireNotNull(context.contentResolver.openInputStream(uri)) { "Zieldatei konnte nicht geprüft werden." }
                        .use { service.inspect(it).close() }
                }
                exportStatus = "Vollständige lokale Sicherung gespeichert."
            } catch (error: CancellationException) { throw error
            } catch (error: OfflineBackupValidationException) { exportStatus = error.message
            } catch (error: Exception) { exportStatus = "Die lokale Sicherung konnte nicht gespeichert und geprüft werden. Die Zieldatei ist möglicherweise unvollständig. Bitte prüfe den Speicherort und versuche es erneut."
            } finally { temporary.delete(); exportArchive = null; busy = false }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy && !backupState.busy) scope.launch {
            busy = true
            try {
                prepared?.close(); prepared = null
                prepared = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)) { "Sicherung konnte nicht geöffnet werden." }.use { service.inspect(it) }
                }
                status = null
            } catch (error: CancellationException) { throw error
            } catch (error: OfflineBackupValidationException) { status = error.message
            } catch (error: Exception) { status = "Die Sicherung konnte nicht gelesen werden. Bitte wähle eine vollständige ImmoPilot-Vollsicherung als ZIP-Datei. Es wurden keine Daten übernommen."
            } finally { busy = false }
        }
    }
    val email by viewModel.googleAccountEmail.collectAsState()
    val key = email?.takeIf { it.isNotBlank() }?.let(CloudArchivePlan::account)
    val revision by CloudArchivePlan.revision.collectAsState()
    var cloud by remember(key) { mutableStateOf(CloudArchivePlan.State()) }
    var cloudProblem by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, revision, page) {
        if (key != null) {
            try {
                cloud = withContext(Dispatchers.IO) { CloudArchivePlan.load(context, key) }
                cloudProblem = false
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { cloudProblem = true }
        }
    }
    val localRevision by com.example.data.OfflineBackupScheduleStore.revision.collectAsState()
    LaunchedEffect(localRevision) {
        if (controller.state.value.loaded) controller.reload()
    }
    var overview by remember { mutableStateOf<BackupInventory?>(null) }
    var inventoryError by remember { mutableStateOf(false) }
    LaunchedEffect(localMigration, localRecoveryStatus, backupState.integrityReport, backupState.history?.lastRestore) {
        try {
            overview = controller.inventory()
            inventoryError = false
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { inventoryError = true }
    }
    val inventory = overview?.let { current ->
        val checked = backupState.inventory?.issues.orEmpty()
        current.copy(issues = (current.issues + checked).distinctBy { it.detail })
    }
    val blocked = busy || prepared != null || inspected != null || restoreUri != null
    val enabled = !blocked && !backupState.busy
    val canDrive = driveConnected && key != null && !cloudProblem
    var cloudPassword by remember { mutableStateOf(false) }
    var technical by remember { mutableStateOf(false) }
    var parents by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    fun go(next: BackupPage) {
        if (next == page) return
        if (page == BackupPage.CLOUD_HISTORY && !busy) inspectStatus = null
        val index = parents.indexOf(next.name)
        val historyTab = page in setOf(BackupPage.HISTORY, BackupPage.CLOUD_HISTORY) &&
            next in setOf(BackupPage.HISTORY, BackupPage.CLOUD_HISTORY)
        parents = when {
            index >= 0 -> ArrayList(parents.take(index))
            historyTab -> parents
            else -> ArrayList(parents + page.name)
        }
        page = next
        onPageChanged()
    }
    fun back() {
        if (inspected != null) { closeInspected(); onPageChanged(); return }
        if (page == BackupPage.HOME) onExit()
        else go(parents.lastOrNull()?.let { BackupPage.valueOf(it) } ?: BackupPage.HOME)
    }
    androidx.activity.compose.BackHandler { back() }
    fun pickFolder() = folder.launch(backupState.config.targetUri?.let(android.net.Uri::parse))
    if (setupPassword) RecoveryPasswordDialog(false, { setupPassword = false }) { password, confirmation ->
        setupPassword = false
        controller.configure(password, confirmation)
    }
    val cloudSummary = if (cloud.success == 0L) "Noch keine erfolgreiche Cloud-Sicherung auf diesem Gerät"
        else "Letzte erfolgreiche Cloud-Sicherung · ${backupTime(cloud.success)} · ${backupSize(cloud.bytes)}"
    fun listArchives() {
        driveArchives = null
        val requestedAccount = key
        go(BackupPage.CLOUD_HISTORY)
        busy = true
        inspectStatus = "Drive-Sicherungen werden geladen …"
        scope.launch {
            try {
                val archives = viewModel.offlineBackupDriveArchives()
                if (requestedAccount != viewModel.googleAccountEmail.value?.let(CloudArchivePlan::account)) return@launch
                driveArchives = archives
                inspectStatus = if (archives.isEmpty()) "Keine fertige Sicherung gefunden." else null
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { inspectStatus = "Sicherungen nicht verfügbar. Bitte Verbindung prüfen." }
            finally { busy = false }
        }
    }
    LaunchedEffect(key) { driveArchives = null }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        TextButton(onClick = ::back, modifier = Modifier.testTag("backup_back")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
            Text(if (inspected != null) "Zurück zur Auswahl" else parents.lastOrNull()?.let { BackupPage.valueOf(it).label } ?: "Zurück zu Mehr")
        }
        Text(if (inspected != null) "Vorschau" else page.label, color = DarkNavy, style = MaterialTheme.typography.headlineSmall,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        if (inspected == null) when (page) {
            BackupPage.HOME -> {
                EncryptedBackupControls(backupState, blocked, onFolder = { pickFolder() }, onPassword = { setupPassword = true },
                    onSave = { inspectStatus = null; controller.save() }, onCancel = { controller.cancel() }, onReload = { controller.reload() },
                    onIssue = { go(BackupPage.INTEGRITY) }, onRestore = { go(BackupPage.RESTORE) }) {
                    BackupHero("Auf diesem Gerät", R.drawable.backup_data, inventory?.let {
                        "${it.receipts} Belege · ${it.originals ?: "–"} Originaldateien\n${it.documents} Dokumente · ${it.transactions} Buchungen"
                    } ?: if (inventoryError) "Daten nicht verfügbar" else "Daten werden geladen …",
                        modifier = Modifier.testTag("backup_inventory").clickable(onClickLabel = "Datenintegrität prüfen") {
                            go(BackupPage.INTEGRITY)
                        })
                }
                if (!inventory?.issues.isNullOrEmpty() || !localMigration?.unresolved.isNullOrEmpty() ||
                    backupState.integrityReport?.contains("Prüfung angehalten:") == true) {
                    BackupGroup { BackupRow("Originaldateien prüfen", Icons.Default.Warning, tint = WarmOrange) { go(BackupPage.INTEGRITY) } }
                }
                BackupHeading("Automatisch sichern")
                BackupGroup {
                    val scheduled = backupState.schedule?.config?.takeIf { it.enabled }
                    BackupRow("Lokal sichern", Icons.Default.Smartphone, Modifier.testTag("backup_local"),
                        scheduled?.let { scheduleLabel(it.rule) } ?: "Zeitplan einrichten", positive = scheduled != null) { go(BackupPage.LOCAL) }
                    HorizontalDivider(color = BorderColor)
                    BackupRow("Google Drive", Icons.Default.CloudQueue, Modifier.testTag("backup_drive"), when {
                        !driveConnected -> "Optional verbinden"
                        cloudProblem || cloud.failed -> "Cloud-Sicherung prüfen"
                        cloud.rule != null -> scheduleLabel(requireNotNull(cloud.rule))
                        cloud.success > 0 -> "Zuletzt ${backupMoment(cloud.success)}"
                        else -> "Verbunden · Zeitplan einrichten"
                    }, tint = EmeraldGreen, positive = driveConnected && !cloud.failed && !cloudProblem && cloud.success > 0) { go(BackupPage.DRIVE) }
                }
                BackupGroup {
                    BackupRow("Sicherungsverlauf", Icons.Default.History, Modifier.testTag("backup_history")) { go(BackupPage.HISTORY) }
                    HorizontalDivider(color = BorderColor)
                    BackupRow("Daten und Einstellungen", Icons.Default.Tune, Modifier.testTag("backup_settings")) { go(BackupPage.SETTINGS) }
                }
            }
            BackupPage.LOCAL -> {
                val next = backupState.schedule?.next
                BackupHero(if (next == null) "Zeitplan einrichten" else "Nächste Sicherung", R.drawable.backup_local,
                    next?.let { backupMoment(it.dueMillis) } ?: "Wähle, wann deine Daten gesichert werden.")
                BackupScheduleControls(backupState, blocked, onFolder = { pickFolder() }, onPower = { go(BackupPage.POWER) }, save = controller::setSchedule)
                if (!backupState.canSave && !backupState.busy) TextButton(onClick = { go(BackupPage.HOME) }) { Text("Zur Einrichtung") }
                if (backupState.operationFailed) Text(backupState.failureTitle, color = CrimsonRed)
            }
            BackupPage.SETTINGS -> {
                val problems = !inventory?.issues.isNullOrEmpty() || !localMigration?.unresolved.isNullOrEmpty() ||
                    backupState.integrityReport?.contains("Prüfung angehalten:") == true
                val good = inventory != null && !problems && backupState.integrityReport?.contains("Originaldateien:") == true
                BackupGroup {
                    BackupRow("Datenintegrität", Icons.Default.VerifiedUser, Modifier.testTag("backup_details"),
                        if (problems) "Hinweise anzeigen" else if (good) "Keine Probleme gefunden" else "Daten und Originale prüfen",
                        tint = if (problems) WarmOrange else if (good) EmeraldGreen else AccentBlue) { go(BackupPage.INTEGRITY) }
                }
                BackupHeading("Sicherung verwalten")
                BackupGroup {
                    BackupPreferences(backupState, blocked, { pickFolder() }) { pass, confirm, change -> controller.configure(pass, confirm, change) }
                    HorizontalDivider(color = BorderColor)
                    BackupRow("Akku & Hintergrund", Icons.Default.BatteryChargingFull) { go(BackupPage.POWER) }
                }
                if (backupState.busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                if (backupState.operationFailed) Text(backupState.failureTitle, color = CrimsonRed)
                else backupState.status?.let { Text(it, color = SlateGray) }
                BackupHeading("Weitere Optionen")
                BackupGroup {
                    BackupRow("Ältere ZIP-Sicherungen", Icons.Default.Layers, Modifier.testTag("offline_backup_legacy_options")) { go(BackupPage.LEGACY) }
                    HorizontalDivider(color = BorderColor)
                    BackupRow("Technische Details", Icons.Default.Info, detail = inventory?.bytes?.let { backupSize(it) + " lokaler Speicher" }) {
                        technical = true
                        go(BackupPage.INTEGRITY)
                    }
                }
            }
            BackupPage.POWER -> BackupPanel("Hintergrundaktivität", Icons.Default.BatteryChargingFull) {
                BackgroundBackupSettings()
                BackupNotificationPermission()
            }
            BackupPage.RESTORE -> {
                BackupHero("Wo liegt deine Sicherung?", R.drawable.backup_restore)
                BackupGroup {
                    BackupRow("Auf diesem Gerät", Icons.Default.FolderOpen, Modifier.testTag("offline_backup_restore_inspect"),
                        "Datei aus einem Ordner auswählen", enabled) { inspectPicker.launch(arrayOf("application/octet-stream")) }
                }
                BackupGroup {
                    BackupRow("Google Drive", Icons.Default.CloudDownload, detail = if (driveConnected) "Cloud-Sicherung auswählen" else "Mit Google Drive verbinden",
                        enabled = enabled, tint = EmeraldGreen) { if (driveConnected) listArchives() else go(BackupPage.DRIVE) }
                }
                BackupBadge("Du brauchst dein Wiederherstellungspasswort.")
                TextButton(onClick = { go(BackupPage.LEGACY) }, enabled = enabled) { Text("Ältere ZIP-Sicherung öffnen") }
            }
            BackupPage.LEGACY -> BackupPanel("V1-ZIP", Icons.Default.Layers) {
                Text("V1-ZIP ist unverschlüsselt und enthält keine Zugangsschlüssel. Nur an einem geschützten Ort speichern.", color = SlateGray)
                OutlinedButton(onClick = {
                    busy = true
                    exportStatus = null
                    scope.launch {
                        var temporary: File? = null
                        var handedToPicker = false
                        try {
                            withContext(Dispatchers.IO) {
                                temporary = service.prepareExport()
                            }
                            exportArchive = temporary
                            export.launch("ImmoPilot-Sicherung-${LocalDate.now()}-${java.util.UUID.randomUUID()}.zip")
                            handedToPicker = true
                        } catch (error: CancellationException) { throw error
                        } catch (error: OfflineBackupValidationException) { exportStatus = error.message
                        } catch (error: Exception) { exportStatus = "Die lokale Sicherung konnte nicht vorbereitet werden. Es wurde keine Zieldatei angelegt. Bitte prüfe den lokalen Speicher und versuche es erneut."
                        } finally {
                            if (!handedToPicker) {
                                temporary?.delete(); exportArchive = null; busy = false
                            }
                        }
                    }
                }, enabled = !busy && !backupState.busy && inspected == null && restoreUri == null,
                    modifier = Modifier.fillMaxWidth().testTag("offline_backup_legacy_export")) { Text("Unverschlüsselte V1-ZIP speichern") }
                OutlinedButton(onClick = { import.launch(arrayOf("application/zip", "application/octet-stream")) }, enabled = !busy && !backupState.busy && inspected == null && restoreUri == null,
                    modifier = Modifier.fillMaxWidth().testTag("offline_backup_import")) { Text("V1-ZIP prüfen und ergänzen") }
                if (busy) Text("Sicherung wird verarbeitet …")
                listOfNotNull(exportStatus, status).forEach { Text(it, Modifier.testTag("offline_backup_status")) }
            }
            BackupPage.HISTORY -> {
                HistoryTabs(false) { if (driveConnected) listArchives() else go(BackupPage.CLOUD_HISTORY) }
                BackupHistoryPage(backupState) { uri -> if (enabled) restoreUri = uri }
            }
            BackupPage.INTEGRITY -> {
                InventoryPanel(inventory, backupState, localMigration?.unresolved?.size ?: 0)
                BackupPanel("Prüfergebnis", Icons.Default.FactCheck) {
                    if (backupState.operation == OfflineBackupController.Operation.CHECKING) {
                        Text("Originale und Zuordnungen werden geprüft …")
                        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { controller.cancel() }) { Text("Abbrechen") }
                    } else {
                        val report = backupState.integrityReport
                        val problems = inventory?.issues.orEmpty()
                        val unresolved = localMigration?.unresolved.orEmpty().size
                        val stopped = report?.contains("Prüfung angehalten:") == true
                        val failed = stopped || inventoryError || problems.isNotEmpty() || unresolved > 0 ||
                            backupState.failedOperation == OfflineBackupController.Operation.CHECKING
                        if (backupState.operationFailed) {
                            Text(backupState.failureTitle, color = MaterialTheme.colorScheme.error)
                            Text("Öffne „Technische Details“ für die Fehlermeldung zum letzten Vorgang.")
                        }
                        BackupBadge(when {
                            inventoryError -> "Bestand konnte nicht geladen werden."
                            problems.isNotEmpty() -> "Auffällige Originaldateien: ${problems.size}"
                            unresolved > 0 -> "Ungeklärte Dateizuordnungen: $unresolved"
                            failed -> "Prüfung angehalten. Ursache unter „Technische Details“."
                            report == null -> "Noch keine vollständige Prüfung"
                            else -> "Prüfung abgeschlossen"
                        }, !failed && report != null, failed)
                        report?.let { Text("Geprüft am ${it.lineSequence().first()}", color = SlateGray) }
                        report?.lineSequence()?.firstOrNull { it.startsWith("Originaldateien ohne direkten Verweis: ") }
                            ?.let { Text("$it Diese Anzahl zählt Dateien ohne Zuordnung. Bilder, die zu einem Beleg gehören, sind hier nicht mitgezählt.") }
                        if (backupState.unusedImages.isNotEmpty()) {
                            UnusedScanImages(backupState.unusedImages, enabled) { controller.removeUnusedImage(it) }
                        }
                        problems.forEach { issue ->
                            androidx.compose.material3.HorizontalDivider(color = BorderColor)
                            Text(issue.name, color = DarkNavy, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                            Text(listOf(issue.date, issue.property).filter(String::isNotBlank).joinToString(" · "), color = SlateGray)
                            Text(issue.reason)
                        }
                        if (problems.isNotEmpty() || unresolved > 0) {
                            Text("Original erneut bereitstellen oder aus dem früheren Drive-Bestand übernehmen.")
                            BackupRow("Zu Google Drive", Icons.Default.Cloud) { go(BackupPage.DRIVE) }
                        }
                        if (problems.isNotEmpty() || unresolved > 0 || stopped) {
                            Text("Eine Rettungssicherung enthält nur verfügbare Daten. Sie ersetzt keine Vollsicherung.", color = SlateGray)
                            OutlinedButton(onClick = { controller.rescue() }, enabled = backupState.canSave && !blocked) {
                                Text("Unvollständige Rettungssicherung speichern")
                            }
                            if (!backupState.canSave && !backupState.busy) Text("Dafür zuerst Ordner und Passwort einrichten.")
                        }
                        if (backupState.operation == OfflineBackupController.Operation.SAVING)
                            androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (!backupState.operationFailed) backupState.status?.let { Text(it) }
                        OutlinedButton(onClick = { controller.checkIntegrity() }, enabled = enabled) { Text("Datenintegrität prüfen") }
                        TextButton(onClick = { technical = !technical }) { Text(if (technical) "Details schließen" else "Technische Details") }
                        if (technical) {
                            Text("Speicherbedarf umfasst lokale Originale, App-Datenbank und gespeicherte Exporte. Dokumente werden ohne Beleganhänge gezählt.")
                            listOfNotNull(report, backupState.status, backupState.keyProblem, backupState.scheduleProblem)
                                .plus(localMigration?.unresolved.orEmpty()).plus(problems.map { it.detail }).distinct().forEach { Text(it) }
                        }
                    }
                }
                BackupPanel("Belege und Dokumente", Icons.Default.Description) { UserDocumentExportControl(viewModel) }
            }
            BackupPage.DRIVE -> GoogleDriveSyncCard(viewModel, archiveCards = {
                if (driveConnected) {
                    val success = cloud.success > 0 && !cloud.failed && !cloudProblem
                    BackupHero(if (success) "Sicherung erfolgreich" else "In Drive sichern", R.drawable.backup_drive,
                        if (success) "${backupMoment(cloud.success)} · ${backupSize(cloud.bytes)}" else cloudSummary, success)
                    if (cloud.failed || cloudProblem) BackupBadge("Letzte Sicherung oder Zeitplan prüfen", warning = true)
                    if (!backupState.configured) BackupRow("Passwort einrichten", Icons.Default.Lock,
                        enabled = enabled && backupState.loaded && backupState.keyProblem == null) { cloudPassword = true }
                    Button(onClick = { controller.saveCloud(requireNotNull(key)) { viewModel.offlineBackupDriveTarget(requireNotNull(key)) } },
                        enabled = canDrive && enabled && backupState.configured, modifier = Modifier.fillMaxWidth(),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = AccentBlue)) {
                        Text("Jetzt in Google Drive sichern")
                    }
                    if (backupState.operation == OfflineBackupController.Operation.CLOUD) {
                        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { controller.cancel() }) { Text("Abbrechen") }
                    }
                    backupState.driveStatus?.takeUnless { it == "Cloud-Sicherung erfolgreich." }?.let { Text(it) }
                    if (backupState.operationFailed) Text("Vorgang fehlgeschlagen. Datenintegrität und Verbindung prüfen.", color = CrimsonRed)
                    if (cloud.failurePhase == CloudArchivePlan.Phase.SNAPSHOT || backupState.operationFailed) OutlinedButton(onClick = {
                        go(BackupPage.INTEGRITY)
                    }) { Text("Datenintegrität prüfen") }
                    BackupGroup {
                        BackupRow("Aus Drive wiederherstellen", Icons.Default.CloudDownload,
                            Modifier.testTag("offline_backup_drive_restore_list"), enabled = enabled, action = ::listArchives)
                    }
                    BackupScheduleControls(backupState, blocked || !canDrive, cloud, onPower = { go(BackupPage.POWER) }) { active, rule, _ ->
                        controller.configureCloud(requireNotNull(key), rule.takeIf { active })
                    }
                }
                BackupGroup {
                    BackupRow("Cloud-Sicherungsverlauf", Icons.Default.History, enabled = enabled) {
                        if (driveConnected) listArchives() else go(BackupPage.CLOUD_HISTORY)
                    }
                }
            }, recover = {
                OutlinedButton(onClick = { viewModel.recoverDriveOriginalsLocally() }, enabled = enabled,
                    modifier = Modifier.fillMaxWidth()) { Text("Fehlende Originalbelege lokal wiederherstellen") }
                localRecoveryStatus?.let { Text(it, color = SlateGray) }
            })
            BackupPage.CLOUD_HISTORY -> {
                HistoryTabs(true) { go(BackupPage.HISTORY) }
                if (driveConnected) driveArchives?.maxByOrNull { it.createdMillis ?: 0L }?.let { latest ->
                    BackupHero("Letzte Sicherung", R.drawable.backup_history,
                        listOfNotNull(latest.createdMillis?.let(::backupMoment), backupSize(latest.bytes)).joinToString(" · "), true)
                }
                BackupPanel("Verfügbare Sicherungen", Icons.Default.CloudDownload) {
                    if (backupState.operation == OfflineBackupController.Operation.RESTORING) {
                        androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Wiederherstellung läuft …")
                    }
                    backupState.history?.lastRestore?.let { Text("Letzte Wiederherstellung · ${backupTime(it.timeMillis)}") }
                    if (busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())

                    if (!driveConnected) {
                        Text("Verbinde Google Drive, um deine Sicherungen aufzulisten.")
                        TextButton(onClick = { go(BackupPage.DRIVE) }) { Text("Zur Verbindung") }
                    } else if (!busy && driveArchives.isNullOrEmpty()) TextButton(onClick = ::listArchives, enabled = driveConnected) { Text("Erneut laden") }
                    if (driveConnected) driveArchives?.forEach { archive ->
                        BackupRow(archive.createdMillis?.let(::backupMoment) ?: "Drive-Sicherung", Icons.Default.CloudDownload,
                            detail = backupSize(archive.bytes), enabled = !busy && !backupState.busy) {
                            busy = true
                            inspectStatus = "Drive-Sicherung wird geprüft und heruntergeladen …"
                            scope.launch {
                                val file = File(context.filesDir, "offline-backup-staging/drive-restore-${java.util.UUID.randomUUID()}.immopilot")
                                try {
                                    require(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
                                    viewModel.downloadOfflineBackupDriveArchive(archive, file)
                                    driveRestoreFile = file
                                    restoreUri = android.net.Uri.fromFile(file)
                                    inspectStatus = null
                                } catch (error: CancellationException) { file.delete(); throw error
                                } catch (_: Exception) {
                                    file.delete()
                                    inspectStatus = "Die ausgewählte Drive-Sicherung konnte nicht vollständig geladen und geprüft werden."
                                } finally { busy = false }
                            }
                        }
                    }
                }
            }
        }
        if (inspected == null && page in setOf(BackupPage.RESTORE, BackupPage.HISTORY, BackupPage.CLOUD_HISTORY)) {
            inspectStatus?.let { Text(it, Modifier.testTag("offline_restore_status")) }
            if (inspectJob?.isActive == true) TextButton(onClick = { inspectJob?.cancel() },
                modifier = Modifier.testTag("offline_restore_cancel")) { Text("Prüfung abbrechen") }
        }
    }
    if (cloudPassword) RecoveryPasswordDialog(false, { cloudPassword = false }) { password, confirmation ->
        cloudPassword = false
        controller.configure(password, confirmation)
    }
    restoreUri?.let { uri ->
        EncryptedRestorePasswordDialog(onDismiss = { restoreUri = null; driveRestoreFile?.delete(); driveRestoreFile = null }, onConfirm = { password ->
            restoreUri = null
            val downloaded = driveRestoreFile
            driveRestoreFile = null
            busy = true
            inspectStatus = "Sicherung wird vollständig entschlüsselt und geprüft …"
            val job = scope.launch {
                try {
                    inspected = OfflineBackupRestoreInspector.inspect(context, password) {
                        context.contentResolver.openInputStream(uri)
                            ?: throw OfflineBackupValidationException("Die Sicherung konnte nicht geöffnet werden.")
                    }
                    onPageChanged()
                    inspectStatus = null
                } catch (error: CancellationException) {
                    inspectStatus = "Prüfung abgebrochen. Es wurden keine Daten übernommen."
                    throw error
                } catch (error: OfflineBackupValidationException) { inspectStatus = "Prüfung fehlgeschlagen. Bitte Passwort und Sicherungsdatei prüfen." }
                catch (_: Exception) { inspectStatus = "Die Sicherung konnte nicht geprüft werden. Es wurden keine Daten übernommen." }
                finally { downloaded?.delete(); password.fill('\u0000'); busy = false }
            }
            job.invokeOnCompletion { password.fill('\u0000') }
            inspectJob = job
        })
    }
    val freezeDashboard = LocalFreezeDashboard.current
    inspected?.let { snapshot -> EncryptedRestorePreviewDialog(snapshot.preview, onClose = { back() },
        onRestore = { includeCredentials ->
            if (controller.restore(snapshot, includeCredentials, viewModel.restoreNotice)) {
                freezeDashboard()
                inspectStatus = null
                inspected = null
                true
            } else false
        }) }
    prepared?.let { snapshot ->
        AlertDialog(onDismissRequest = { if (!busy) { snapshot.close(); prepared = null } },
            title = { Text("Lokale Sicherung wiederherstellen?") },
            text = { Text("${snapshot.propertyCount} Immobilien · ${snapshot.receiptCount} Belege · ${snapshot.fileCount} Originaldateien\n\nFehlende Daten werden ergänzt. Abweichende bestehende Datensätze werden nicht überschrieben; bei einem Konflikt wird die Übernahme vollständig abgebrochen. Für einen Gerätewechsel am besten auf einem leeren App-Bestand wiederherstellen.") },
            confirmButton = { Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { service.restore(snapshot); viewModel.refreshPreferencesAfterRestore() }
                        status = "Lokale Sicherung wiederhergestellt. Vorhandene identische Daten wurden nicht doppelt angelegt."
                        snapshot.close(); prepared = null
                    } catch (error: CancellationException) { throw error
                    } catch (error: OfflineBackupValidationException) { status = error.message
                    } catch (error: Exception) { status = "Die Wiederherstellung konnte nicht abgeschlossen werden. Bitte prüfe die Sicherungsdatei und versuche es erneut."
                    } finally { busy = false }
                }
            }) { Text("Wiederherstellen") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { snapshot.close(); prepared = null }) { Text("Abbrechen") } }
        )
    }
}

@Composable
private fun UnusedScanImages(images: List<com.example.data.OfflineBackupSnapshot.UnusedImage>,
    enabled: Boolean, remove: (com.example.data.OfflineBackupSnapshot.UnusedImage) -> Unit) {
    var index by remember(images) { mutableIntStateOf(0) }
    var open by remember(images) { mutableStateOf(false) }
    val image = images[index]
    OutlinedButton(onClick = { open = true }, enabled = enabled) {
        Text("Nicht zugeordnete Bilder prüfen (${images.size})")
    }
    if (!open) return
    val preview by key(image) {
        produceState<android.graphics.Bitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(image.source.path, options)
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > 640)
                    options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                options.inJustDecodeBounds = false
                android.graphics.BitmapFactory.decodeFile(image.source.path, options)
            }
        }
    }
    AlertDialog(containerColor = MaterialTheme.colorScheme.surface, onDismissRequest = { open = false },
        title = { Text("Bild ${index + 1} von ${images.size}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                preview?.let { androidx.compose.foundation.Image(it.asImageBitmap(), "Bildvorschau", Modifier.fillMaxWidth().height(160.dp)) }
                Text(image.path.substringAfterLast('/'))
                Text(backupSize(image.bytes))
                Text("Dieses Bild ist keinem Eintrag zugeordnet. Entfernen löscht das lokale Bild endgültig. Im Zweifel behalten.")
                if (images.size > 1) TextButton(onClick = { index = (index + 1) % images.size }) { Text("Nächstes Bild") }
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Behalten") } },
        confirmButton = { TextButton(enabled = enabled && preview != null, onClick = { open = false; remove(image) }) {
            Text("Endgültig entfernen", color = MaterialTheme.colorScheme.error)
        } })
}
