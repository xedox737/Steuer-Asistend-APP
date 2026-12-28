package com.example.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.AppDatabase
import com.example.data.OfflineBackupCoordinator
import com.example.data.Receipt
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** „App zurücksetzen“ in der echten App: Weg dorthin, Bestätigung und Schutz vor versehentlichem Löschen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class AppResetComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val cleared get() = shadowOf(ui.activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isApplicationUserDataCleared

    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun scroll(tag: String) = ui.onNodeWithTag("settings_reset").performScrollToNode(hasTestTag(tag)).let { ui.onNodeWithTag(tag).performScrollTo() }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/app-reset/$name.png")
    }
    private fun open() {
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; waitFor("more_menu")
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen"))
        ui.onNodeWithTag("more_item_App-Einstellungen").performScrollTo().performClick(); waitFor("settings_overview")
        ui.onNodeWithTag("settings_overview").performScrollToNode(hasTestTag("settings_row_app_reset"))
        ui.onNodeWithTag("settings_row_app_reset").performScrollTo()
    }
    private fun openPage() {
        open(); ui.onNodeWithTag("settings_row_app_reset").performClick(); waitFor("settings_reset")
        ui.waitUntilAndroidState(15_000) { vm.offlineBackupControllerForUi().state.value.let { it.loaded && !it.busy } }
    }

    @Test fun deletesOnlyAfterTheTypedWord() {
        runBlocking { db.receiptDao().insertReceipt(Receipt(id = 801, internalId = "b801", displayId = "BLG-801", aussteller = "Test", datum = "2026-11-01",
            uhrzeit = "", bruttobetrag = 1.0, hauptkategorie = "", unterkategorie = "", kontoNr = "", beschreibung = "", propertyId = "haus-a")) }
        open(); capture("handy-einstellungen")
        ui.onNodeWithTag("settings_row_app_reset").performClick(); waitFor("settings_reset"); capture("handy-oben")
        scroll("reset_confirm").assertIsNotEnabled()
        ui.onNodeWithTag("reset_confirm_input").performTextInput("ja"); ui.onNodeWithTag("reset_confirm").assertIsNotEnabled()
        ui.waitUntilAndroidState(15_000) { vm.offlineBackupControllerForUi().state.value.let { it.loaded && !it.busy } }
        ui.onNodeWithTag("reset_confirm_input").performTextReplacement("LÖSCHEN")
        scroll("reset_confirm").assertIsEnabled(); capture("handy-bestaetigt")
        assertFalse(cleared); assertNotNull(runBlocking { db.receiptDao().getReceiptById(801) })

        // Solange noch gespeichert wird, bleibt alles stehen.
        OfflineBackupCoordinator.shared.beginWrite().use {
            ui.onNodeWithTag("reset_confirm").performClick(); waitFor("reset_error"); assertFalse(cleared)
        }
        ui.waitUntilAndroidState(15_000) { runCatching { OfflineBackupCoordinator.shared.beginMaintenance().close() }.isSuccess }
        scroll("reset_confirm").performClick(); ui.waitUntilAndroidState(15_000) { cleared }
        ui.onNodeWithTag("reset_confirm").assertIsNotEnabled()
    }

    @Test fun backupLinkReturnsHereAndLeavingClearsTheWord() {
        openPage()
        scroll("reset_confirm_input").performTextInput("LÖSCHEN")
        scroll("reset_open_backup").performClick()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithContentDescription("Zurück zu den Einstellungen").fetchSemanticsNodes().isNotEmpty() }
        back(); waitFor("settings_reset")
        scroll("reset_confirm").assertIsNotEnabled()
        back(); waitFor("settings_overview"); back(); waitFor("more_menu"); assertFalse(cleared)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi")
    fun tabletShowsBothColumns() {
        open(); capture("tablet-einstellungen")
        ui.onNodeWithTag("settings_row_app_reset").performClick(); waitFor("reset_backup_state")
        ui.onNodeWithText("Das wird gelöscht").assertIsDisplayed(); ui.onNodeWithTag("reset_confirm").assertIsDisplayed()
        capture("tablet")
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-night-320dpi")
    fun darkModeRenders() { openPage(); scroll("reset_confirm_input").performTextInput("LÖSCHEN"); scroll("reset_confirm").assertIsEnabled(); capture("dunkel") }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi")
    fun smallPhoneReachesTheButton() { openPage(); scroll("reset_confirm").assertIsDisplayed(); capture("klein") }
}
