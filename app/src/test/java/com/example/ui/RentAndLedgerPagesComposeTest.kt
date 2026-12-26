package com.example.ui

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import java.time.YearMonth
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** „Mieteingänge“, „Mietverlauf“ und „Einnahmen & Ausgaben“ nach Vorlage in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class RentAndLedgerPagesComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val today = YearMonth.now()

    /** WE01 zahlt voll, bei WE02 fehlen im laufenden Monat 100 €; WE03 steht leer. */
    private fun seed() {
        fun unit(number: Int, rent: Double) = WohneinheitStatus("WE0$number", "WE0$number", if (rent > 0) "Vermietet" else "Leerstand",
            if (rent > 0) "Mieter $number" else "", rent, 60.0, if (rent > 0) "2020-01-01" else "", "we-$number")
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A"), listOf(unit(1, 700.0), unit(2, 600.0), unit(3, 0.0))) }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-a" } }
        var id = 700
        fun receipt(month: YearMonth, name: String, amount: Double, income: Boolean, unitId: String = "") =
            Receipt(id = ++id, internalId = "r$id", aussteller = name, datum = "$month-01", uhrzeit = "", bruttobetrag = amount,
                hauptkategorie = if (income) "Miete, Nebenkosten & Kaution" else "Laufende Kosten", unterkategorie = if (income) "Mieteinnahmen" else name,
                kontoNr = "", beschreibung = name, propertyId = "haus-a", unitId = unitId, pruefstatus = "GEPRUEFT", exportStatus = "GEPRUEFT")
        runBlocking {
            (0L..5L).forEach { back ->
                db.receiptDao().insertReceipt(receipt(today.minusMonths(back), "Miete WE01", 700.0, true, "we-1"))
                db.receiptDao().insertReceipt(receipt(today.minusMonths(back), "Miete WE02", if (back == 0L) 500.0 else 600.0, true, "we-2"))
            }
            db.receiptDao().insertReceipt(receipt(today, "Reparatur", 245.0, false))
            db.bankDao().upsertAccount(BankAccount("konto", "Geschäftskonto", iban = "DE12345678901234567890"))
            db.bankDao().insertTransactions(listOf(BankTransaction("versicherung", "konto", "$today-02", amount = -80.0, counterparty = "Versicherung Test",
                purpose = "Beitrag", propertyId = "haus-a",
                reconciliationStatus = BankReconciliationStatus.NO_RECEIPT_REQUIRED)))
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 13 && vm.bankTransactions.value.size == 1 }
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun open(screen: AppScreen, tag: String) { ui.runOnIdle { vm.setScreen(screen) }; waitFor(tag) }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/rent-ledger/$name.png")
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun scroll(list: String, tag: String) { ui.onNodeWithTag(list).performScrollToNode(hasTestTag(tag)); ui.waitForIdle() }
    private fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test fun monthShowsOpenAmountFirstAndHistorySwitchesTheMonth() {
        seed(); open(AppScreen.RENT_OVERVIEW, "rent_month_summary"); capture("handy-monat")
        ui.onNodeWithTag("rent_month_summary").assert(hasText("92 %")).assert(hasText(unitMoney(1200.0))).assert(hasText("Erwartet ${unitMoney(1300.0)}"))
        ui.onNodeWithText("WE02 · ${unitMoney(100.0)} offen").assertExists()
        scroll("rent_month", "rent_month_haus-a:we-2"); ui.onNodeWithTag("rent_month_haus-a:we-2").assert(hasText("Teilweise"))
        scroll("rent_month", "rent_month_haus-a:we-1"); ui.onNodeWithTag("rent_month_haus-a:we-1").assert(hasText("Vollständig"))
        ui.onNodeWithTag("rent_month_haus-a:we-3").assertDoesNotExist()
        scroll("rent_month", "rent_month_history"); capture("handy-monat-verlauf")
        ui.onNodeWithTag("rent_history_${today.minusMonths(1)}").performScrollTo().performClick()
        scroll("rent_month", "units_month")
        ui.waitUntilAndroidState(15_000) { ui.onAllNodes(hasTestTag("rent_month_summary") and hasText("100 %")).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("units_month").assertTextContains(monthLabel(today.minusMonths(1)))
        ui.onNodeWithTag("rent_month_open").assertDoesNotExist()
    }

    @Test fun rentPlanIsAPageAndBackKeepsYearView() {
        seed(); open(AppScreen.RENT_OVERVIEW, "rent_month")
        ui.onNodeWithText("Jahr").performClick(); waitFor("rent_overview"); capture("handy-jahr")
        scroll("rent_overview", "rent_unit_haus-a:we-2")
        ui.onNodeWithTag("rent_edit_haus-a:we-2", useUnmergedTree = true).performClick(); waitFor("rent_plan"); capture("handy-mietverlauf")
        ui.onNodeWithTag("rent_plan_cold").performScrollTo().performTextReplacement("640"); ui.waitForIdle()
        ui.activityRule.scenario.recreate(); waitFor("rent_plan")
        ui.onNodeWithTag("rent_plan_cold").performScrollTo().assertTextContains("640", substring = true); capture("handy-mietverlauf-unten")
        back(); waitFor("rent_overview")
        assertEquals(600.0, vm.getWohneinheitenForProperty(vm.properties.value.first { it.propertyId == "haus-a" }).first { it.unitId == "we-2" }.kaltmiete, .001)
        assertEquals(AppScreen.RENT_OVERVIEW, vm.currentScreen.value)
    }

    @Test fun ledgerOffersReceiptsOnlyAndASingleMonth() {
        seed(); open(AppScreen.LEDGER, "ledger_overview"); capture("handy-einnahmen")
        scroll("ledger_overview", "ledger_bank_bank-versicherung")
        scroll("ledger_overview", "ledger_receipts_only"); ui.onNodeWithTag("ledger_receipts_only").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("ledger_bank_bank-versicherung").assertDoesNotExist()
        scroll("ledger_overview", "ledger_receipt_713"); capture("handy-buchungen")
        scroll("ledger_overview", "ledger_kind_ALL"); ui.onNodeWithTag("ledger_kind_ALL").performClick(); ui.waitForIdle()
        scroll("ledger_overview", "ledger_period"); ui.onNodeWithTag("ledger_period").performClick(); ui.waitForIdle(); capture("handy-zeitraum-offen")
        val other = if (today.monthValue == 1) "Februar" else "Januar"
        ui.onNode(hasText(other) and hasAnyAncestor(hasTestTag("ledger_period_choices"))).performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithTag("ledger_period").assertTextContains(other)
        ui.onNodeWithTag("ledger_bank_bank-versicherung").assertDoesNotExist(); ui.onNodeWithTag("ledger_receipt_713").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        seed(); open(AppScreen.RENT_OVERVIEW, "rent_month_summary"); capture("tablet-monat")
        assertTrue(bounds("rent_month_haus-a:we-2").left >= bounds("rent_month_summary").right)
        ui.onNodeWithText("Jahr").performClick(); waitFor("rent_overview"); capture("tablet-jahr")
        ui.onNodeWithTag("rent_edit_haus-a:we-2", useUnmergedTree = true).performClick(); waitFor("rent_plan"); capture("tablet-mietverlauf")
        assertTrue(bounds("rent_plan_save").left >= bounds("rent_plan_current").right)
        back(); open(AppScreen.LEDGER, "ledger_list"); capture("tablet-einnahmen")
        assertTrue(bounds("ledger_list").left >= bounds("ledger_overview").right)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStaysReadable() {
        seed(); val model = vm
        var ledger by mutableStateOf(false)
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                if (ledger) LedgerScreen(model) else RentOverviewScreen(model)
            }
        } } }
        waitFor("rent_month_summary"); capture("klein-dunkel-200-monat")
        scroll("rent_month", "rent_month_haus-a:we-2"); capture("klein-dunkel-200-einheit")
        assertTrue(bounds("rent_month_haus-a:we-2").right <= 320.dp)
        ui.runOnIdle { ledger = true }; waitFor("ledger_overview"); capture("klein-dunkel-200-einnahmen")
        assertTrue(bounds("ledger_search").right <= 320.dp)
    }
}
