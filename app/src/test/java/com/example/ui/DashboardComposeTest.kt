package com.example.ui

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.*
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.YearMonth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class DashboardComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val today = YearMonth.now()

    private fun unit(number: Int, rent: Double, let: Boolean = true) = WohneinheitStatus(name = "WE0$number", label = "WE0$number",
        status = if (let) "Vermietet" else "Leerstand", mieter = if (let) "Mieter $number" else "", kaltmiete = if (let) rent else 0.0,
        wohnflaeche = 60.0, mietvertragsstart = if (let) "2020-01-01" else "", unitId = "unit-$number")

    /** Sieben Monate; im laufenden Monat fehlen bei WE02 100 €. WE03 steht leer. */
    private fun seed() {
        val property = PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", wohneinheiten = "WE01, WE02, WE03")
        ui.runOnIdle { vm.createProperty(property, listOf(unit(1, 1900.0), unit(2, 600.0), unit(3, 0.0, let = false))) }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-a" } }
        val stored = ui.runOnIdle { vm.properties.value.first { it.propertyId == "haus-a" } }
        val units = ui.runOnIdle { vm.getWohneinheitenForProperty(stored) }
        val db = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
        var id = 700
        fun receipt(month: YearMonth, name: String, amount: Double, income: Boolean, unitId: String = "", checked: Boolean = true) =
            Receipt(id = ++id, internalId = "r$id", aussteller = name, datum = "$month-01", uhrzeit = "", bruttobetrag = amount,
                hauptkategorie = if (income) "Miete, Nebenkosten & Kaution" else "Laufende Kosten",
                unterkategorie = if (income) "Mieteinnahmen" else name, kontoNr = "", beschreibung = name, propertyId = "haus-a",
                unitId = unitId, pruefstatus = if (checked) "GEPRUEFT" else "UNGEPRUEFT",
                exportStatus = if (checked) "GEPRUEFT" else "ZU_PRUEFEN")
        runBlocking {
            (0..6).forEach { back ->
                val month = today.minusMonths(back.toLong())
                db.receiptDao().insertReceipt(receipt(month, "Miete WE01", 1900.0, true, units[0].unitId))
                db.receiptDao().insertReceipt(receipt(month, "Miete WE02", if (back == 0) 500.0 else 600.0, true, units[1].unitId))
                db.receiptDao().insertReceipt(receipt(month, "Hausmeister", 210.0 + back * 40, false))
                db.bankDao().insertTransactions(listOf(BankTransaction("rate-$back", "konto", "$month-01", amount = -815.0,
                    counterparty = "Bank", reconciliationStatus = BankReconciliationStatus.NO_RECEIPT_REQUIRED)))
                db.bankLoanAssignmentDao().upsert(BankLoanAssignment("loan-$back", "rate-$back", 1, "haus-a", 815.0,
                    BankLoanPaymentType.REGULAERE_RATE, "$month", createdAt = "", updatedAt = ""))
            }
            db.receiptDao().insertReceipt(receipt(today, "Handwerkerrechnung", 245.0, false, checked = false))
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 22 && vm.bankLoanAssignments.value.size == 7 }
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("+1.130 €").fetchSemanticsNodes().isNotEmpty() &&
            ui.onAllNodesWithTag("dashboard_task_rent").fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun node(tag: String, text: String) = ui.onNode(hasText(text) and (hasTestTag(tag) or hasAnyAncestor(hasTestTag(tag))))
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/dashboard/$name.png")
    }
    private fun show(dark: Boolean = false, scale: Float = 1f) {
        val model = vm
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = dark) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) { DashboardScreen(model) }
        } } }
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("dashboard_letting").fetchSemanticsNodes().isNotEmpty() &&
            ui.onAllNodesWithTag("dashboard_cashflow").fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }

    @Test fun phoneShowsCashflowRingsAndTasksForTheCurrentMonth() {
        seed(); capture("handy-1")
        node("dashboard_cashflow", "2.400 €").assertExists(); node("dashboard_cashflow", "455 €").assertExists()
        node("dashboard_cashflow", "815 €").assertExists()
        ui.onNodeWithTag("dashboard_rent").assert(hasText("96 %") and hasText("von 2.500 €"))
        ui.onNodeWithTag("dashboard_letting").assert(hasText("2/3") and hasText("1 frei") and hasText("Haus A · WE03"))
        ui.onNodeWithText("1 Beleg prüfen").assertExists()
        ui.onNodeWithText("Haus A · WE02 · 100,00 € offen").assertExists()
        ui.onNodeWithTag("dashboard_spending").performScrollTo(); capture("handy-2")
        ui.onNodeWithTag("dashboard_actions").performScrollTo(); capture("handy-3")
    }
    @Test fun choosingAMonthChangesTheFiguresButNotTheTasks() {
        seed()
        val previous = today.minusMonths(1)
        ui.onNodeWithTag("dashboard_month_$previous").assertIsNotSelected().performClick()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("100 %", substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("dashboard_month_$previous").assertIsSelected()
        ui.onNodeWithTag("dashboard_cashflow_amount").assertTextEquals("+1.435 €")
        ui.onNodeWithText("Haus A · WE02 · 100,00 € offen").assertExists()
        ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; ui.waitForIdle()
    }
    @Test fun everyEntryLeadsToItsPage() {
        seed()
        listOf("dashboard_task_receipts" to AppScreen.RECEIPTS_LIST, "dashboard_task_rent" to AppScreen.RENT_OVERVIEW,
            "dashboard_receipt_722" to AppScreen.RECEIPT_DETAIL).forEach { (tag, target) ->
            ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle()
            assertEquals(target, vm.currentScreen.value)
            ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
            assertEquals(AppScreen.DASHBOARD, vm.currentScreen.value)
            ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("dashboard_task_rent").fetchSemanticsNodes().isNotEmpty() }
        }
        listOf("Beleg scannen" to AppScreen.ADD_RECEIPT, "Kontoauszüge importieren" to AppScreen.BANK, "Neue Buchung" to AppScreen.ADD_RECEIPT,
            "Auswertung anzeigen" to AppScreen.LEDGER, "Alle Belege anzeigen (22)" to AppScreen.RECEIPTS_LIST).forEach { (text, target) ->
            ui.onNodeWithText(text).performScrollTo().performClick(); ui.waitForIdle()
            assertEquals(text, target, vm.currentScreen.value)
            ui.runOnIdle { vm.setScreen(AppScreen.DASHBOARD) }; ui.waitForIdle()
        }
    }
    /** Ohne sofort sichtbare Zahlen springt die Seite nach, und ein Tipp trifft das falsche Feld. */
    @Test fun returningShowsTheLastFiguresInTheFirstFrame() {
        seed(); ui.runOnIdle { vm.setScreen(AppScreen.MORE) }; ui.waitForIdle()
        ui.mainClock.autoAdvance = false
        ui.runOnUiThread { vm.setScreen(AppScreen.DASHBOARD) }
        // Genau bis zum ersten Bild der Übersicht; spätere Ergebnisse der Berechnung sind hier noch nicht sichtbar.
        var frames = 0
        while (ui.onAllNodesWithTag("dashboard").fetchSemanticsNodes().isEmpty()) { check(++frames < 100); ui.mainClock.advanceTimeByFrame() }
        ui.onNodeWithTag("dashboard_cashflow_amount").assertTextEquals("+1.130 €")
        ui.onNodeWithTag("dashboard_rent").assertExists(); ui.onNodeWithTag("dashboard_task_rent").assertExists()
        ui.mainClock.autoAdvance = true
    }
    @Test fun emptyInventoryIsShownHonestly() {
        show(); capture("leer")
        ui.onNodeWithTag("dashboard_cashflow_amount").assertTextEquals("0 €")
        ui.onNodeWithText("Zurzeit ist nichts offen.").assertExists(); ui.onNodeWithText("Noch keine Belege erfasst.").assertExists()
        ui.onNodeWithTag("dashboard_letting").assert(hasText("Keine Einheiten"))
        ui.onNodeWithText("erster Monat").assertDoesNotExist()
    }
    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        seed(); capture("tablet")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("dashboard_tasks").left > bounds("dashboard_cashflow").right)
        assertEquals(bounds("dashboard_cashflow").left, bounds("dashboard_actions").left)
        // Ältere Monate sind durch Schieben erreichbar.
        ui.onNodeWithTag("dashboard_month_${today.minusMonths(6)}").assertIsDisplayed()
        ui.onNodeWithTag("dashboard_month_${today.minusMonths(11)}").performScrollTo().assertIsDisplayed()
        show(dark = true); capture("tablet-dunkel")
    }
    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStacksTheRings() {
        seed(); show(dark = true, scale = 2f); capture("klein-dunkel-200")
        val rent = ui.onNodeWithTag("dashboard_rent").getUnclippedBoundsInRoot()
        assertTrue(ui.onNodeWithTag("dashboard_letting").getUnclippedBoundsInRoot().top >= rent.bottom)
        assertTrue(rent.right <= 320.dp)
        ui.onNodeWithTag("dashboard_rent").performScrollTo(); capture("klein-dunkel-200-ringe")
        ui.onNodeWithTag("dashboard_actions").performScrollTo(); capture("klein-dunkel-200-aktionen")
    }
}
