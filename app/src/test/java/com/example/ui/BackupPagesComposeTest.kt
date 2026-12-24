package com.example.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.CloudArchivePlan
import com.example.data.OfflineBackupArchiveInfo
import com.example.data.OfflineBackupRestoreInspector
import com.example.data.OfflineBackupSchedule
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Gestaltung der Sicherungsseiten; die Abläufe prüfen MoreMenu-, Picker- und Controller-Tests. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class BackupPagesComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()

    private fun open() {
        ui.onNodeWithTag("nav_item_more").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_Backup & Cloud"))
        ui.onNodeWithTag("more_item_Backup & Cloud").performClick(); ui.waitForIdle()
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[ReceiptViewModel::class.java] }
        ui.waitUntilAndroidState(15_000) { model.offlineBackupControllerForUi().state.value.run { loaded && !busy } }
        ui.waitForIdle()
    }
    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/backup-pages/$name.png")
    }
    private fun bounds(node: SemanticsNodeInteraction) = node.getUnclippedBoundsInRoot()

    private fun page(dark: Boolean = false, scale: Float = 1f, content: @Composable () -> Unit) {
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = dark) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) { content() }
            }
        } } }
        ui.waitForIdle()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi")
    fun tabletUsesTwoColumnsOnEveryPage() {
        fun beside(left: SemanticsNodeInteraction, right: SemanticsNodeInteraction) {
            assertTrue(bounds(right).left > bounds(left).right)
            assertTrue("Beide Spalten beginnen oben", bounds(right).top < 260.dp)
        }
        open(); capture("tablet-start")
        beside(ui.onNodeWithTag("backup_inventory"), ui.onNodeWithTag("backup_local"))
        tap("backup_local"); capture("tablet-planen"); tap("backup_back")
        tap("backup_restore"); capture("tablet-verlauf")
        beside(ui.onNodeWithText("Lokal"), ui.onNodeWithTag("offline_backup_restore_inspect")); tap("backup_back")
        tap("backup_drive"); capture("tablet-drive")
        beside(ui.onNodeWithTag("connect_drive_button"), ui.onNodeWithText("Alternative Anmeldung / Erweitert")); tap("backup_back")
        tap("backup_settings"); capture("tablet-einstellungen")
        beside(ui.onNodeWithTag("backup_details"), ui.onNodeWithTag("offline_backup_legacy_options"))
        tap("backup_details"); capture("tablet-integritaet"); tap("backup_back")
        tap("offline_backup_legacy_options"); capture("tablet-zip"); tap("backup_back")
        ui.onNodeWithText("Akku & Hintergrund").performClick(); ui.waitForIdle(); capture("tablet-akku")
        beside(ui.onNodeWithText("Hintergrundaktivität"), ui.onNodeWithText("Android-Einstellungen öffnen"))
    }

    @Test fun expandableDriveRowsAnnounceTheirState() {
        open(); tap("backup_drive")
        val advanced = hasTestTag("drive_advanced")
        ui.onNode(advanced and hasStateDescription("Zugeklappt")).performScrollTo().performClick()
        ui.onNode(advanced and hasStateDescription("Aufgeklappt")).assertExists()
        ui.onNodeWithText("Alternative Anmeldung / Erweitert").performScrollTo().performClick()
        ui.onNodeWithTag("connect_drive_webview_button").assertExists()
        ui.onNodeWithText("Alte Drive-Daten übernehmen").performScrollTo().performClick()
        ui.onNodeWithText("Verbinde Google Drive, um frühere Daten zu übernehmen.").assertExists()
    }

    @Test fun connectedDriveKeepsAllActionsReachable() {
        open()
        // Nur der Anzeigezustand; ohne Anmeldung und ohne Netzwerk.
        val model = ui.runOnIdle { ViewModelProvider(ui.activity)[ReceiptViewModel::class.java] }
        ui.runOnIdle {
            mapOf("_googleAccountEmail" to "synthetic@example.invalid", "_isDriveConnected" to true).forEach { (name, value) ->
                @Suppress("UNCHECKED_CAST")
                val flow = ReceiptViewModel::class.java.getDeclaredField(name).apply { isAccessible = true }.get(model)
                    as kotlinx.coroutines.flow.MutableStateFlow<Any?>
                flow.value = value
            }
        }
        tap("backup_drive"); capture("handy-drive-verbunden")
        ui.onNodeWithTag("connect_drive_button").assertDoesNotExist()
        ui.onNodeWithText("Jetzt in Google Drive sichern").assertIsNotEnabled()
        ui.onNodeWithTag("offline_backup_drive_restore_list").assertExists()
        ui.onNodeWithText("Google-Konto").performScrollTo().performClick()
        ui.onNodeWithTag("disconnect_drive_button").performScrollTo().assertIsEnabled()
        ui.onNodeWithText("Alte Drive-Daten übernehmen").performScrollTo().performClick()
        listOf("check_drive_inventory_button", "start_full_restore_button", "restore_dry_run_button").forEach {
            ui.onNodeWithTag(it).performScrollTo().assertIsEnabled()
        }
        capture("handy-drive-alt")
        tap("drive_advanced")
        listOf("sync_drive_button", "audit_original_receipts_button", "metadata_duplicate_report_button",
            "google_drive_diagnose_card").forEach { ui.onNodeWithTag(it).performScrollTo().assertIsDisplayed() }
        capture("handy-drive-diagnose")
    }

    @Test fun columnsKeepTheirStateWhenTheWidthChanges() {
        var width by mutableStateOf(360.dp)
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme {
            Box(Modifier.requiredWidth(width)) {
                BackupColumns(left = { Text("Links") }, right = {
                    var count by remember { mutableIntStateOf(0) }
                    TextButton({ count++ }, Modifier.testTag("zaehler")) { Text("Zähler $count") }
                })
            }
        } } }
        ui.onNodeWithTag("zaehler").performClick()
        val stacked = bounds(ui.onNodeWithTag("zaehler"))
        ui.runOnIdle { width = 800.dp }
        ui.onNodeWithText("Zähler 1").assertExists()
        assertTrue(bounds(ui.onNodeWithTag("zaehler")).left > stacked.left)
    }

    private val weekly = OfflineBackupSchedule.Rule(OfflineBackupSchedule.Cadence.WEEKLY, LocalTime.of(18, 0),
        DayOfWeek.SUNDAY, ZoneId.systemDefault())

    @Test fun plannedBackupShowsItsValuesAndOpensTheDialog() {
        page {
            BackupScheduleControls(OfflineBackupController.State(loaded = true, generationId = "test", folderReady = true),
                false, CloudArchivePlan.State(rule = weekly, due = 1_900_000_000_000), onPower = {}) { _, _, _ -> null }
        }
        listOf("Wöchentlich", "Sonntag", "18:00", "Nächster geplanter Lauf").forEach { ui.onNodeWithText(it).assertIsDisplayed() }
        capture("handy-zeitplan")
        ui.onNodeWithTag("backup_schedule").performClick()
        ui.onNodeWithText("Drive-Zeitplan").assertIsDisplayed()
    }

    private val preview = OfflineBackupRestoreInspector.Preview("test",
        OfflineBackupArchiveInfo("2026-11-08T17:30:00Z", 1, "1.0"),
        mapOf("property_metadata" to 2L, "receipts" to 120L), 125, 412_000_000, emptySet())

    @Test fun checkedArchiveShowsContentsAndTheReplaceWarning() {
        var closed = 0
        page { EncryptedRestorePreviewDialog(preview, { closed++ }) { false } }
        ui.onNodeWithContentDescription("Schritt 2 von 3: Prüfen").assertExists()
        ui.onNodeWithText("Deine aktuellen Daten werden ersetzt. Vorher sichert ImmoPilot den jetzigen Stand.").assertExists()
        capture("handy-vorschau")
        ui.onNodeWithTag("offline_restore_preview_close").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(1, closed) }
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi")
    fun darkLargeFontKeepsActionsReachable() {
        page(dark = true, scale = 2f) {
            Ui2PageHeader("Datensicherung", "Lokal und optional in Google Drive", {}, "backup_back")
            EncryptedBackupControls(OfflineBackupController.State(loaded = true), onFolder = {}, onPassword = {}, onSave = {},
                onCancel = {}, onReload = {}, summary = "120 Belege · 125 Originaldateien")
            EncryptedRestorePreviewDialog(preview, {}) { false }
        }
        capture("schrift-200-oben")
        ui.onNodeWithTag("backup_setup").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("backup_restore").performScrollTo().assertIsDisplayed()
        capture("schrift-200-mitte")
        ui.onNodeWithTag("offline_restore_replace").performScrollTo().assertIsDisplayed()
        capture("schrift-200-unten")
    }
}
