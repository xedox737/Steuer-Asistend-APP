package com.example.ui


import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import com.example.data.OfflineBackupHistory
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class EncryptedBackupControlsTest {
    @Test fun localAndDriveShareTheClockAndKeepSeparateOptions() {
        var drive by mutableStateOf(false)
        state = state.copy(generationId = "test", folderReady = true, folderLabel = "Immosicherung")
        ui.setContent {
            com.example.ui.theme.MyApplicationTheme {
                BackupScheduleControls(state, false, if (drive) com.example.data.CloudArchivePlan.State() else null) { _, _, _ ->
                    error("Dismissing a schedule must not save it")
                }
            }
        }
        ui.onNode(isToggleable()).performClick()
        ui.onNodeWithText("Lokaler Zeitplan").assertIsDisplayed()
        ui.onNodeWithText("Erinnerung einstellen").assertExists()
        ui.waitForIdle()
        ui.runOnUiThread { captureBackupDialog("Lokaler-Zeitplan") }
        ui.onNodeWithText("Abbrechen").performClick()
        ui.runOnIdle { drive = true }
        ui.onNode(isToggleable()).performClick()
        ui.onNodeWithText("Drive-Zeitplan").assertIsDisplayed()
        ui.onNodeWithText("Erinnerung einstellen").assertDoesNotExist()
        ui.onNodeWithText("Wöchentlich").performClick()
        ui.onNodeWithText("Montag").assertExists()
        ui.waitForIdle()
        ui.runOnUiThread { captureBackupDialog("Drive-Zeitplan") }
        ui.onNodeWithText("Abbrechen").performClick()
    }

    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val ui = createAndroidComposeRule<ComponentActivity>()
    private var state by mutableStateOf(OfflineBackupController.State(loaded = true))
    private var configured: Triple<CharArray, CharArray, Boolean>? = null
    private var folderCalls = 0
    private var saveCalls = 0
    private var cancelCalls = 0

    private fun show() = ui.setContent {
        com.example.ui.theme.MyApplicationTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                EncryptedBackupControls(state, onFolder = { folderCalls++ },
                    onPassword = {},
                    onSave = { saveCalls++ }, onCancel = { cancelCalls++ }, onReload = {})
                BackupPreferences(state, false, { folderCalls++ }) { password, confirmation, change ->
                    configured = Triple(password, confirmation, change)
                }
            }
        }
    }
    private fun node(tag: String) = ui.onNodeWithTag("offline_backup_$tag")

    private fun openPasswordDialog() {
        node("password_setup").performScrollTo().performClick()
        // Match existing native Robolectric text-dialog tests: bound the Android
        // window because wrap-content text-input windows do not settle here.
        ui.mainClock.advanceTimeByFrame()
        ui.runOnUiThread {
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            assertTrue(dialog.isShowing)
            val density = ui.activity.resources.displayMetrics.density
            dialog.window!!.setLayout((360 * density).toInt(), (700 * density).toInt())
        }
    }

    @Test fun setupRequiresMatchingPasswordAndTransfersOnlyConfirmedInput() {
        show()
        node("export").assertDoesNotExist()
        ui.onNodeWithTag("backup_setup").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(1, folderCalls) }
        node("include_credentials").assertDoesNotExist()
        openPasswordDialog()
        ui.onNodeWithText("Ohne dieses Passwort ist eine Wiederherstellung nicht möglich. Bitte außerhalb der App sicher aufbewahren.").assertExists()
        ui.waitForIdle()
        ui.runOnUiThread { captureBackupDialog("10-Passwort") }
        node("password").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        node("password_confirmation").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
        node("password").performTextInput("a long recovery password")
        node("password_confirmation").performTextInput("different password")
        node("password_confirm").assertIsNotEnabled()
        node("password_confirmation").performTextReplacement("a long recovery password")
        node("password_confirm").performClick()
        ui.runOnIdle {
            val result = requireNotNull(configured)
            assertArrayEquals("a long recovery password".toCharArray(), result.first)
            assertArrayEquals(result.first, result.second)
            assertFalse(result.third)
            result.first.fill('\u0000'); result.second.fill('\u0000')
        }
        node("password").assertDoesNotExist()
    }

    @Test fun configuredControlsRouteActionsAndCredentialOptIn() {
        state = state.copy(generationId = "generation", folderReady = true, folderLabel = "Sicherungen")
        show()
        node("folder").performScrollTo().performClick()
        node("include_credentials").assertDoesNotExist()
        node("export").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(1, folderCalls); assertEquals(1, saveCalls) }
        openPasswordDialog()
        ui.onNodeWithText("Ältere Archive benötigen weiterhin ihr bisheriges Passwort.").assertExists()
        node("password").performTextInput("new recovery password")
        node("password_confirmation").performTextInput("new recovery password")
        node("password_confirm").performClick()
        ui.runOnIdle {
            assertTrue(requireNotNull(configured).third)
            configured!!.first.fill('\u0000'); configured!!.second.fill('\u0000')
        }
    }

    @Test fun restoreFailureIdentifiesOperationWithoutExposingTechnicalDetails() {
        state = state.copy(operationFailed = true, failedOperation = OfflineBackupController.Operation.RESTORING,
            status = "private/archive/path")
        show()
        ui.onNodeWithText("Wiederherstellung nicht abgeschlossen").assertExists()
        ui.onNodeWithText("private/archive/path").assertDoesNotExist()
    }

    @Test fun busyStateBlocksChangesAndOffersCancellation() {
        state = state.copy(generationId = "generation", folderReady = true,
            operation = OfflineBackupController.Operation.SAVING, status = "Zielsicherung wird geprüft")
        show()
        node("password_setup").assertIsNotEnabled()
        node("folder").assertIsNotEnabled()
        node("include_credentials").assertDoesNotExist()
        node("export").assertIsNotEnabled()
        node("progress").assertExists()
        node("v2_status").assertTextEquals("Zielsicherung wird geprüft")
        node("cancel").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(1, cancelCalls); state = state.copy(operation = null, keyProblem = "Schlüssel nicht verfügbar") }
        node("password_setup").assertIsNotEnabled()
    }

    @Test fun dismissedPasswordIsAbsentOnReopening() {
        show()
        openPasswordDialog()
        node("password").performTextInput("discard this password")
        ui.onNodeWithText("Abbrechen").performClick()
        openPasswordDialog()
        node("password").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        node("password_confirm").assertIsNotEnabled()
        assertNull(configured)
    }

    @Test fun historyShowsVerifiedSuccessAttemptAndRestoreSeparately() {
        fun id() = UUID.randomUUID().toString()
        val success = OfflineBackupHistory.Event(id(), OfflineBackupHistory.Kind.FULL, OfflineBackupHistory.Outcome.VERIFIED,
            1_700_000_000_000, 1024, null, OfflineBackupHistory.Origin.MANUAL, id(), "content://synthetic/document/full", 2, 3)
        val failed = OfflineBackupHistory.Event(id(), OfflineBackupHistory.Kind.FULL, OfflineBackupHistory.Outcome.FAILED,
            1_700_000_001_000, failure = OfflineBackupHistory.Failure.STORAGE, origin = OfflineBackupHistory.Origin.MANUAL)
        val restore = OfflineBackupHistory.Event(id(), OfflineBackupHistory.Kind.RESTORE, OfflineBackupHistory.Outcome.ROLLED_BACK, 1_700_000_002_000)
        state = state.copy(history = OfflineBackupHistory.History(listOf(success, failed, restore), failed, success, null, restore),
            lastSuccessTargetLabel = "Sicherung.immopilot")
        ui.setContent { com.example.ui.theme.MyApplicationTheme { Column { BackupHistorySummary(state) } } }
        node("history_success").assertTextContains("Letzte erfolgreiche Vollsicherung", substring = true)
        node("history_attempt").assertTextContains("fehlgeschlagen: Speicher- oder Schreibfehler", substring = true)
        node("history_restore").assertTextContains("zurückgesetzt", substring = true)
        ui.onNodeWithText("Ziel: Sicherung.immopilot", substring = true).assertExists()
        ui.runOnIdle {
            val busy = failed.copy(origin = OfflineBackupHistory.Origin.AUTOMATIC, failure = OfflineBackupHistory.Failure.BUSY)
            state = state.copy(lastSuccessTargetLabel = null, history = state.history!!.copy(lastAttempt = busy))
        }
        node("history_attempt").assertTextContains("Automatische Vollsicherung", substring = true)
        node("history_attempt").assertTextContains("Daten geändert", substring = true)
        ui.onNodeWithText("Ziel: Zielname nicht verfügbar", substring = true).assertExists()
        ui.runOnIdle { state = state.copy(history = null, historyProblem = "Verlauf nicht verfügbar") }
        node("history_error").assertTextEquals("Verlauf nicht verfügbar")
        node("history_success").assertDoesNotExist()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h720dp-320dpi")
class NarrowBackupScheduleTest {
    @Test fun scheduleEntryAndCadenceAreSavedTogether() {
        var saved: com.example.data.OfflineBackupSchedule.Rule? = null
        ui.setContent {
            com.example.ui.theme.MyApplicationTheme {
                BackupScheduleControls(OfflineBackupController.State(loaded = true, generationId = "test",
                    folderReady = true, folderLabel = "Immosicherung"), false) { _, rule, _ ->
                    saved = rule
                    kotlinx.coroutines.Job()
                }
            }
        }
        ui.onNode(isToggleable()).performClick()
        ui.onNodeWithText("Täglich").assertIsSelected()
        ui.onNodeWithText("Monatlich").assertIsDisplayed().performClick()
        ui.onNodeWithText("Am 1. jedes Monats").assertExists()
        ui.onNodeWithText("Wöchentlich").assertIsDisplayed().performClick()
        ui.onNodeWithTag("schedule_day").assertIsDisplayed().performClick()
        ui.onNodeWithText("Zeitplan speichern").assertIsDisplayed()
        ui.runOnUiThread { captureBackupDialog("wochentag") }
        ui.onNodeWithText("Freitag").performScrollTo().performClick()
        ui.onNodeWithTag("schedule_day").assertTextContains("Freitag")
        ui.onNodeWithContentDescription("Uhrzeit eingeben").assertIsDisplayed().performClick()
        ui.onNodeWithTag("schedule_time").performTextReplacement("24:00")
        ui.onNodeWithText("Zeitplan speichern").assertIsNotEnabled()
        ui.onNodeWithTag("schedule_time").performTextReplacement("02:40")
        ui.onNodeWithContentDescription("Uhr anzeigen").assertIsDisplayed().performClick()
        ui.onNodeWithText("Zeitplan speichern").performClick()
        ui.runOnIdle {
            assertEquals(java.time.LocalTime.of(2, 40), saved?.time)
            assertEquals(java.time.DayOfWeek.FRIDAY, saved?.day)
            assertEquals(com.example.data.OfflineBackupSchedule.Cadence.WEEKLY, saved?.cadence)
        }
    }

    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun delayedCloudStartAndAndroidSettingsAtNarrowWidth() {
        assertNull(startDelayLabel(1L, 59000L))
        assertTrue(backgroundHint(true, true, true)!!.contains("Hintergrundaktivität"))
        assertTrue(backgroundHint(false, true, true)!!.contains("Energiesparmodus"))
        assertTrue(backgroundHint(false, false, true)!!.contains("Akkuoptimierung"))
        assertNull(backgroundHint(false, false, false))
        val due = 1700000000000L
        val cloud = com.example.data.CloudArchivePlan.State(
            rule = com.example.data.OfflineBackupSchedule.Rule(com.example.data.OfflineBackupSchedule.Cadence.DAILY,
                java.time.LocalTime.of(17, 15), null, java.time.ZoneId.systemDefault()),
            due = due + 86400000L, lastDue = due, lastStart = due + 247 * 60000L)
        ui.setContent {
            com.example.ui.theme.MyApplicationTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BackupScheduleControls(OfflineBackupController.State(loaded = true, generationId = "test"), false, cloud) { _, _, _ -> null }
                }
            }
        }
        ui.onNodeWithText("Start um 4 Std. 7 Min. verzögert").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Android-Einstellungen öffnen").performScrollTo().performClick()
        val intent = org.robolectric.Shadows.shadowOf(ui.activity.application).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals("package:" + ui.activity.packageName, intent.dataString)
    }

    @Test
    fun scheduleAtLargeFontAndNarrowWidth() {
        ui.setContent {
            com.example.ui.theme.MyApplicationTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2f, 1.4f)) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        BackupScheduleControls(OfflineBackupController.State(loaded = true, generationId = "test", folderReady = true, folderLabel = "Testordner"),
                            blocked = false) { _, _, _ -> null }
                    }
                }
            }
        }
        ui.onNode(isToggleable()).performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Zeitplan speichern").assertIsDisplayed()
        ui.onNodeWithText("Abbrechen").assertIsDisplayed()
        ui.onNodeWithText("Lokaler Zeitplan").assertIsDisplayed()
        ui.onNodeWithText("Erinnerung einstellen").assertIsDisplayed()
        ui.runOnUiThread { captureBackupDialog("11-Zeitplan") }
        ui.onNodeWithText("Abbrechen").performClick()
        ui.onNode(isToggleable()).assertIsOff()
    }
}
