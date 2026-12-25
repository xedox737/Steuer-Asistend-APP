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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** „Darlehen“, „Darlehen bearbeiten“ und „AfA Gebäude“ nach Vorlage in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class LoansAndAfaComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val main = Loan(id = 701, propertyId = "haus-a", bezeichnung = "Hauptdarlehen", bank = "Testbank", darlehensbetrag = 240_000.0,
        restschuld = 180_000.0, sollzinsProzent = 3.125, monatlicheRate = 1_050.0, vermietungsanteilProzent = 87.12345,
        startDatum = "2020-01-01", zinsbindungBis = "2036-12-31", laufzeitBis = "2046-12-31")

    private fun seed() {
        ui.runOnIdle {
            vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", gesamtKaufpreis = 300_000.0, gebaeudewert = 240_000.0,
                notariellesKaufdatum = "2020-01-01"),
                listOf(WohneinheitStatus("WE01", "WE01", "Vermietet", "Mieter Test", 500.0, 60.0, "2020-01-01", "we-1")))
        }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-a" } }
        runBlocking {
            db.loanDao().upsertLoan(main)
            db.loanDao().upsertLoan(Loan(id = 702, propertyId = "haus-a", bezeichnung = "Modernisierung", darlehensbetrag = 40_000.0, restschuld = 25_000.0,
                sollzinsProzent = 2.0, monatlicheRate = 300.0, startDatum = "2022-01-01"))
            db.loanDao().upsertLoan(Loan(id = 703, propertyId = "haus-b", bezeichnung = "Fremdes Darlehen", darlehensbetrag = 1.0, restschuld = 1.0, sollzinsProzent = 1.0))
            db.receiptDao().insertReceipt(Receipt(id = 912, aussteller = "Testbank", datum = "${java.time.LocalDate.now().year}-01-31", uhrzeit = "", bruttobetrag = 450.0,
                hauptkategorie = "Finanzierung, Kredite & Versicherungen", unterkategorie = "Kreditzinsen", kontoNr = "", beschreibung = "Zinsen", propertyId = "haus-a"))
        }
        ui.waitUntilAndroidState(15_000) { vm.loans.value.size == 2 && vm.receipts.value.isNotEmpty() }
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun openLoans() {
        ui.runOnIdle { vm.setScreen(AppScreen.PROPERTIES) }; waitFor("property_card_haus-a")
        ui.onNodeWithTag("property_card_haus-a").performScrollTo().performClick(); ui.waitForIdle()
        ui.onNode(hasText("Finanzierung") and hasClickAction()).performScrollTo().performClick(); waitFor("loan_card_701")
    }
    private fun openAfa() {
        ui.onNodeWithTag("nav_item_more").performClick(); ui.waitForIdle()
        ui.onNode(hasText("AfA Gebäude") and hasClickAction()).performScrollTo().performClick(); waitFor("afa_portfolio")
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/loans/$name.png")
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun field(label: String) = ui.onNode(hasText(label) and hasSetTextAction()).performScrollTo()
    private fun click(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun stored() = runBlocking { db.loanDao().getAllLoans().first { it.id == 701 } }
    private fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test fun overviewShowsOnlyThisPropertyAndAssignsInterestReceipts() {
        seed(); openLoans(); capture("handy-darlehen")
        ui.onNodeWithTag("loan_management_card").assert(hasAnyDescendant(hasText(unitMoney(205_000.0))))
        ui.onNodeWithText("Fremdes Darlehen").assertDoesNotExist()
        ui.onNodeWithTag("loan_next_step").performScrollTo().assert(hasAnyDescendant(hasText("Hauptdarlehen: Zinsbindung endet 12/2036"))); capture("handy-darlehen-2")
        ui.onNodeWithText("1 Zinsbeleg noch nicht zugeordnet").performScrollTo().assertExists()
        click("loan_receipt_912")
        ui.onNode(hasText("Hauptdarlehen") and hasAnyAncestor(isDialog())).performClick(); ui.waitForIdle()
        ui.onNodeWithText("1 Zinsbeleg noch nicht zugeordnet").assertDoesNotExist()
        ui.onNodeWithTag("loan_receipt_912").assert(hasText("Hauptdarlehen", substring = true)); capture("handy-schuldzinsen")
        val assigned = PersistentPreferenceInventory.open(ui.activity, "loan_interest_assignments").getInt("receipt_912", 0)
        assertEquals(701, assigned)
    }

    @Test fun editorKeepsEveryValueValidatesAndSurvivesRotation() {
        seed(); openLoans(); click("loan_card_701"); waitFor("loan_editor"); capture("handy-bearbeiten")
        click("save_loan_button"); waitFor("loan_card_701"); assertEquals("Öffnen und Speichern ändert keinen Wert", main, stored())
        click("loan_card_701"); field("Restschuld €*").performTextReplacement("-5"); field("Tilgung %").performTextReplacement("abc")
        click("save_loan_button"); capture("handy-bearbeiten-fehler")
        ui.onNodeWithTag("loan_error_BALANCE", useUnmergedTree = true).assertTextEquals("Der Wert darf nicht negativ sein.")
        ui.onNodeWithTag("loan_error_REPAYMENT", useUnmergedTree = true).assertTextEquals("Bitte eine gültige Zahl eingeben.")
        assertEquals(main, stored())
        field("Restschuld €*").performTextReplacement("175.000,50"); field("Tilgung %").performTextReplacement("2,5")
        ui.activityRule.scenario.recreate(); waitFor("loan_editor")
        field("Restschuld €*").assertTextContains("175.000,50"); assertEquals(main, stored())
        back(); waitFor("loan_card_701"); assertEquals(main, stored())
        click("loan_card_701"); field("Restschuld €*").performTextReplacement("175.000,50"); click("save_loan_button")
        ui.waitUntilAndroidState(15_000) { stored().restschuld == 175_000.5 }
        assertEquals(main.copy(restschuld = 175_000.5), stored())
        back(); ui.onNode(hasText("Finanzierung") and hasClickAction()).assertExists()
    }

    @Test fun contractDataAndSpecialRepaymentAreStoredAndShownAsNextStep() {
        val year = java.time.LocalDate.now().year
        seed(); openLoans(); click("loan_card_701"); waitFor("loan_editor")
        ui.onNodeWithTag("loan_number").performScrollTo().performTextReplacement("D-4711"); ui.onNodeWithTag("loan_account").performScrollTo().performTextReplacement("Mietkonto")
        ui.onNodeWithTag("loan_due_day").performScrollTo().performTextReplacement("32")
        field("Erlaubt pro Jahr €").performTextReplacement("10.000"); field("$year geleistet €").performTextReplacement("4.500"); field("Geplanter Betrag €").performTextReplacement("2.000")
        ui.onNodeWithTag("loan_special_left").performScrollTo().assert(hasAnyDescendant(hasText("$year noch ${unitMoney(5_500.0)} Sondertilgung möglich"))); capture("handy-sondertilgung")
        click("save_loan_button"); assertEquals("Tag 32 darf nichts speichern", main, stored())
        ui.onNodeWithTag("loan_due_day").performScrollTo().performTextReplacement("30")
        ui.activityRule.scenario.recreate(); waitFor("loan_editor"); click("save_loan_button")
        ui.waitUntilAndroidState(15_000) { stored() != main }
        val expected = main.copy(darlehensnummer = "D-4711", abbuchungskonto = "Mietkonto", faelligkeitstag = 30, sondertilgungProJahr = 10_000.0,
            sondertilgungGeleistet = 4_500.0, sondertilgungJahr = year, sondertilgungGeplant = 2_000.0)
        assertEquals(expected, stored())
        waitFor("loan_next_step"); ui.onNodeWithTag("loan_next_step").performScrollTo().assert(hasAnyDescendant(hasText("Noch ${unitMoney(5_500.0)} möglich · geplant ${unitMoney(2_000.0)}")))
        capture("handy-als-naechstes")
        click("loan_card_701"); click("save_loan_button"); waitFor("loan_card_701"); assertEquals("Öffnen und Speichern ändert keinen Wert", expected, stored())
    }

    @Test fun deletingNeedsConfirmationAndNewLoanBelongsToTheProperty() {
        seed(); openLoans(); click("loan_card_701"); click("loan_delete")
        ui.onNode(hasText("Abbrechen") and hasAnyAncestor(isDialog())).performClick(); ui.waitForIdle(); assertEquals(main, stored())
        back(); waitFor("loan_card_702"); click("loan_card_702"); click("loan_delete")
        ui.onNode(hasText("Löschen") and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntilAndroidState(15_000) { runBlocking { db.loanDao().getAllLoans() }.none { it.id == 702 } }
        click("add_loan_button"); waitFor("loan_editor"); ui.onNodeWithTag("loan_delete").assertDoesNotExist()
        field("Bezeichnung*").performTextReplacement("Neu"); field("Darlehenssumme €*").performTextReplacement("50.000"); field("Restschuld €*").performTextReplacement("50.000")
        field("Sollzins %*").performTextReplacement("3"); click("save_loan_button")
        ui.waitUntilAndroidState(15_000) { runBlocking { db.loanDao().getAllLoans() }.any { it.bezeichnung == "Neu" && it.propertyId == "haus-a" } }
        assertTrue(runBlocking { db.loanDao().getAllLoans() }.any { it.id == 703 })
    }

    @Test fun afaShowsBasisRateAndYearlyAmount() {
        seed(); openAfa(); capture("handy-afa")
        click("afa_property_haus-a"); capture("handy-afa-objekt")
        ui.onNodeWithTag("afa_formula").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("AfA Berechnung").performScrollTo().performClick(); ui.waitForIdle(); capture("handy-afa-berechnung")
        back(); waitFor("afa_property_haus-a"); back(); assertEquals(AppScreen.MORE, vm.currentScreen.value)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        seed(); openLoans(); capture("tablet-darlehen")
        assertTrue(bounds("loan_card_701").left >= bounds("loan_management_card").right)
        click("loan_card_701"); waitFor("loan_editor"); capture("tablet-bearbeiten")
        assertTrue(bounds("save_loan_button").left >= bounds("loan_name").right)
        back(); openAfa(); click("afa_property_haus-a"); capture("tablet-afa")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStaysReadable() {
        seed(); val model = vm
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) { LoansScreen(model, "haus-a") {} }
        } } }
        waitFor("loan_card_701"); capture("klein-dunkel-200-darlehen")
        ui.onNodeWithTag("loan_card_701").performScrollTo(); assertTrue(bounds("loan_card_701").right <= 320.dp); capture("klein-dunkel-200-karte")
        click("loan_card_701"); waitFor("loan_editor"); capture("klein-dunkel-200-bearbeiten")
        assertTrue(bounds("save_loan_button").right <= 320.dp)
    }
}
