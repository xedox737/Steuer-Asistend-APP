package com.example.ui

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.*
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Regelmäßige Ausgaben: Erinnerung auf der Startseite, eigene Seite, Hinweis am Beleg und Sicherung der Auswahl. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class WiederkehrendComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val heute = LocalDate.now()

    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/recurring/$name.png")
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }

    /** Versicherung fehlt seit zwei Monaten, Hausmeister läuft und wurde teurer, Wartung kam lange nicht mehr. */
    private fun seed() {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", wohneinheiten = "WE01"), emptyList()) }
        val db = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
        fun receipt(id: Int, name: String, date: LocalDate, amount: Double, checked: Boolean = true) = Receipt(id = id, internalId = "r$id", aussteller = name,
            datum = "$date", uhrzeit = "", bruttobetrag = amount, hauptkategorie = "Betriebs- / Nebenkosten", unterkategorie = "Hauswart/Hausmeister", kontoNr = "4900",
            beschreibung = name, propertyId = "haus-a", pruefstatus = if (checked) "GEPRUEFT" else "UNGEPRUEFT", exportStatus = if (checked) "EXPORTBEREIT" else "KI_VORSCHLAG")
        runBlocking {
            listOf(receipt(1, "Muster Versicherung", heute.minusMonths(26), 400.0), receipt(2, "Muster Versicherung", heute.minusMonths(14), 420.0),
                receipt(3, "Hausmeister Nord", heute.minusDays(95), 85.0), receipt(4, "Hausmeister Nord", heute.minusDays(65), 85.0),
                receipt(5, "Hausmeister Nord", heute.minusDays(35), 85.0), receipt(6, "Hausmeister Nord", heute.minusDays(5), 120.0, checked = false),
                receipt(7, "Wartung Süd", heute.minusMonths(50), 90.0), receipt(8, "Wartung Süd", heute.minusMonths(38), 95.0)).forEach { db.receiptDao().insertReceipt(it) }
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 8 && vm.properties.value.any { it.propertyId == "haus-a" } }
        waitFor("dashboard_task_recurring")
    }

    @Test fun startPageRemindsAndLeadsToThePageWhereItCanBeSilenced() {
        seed()
        ui.onNodeWithTag("dashboard_task_recurring").performScrollTo().assert(hasText("Muster Versicherung: Rechnung fehlt vermutlich")); capture("handy-start")
        ui.onNodeWithTag("dashboard_task_recurring").performClick(); waitFor("recurring"); capture("handy-seite")
        ui.onNode(hasText("Hausmeister Nord", substring = true) and hasAnyAncestor(hasTestTag("recurring_expected"))).assertExists()
        ui.onNode(hasText("Wartung Süd", substring = true) and hasAnyAncestor(hasTestTag("recurring_ended"))).assertExists()
        ui.onNodeWithTag("recurring_muster versicherung|haus-a").performScrollTo().performClick(); ui.waitForIdle(); capture("handy-offen")
        ui.onNodeWithText("Haus A").assertExists(); ui.onNodeWithText("420,00 €").assertExists()
        ui.onNodeWithTag("recurring_remind").performScrollTo().performClick(); waitFor("recurring_quiet")
        ui.onNodeWithTag("recurring_missing").assertDoesNotExist()
        back(); waitFor("dashboard"); assertEquals(AppScreen.DASHBOARD, vm.currentScreen.value)
        ui.onNodeWithTag("dashboard_task_recurring").assertDoesNotExist()
        assertEquals("Belege bleiben unverändert", 8, vm.receipts.value.size)

        // Die Auswahl gehört zur Sicherung und kommt beim Wiederherstellen zurück, gelernte Regeln stört sie nicht.
        val payload = JSONObject().also { PersistentPreferenceInventory.writePayload(ui.activity, it) }
        PersistentPreferenceInventory.validatePayload(payload)
        ui.runOnIdle { vm.wiederkehrendErinnern("muster versicherung|haus-a", true) }; waitFor("dashboard_task_recurring")
        PersistentPreferenceInventory.restorePayload(ui.activity, payload); vm.loadLearnedRules()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("dashboard_task_recurring").fetchSemanticsNodes().isEmpty() }
        assertTrue(vm.learnedRules.value.isEmpty())
    }

    @Test fun reviewPointsOutAnUnusualAmount() {
        seed()
        ui.runOnIdle { vm.openReceiptReview(6, AppScreen.RECEIPTS_LIST) }; waitFor("receipt_unusual_amount")
        ui.onNodeWithTag("receipt_unusual_amount").performScrollTo()
        ui.onNodeWithText("Betrag 41 % höher als sonst. Üblich waren 85,00 €. Bitte prüfen.").assertExists(); capture("handy-beleg")
        ui.runOnIdle { vm.openReceiptDetail(5, AppScreen.RECEIPTS_LIST) }; waitFor("receipt_knowledge")
        ui.onNodeWithTag("receipt_unusual_amount").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletShowsTwoColumnsAndMemoryLeadsToThePage() {
        seed(); ui.onNodeWithTag("dashboard_task_recurring").performClick(); waitFor("recurring"); capture("tablet-seite")
        assertTrue(ui.onNodeWithTag("recurring_ended").getUnclippedBoundsInRoot().left > ui.onNodeWithTag("recurring_missing").getUnclippedBoundsInRoot().right)
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; ui.waitForIdle()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen")); ui.onNodeWithTag("more_item_App-Einstellungen").performClick()
        waitFor("settings_overview"); ui.onNodeWithTag("settings_row_gehirn").performScrollTo().performClick(); waitFor("gehirn_recurring")
        ui.onNodeWithTag("gehirn_recurring").performScrollTo().assert(hasText("3 erkannt · 1 vermutlich offen")); capture("tablet-gedaechtnis")
        ui.onNodeWithTag("gehirn_recurring").performClick(); waitFor("recurring"); back(); waitFor("gehirn")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-night-320dpi", fontScale = 1.5f) fun largeFontInDarkModeStaysReadable() {
        assertEquals(1.5f, RuntimeEnvironment.getFontScale(), 0f)
        seed(); ui.onNodeWithTag("dashboard_task_recurring").performScrollTo().performClick(); waitFor("recurring"); capture("dunkel-gross")
    }
}
