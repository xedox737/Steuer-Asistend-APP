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
import androidx.activity.compose.setContent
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

/** „Beleg erfassen“, „Buchungsdetails“ und „Buchung aufteilen“ in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class CaptureAndPaymentComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))

    private val payment = BankTransaction("zahlung", "konto", "2026-11-03", amount = 600.0, counterparty = "Mieter Test",
        purpose = "Miete November", propertyId = "haus-a")

    private fun seed(screen: AppScreen, count: Int = 1) {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A"), listOf(WohneinheitStatus("WE01", "WE01", "Vermietet", "Mieter Test", 500.0, 60.0, "2020-01-01", "we-1"))) }
        runBlocking {
            db.bankDao().upsertAccount(BankAccount("konto", "Geschäftskonto", iban = "DE12345678901234567890"))
            db.bankDao().insertTransactions(listOf(payment))
        }
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.size == count && vm.properties.value.any { it.propertyId == "haus-a" } }
        ui.runOnIdle { vm.setScreen(screen) }; ui.waitForIdle()
    }
    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
    }
    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(400); ui.waitForIdle()
        onView(isRoot()).captureRoboImage("build/reports/capture/$name.png")
    }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun type(tag: String, text: String) { ui.onNodeWithTag(tag).performScrollTo().performTextReplacement(text); ui.waitForIdle() }
    /** Die Knöpfe erscheinen erst, wenn die Vorschläge darüber feststehen. */
    private fun waitForDetail() { waitFor("bank_transaction_detail"); waitFor("bank_detail_check") }
    private fun openPayment() {
        waitFor("bank_transaction_list")
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Mieter Test").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Mieter Test").performClick(); waitForDetail()
    }
    /** Unter Robolectric kommt ein Dialog mit Eingabefeld nur mit fester Fenstergröße zur Ruhe (wie in RentOverviewComposeTest). */
    private fun settleDialog() {
        // Der Dialog erscheint je nach Rechnerlast erst nach mehreren Bildern.
        var frames = 0
        do ui.mainClock.advanceTimeByFrame()
        while (ui.runOnUiThread { org.robolectric.shadows.ShadowDialog.getLatestDialog() } == null && ++frames < 120)
        ui.runOnUiThread {
            val density = ui.activity.resources.displayMetrics.density
            org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.setLayout((360 * density).toInt(), (700 * density).toInt())
        }
        ui.waitForIdle()
    }
    private fun stored() = runBlocking { db.receiptDao().getAllReceiptsList() }

    @Test fun manualCaptureSurvivesRotationAndSavesEveryField() {
        seed(AppScreen.ADD_RECEIPT); capture("handy-erfassen")
        ui.onNodeWithTag("scan_camera_button").performScrollTo().assertIsEnabled()
        ui.onNodeWithTag("scan_upload_button").performScrollTo().assertIsEnabled()
        ui.onNodeWithTag("edit_betrag").assertDoesNotExist()
        ui.onNodeWithTag("scan_manual_button").performScrollTo().performClick(); waitFor("edit_aussteller"); capture("handy-formular")
        type("edit_aussteller", "Dachdecker Test"); type("edit_betrag", "abc"); type("edit_datum", "18.11.2026")
        ui.onNodeWithTag("save_extracted_receipt_button").performScrollTo().performClick()
        waitFor("scan_form_error"); assertTrue(stored().isEmpty())
        type("edit_betrag", "1.245,50"); type("edit_beschreibung", "Dach")
        ui.activityRule.scenario.recreate(); waitFor("edit_aussteller")
        ui.onNodeWithTag("edit_aussteller").assertTextContains("Dachdecker Test")
        ui.onNodeWithTag("edit_betrag").assertTextContains("1.245,50")
        ui.onNodeWithTag("save_extracted_receipt_button").performScrollTo().assertIsEnabled().performClick()
        ui.waitUntilAndroidState(15_000) { vm.currentScreen.value == AppScreen.RECEIPTS_LIST }
        with(stored().single()) {
            assertEquals("Dachdecker Test", aussteller); assertEquals(1245.5, bruttobetrag, 0.0); assertEquals("2026-11-18", datum)
            assertEquals("Dach", beschreibung); assertEquals("haus-a", propertyId); assertEquals("4830", kontoNr)
        }
        ui.runOnIdle { vm.setScreen(AppScreen.ADD_RECEIPT) }; waitFor("scan_manual_button")
        ui.onNodeWithTag("scan_manual_button").performScrollTo().performClick(); waitFor("edit_aussteller")
        ui.onNodeWithTag("edit_aussteller").assert(hasText("Dachdecker Test").not())
    }

    @Test fun backGoesOneStepAndDiscardClearsTheDraft() {
        seed(AppScreen.ADD_RECEIPT)
        ui.onNodeWithTag("scan_manual_button").performScrollTo().performClick(); waitFor("edit_aussteller")
        type("edit_aussteller", "Entwurf"); back(); waitFor("scan_manual_button")
        ui.onNodeWithTag("scan_manual_button").performScrollTo().performClick(); waitFor("edit_aussteller")
        ui.onNodeWithTag("edit_aussteller").assertTextContains("Entwurf")
        ui.onNodeWithTag("scan_discard_button").performScrollTo().performClick(); ui.waitForIdle()
        assertEquals(AppScreen.DASHBOARD, vm.currentScreen.value); assertTrue(stored().isEmpty())
    }

    @Test fun paymentIsSplitIntoTwoPartsAndCheckedBeforeSaving() {
        seed(AppScreen.BANK); openPayment(); capture("handy-buchung")
        ui.onNodeWithText("Geschäftskonto · DE12 •••• •••• 7890").assertExists()
        ui.onNodeWithTag("bank_detail_split").performScrollTo().performClick(); waitFor("bank_split")
        ui.onNodeWithTag("bank_split_save").performScrollTo().assertIsNotEnabled()
        type("bank_split_amount_0", "500,00")
        ui.onNodeWithTag("bank_split_unit_0").performScrollTo().assertTextContains("Bitte wählen").performClick(); ui.onNode(hasText("WE01") and hasAnyAncestor(hasTestTag("bank_split_unit_0_choices"))).performScrollTo().performClick()
        ui.onNodeWithTag("bank_split_add").performScrollTo().performClick(); ui.waitForIdle()
        type("bank_split_amount_1", "200,00")
        ui.onNodeWithTag("bank_split_save").performScrollTo().assertIsNotEnabled()
        type("bank_split_amount_1", "100,00")
        ui.onNodeWithTag("bank_split_category_1").performScrollTo().assertTextContains("Miete").performClick(); ui.waitForIdle(); capture("handy-aufteilen-kategorie"); ui.onNode(hasText("Nebenkostenvorauszahlung") and hasAnyAncestor(hasTestTag("bank_split_category_1_choices"))).performScrollTo().performClick()
        ui.onNodeWithTag("bank_split_unit_1").performScrollTo().assertTextContains("Bitte wählen").performClick(); ui.onNode(hasText("WE01") and hasAnyAncestor(hasTestTag("bank_split_unit_1_choices"))).performScrollTo().performClick()
        ui.activityRule.scenario.recreate(); waitFor("bank_split")
        ui.onNodeWithTag("bank_split_amount_1").performScrollTo().assertTextContains("100,00")
        ui.onNodeWithTag("bank_split_summary").performScrollTo(); capture("handy-aufteilen")
        ui.onNodeWithTag("bank_split_save").performScrollTo().assertIsEnabled().performClick()
        assertTrue(runBlocking { db.bankRentAssignmentDao().getForTransaction("zahlung") }.isEmpty())
        ui.onNodeWithText("Aufteilung bestätigen").performClick(); waitForDetail()
        val parts = runBlocking { db.bankRentAssignmentDao().getForTransaction("zahlung") }.associate { it.paymentType to it.allocatedAmount }
        assertEquals(mapOf(BankSplitPaymentType.RENT to 500.0, BankSplitPaymentType.UTILITIES_PREPAYMENT to 100.0), parts)
        with(runBlocking { db.bankDao().getTransaction("zahlung") }!!) {
            assertEquals(BankReconciliationStatus.MATCHED, reconciliationStatus); assertEquals(600.0, amount, 0.0)
        }
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Bestehende Aufteilung").fetchSemanticsNodes().isNotEmpty() }
        capture("handy-buchung-zugeordnet")
        ui.onNodeWithTag("bank_detail_check").performScrollTo().performClick()
        ui.onNodeWithText("Die Zahlung ist vollständig zugeordnet.").assertIsDisplayed()
        ui.onNodeWithText("Als erledigt markieren").performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.single().reviewState == BankReviewState.DONE }
        back(); waitFor("bank_transaction_list")
    }

    @Test fun paymentIsConfirmedAsRentAndReleasedAgain() {
        seed(AppScreen.BANK); openPayment(); waitFor("bank_rent")
        ui.onNodeWithTag("bank_rent").performScrollTo(); capture("handy-mietvorschlag")
        ui.onNodeWithTag("bank_rent_confirm").performScrollTo().performClick(); waitFor("bank_message")
        ui.onNodeWithText("Als Mietzahlung bestätigt.").assertIsDisplayed()
        ui.waitUntilAndroidState(15_000) { vm.bankRentAssignments.value.size == 1 && vm.bankTransactions.value.single().reconciliationStatus == BankReconciliationStatus.MATCHED }
        with(vm.bankRentAssignments.value.single()) { assertEquals(listOf("haus-a", "we-1", "2026-11", 600.0), listOf(propertyId, unitId, rentMonth, allocatedAmount)) }
        ui.waitForIdle(); ui.onNodeWithTag("bank_rent").assertDoesNotExist(); ui.onNodeWithTag("bank_detail_rent").assertDoesNotExist()
        ui.onNodeWithContentDescription("Hinweis schließen").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Zuordnung lösen").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankMessage.value.message == "Zuordnung gelöst." }
        ui.waitUntilAndroidState(15_000) { vm.bankRentAssignments.value.isEmpty() && vm.bankTransactions.value.single().reconciliationStatus == BankReconciliationStatus.OPEN }
    }

    @Test fun rentCanBeAssignedToAnotherMonthButNeverForMoreThanThePayment() {
        seed(AppScreen.BANK); openPayment()
        ui.onNodeWithTag("bank_detail_rent").performScrollTo().performClick(); settleDialog(); waitFor("bank_rent_assign")
        if (ui.onAllNodes(hasTestTag("bank_rent_unit") and hasText("WE01")).fetchSemanticsNodes().isEmpty()) {
            ui.onNodeWithTag("bank_rent_unit").performScrollTo().assertTextContains("Bitte wählen").performClick(); ui.onNode(hasText("WE01") and hasAnyAncestor(hasTestTag("bank_rent_unit_choices"))).performScrollTo().performClick()
        }
        ui.onNodeWithTag("units_month").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Oktober 2026").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Miete im Monat").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("bank_rent_amount").performScrollTo().performTextReplacement("601,00"); ui.waitForIdle()
        ui.onNodeWithText("Zuordnen").assertIsNotEnabled()
        ui.onNodeWithTag("bank_rent_amount").performTextReplacement("250,00"); ui.waitForIdle()
        ui.onNodeWithText("Zuordnen").assertIsEnabled().performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankRentAssignments.value.size == 1 }
        with(vm.bankRentAssignments.value.single()) { assertEquals(listOf("we-1", "2026-10", 250.0, "MANUAL"), listOf(unitId, rentMonth, allocatedAmount, source)) }
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.single().reconciliationStatus == BankReconciliationStatus.PARTIAL }
    }

    @Test fun loanPaymentIsConfirmedInTheDetailsAndCountsAsAssigned() {
        runBlocking {
            db.loanDao().upsertLoan(Loan(id = 3, bezeichnung = "Hauskredit", bank = "Musterbank", restschuld = 100_000.0, sollzinsProzent = 3.0, monatlicheRate = 900.0, propertyId = "haus-a"))
            db.bankDao().insertTransactions(listOf(BankTransaction("rate", "konto", "2026-11-30", amount = -900.0, counterparty = "Musterbank Rate", purpose = "Darlehen Hauskredit", propertyId = "haus-a")))
        }
        seed(AppScreen.BANK, count = 2); waitFor("bank_row_rate"); ui.onNodeWithTag("bank_row_rate").performClick(); waitFor("bank_loan")
        ui.onNodeWithTag("bank_loan").performScrollTo(); capture("handy-darlehen")
        ui.onNodeWithTag("bank_loan_confirm").performScrollTo().performClick(); waitFor("bank_loan_assigned")
        ui.onNodeWithTag("bank_loan").assertDoesNotExist(); ui.onNodeWithTag("bank_loan_assigned").performScrollTo(); capture("handy-darlehen-zugeordnet")
        assertEquals(listOf(3 to 900.0), vm.bankLoanAssignments.value.map { it.loanId to it.allocatedAmount })
        // Der Hinweis liegt kurz über dem Seitenende und lässt sich schließen.
        ui.onNodeWithContentDescription("Hinweis schließen").performClick(); ui.waitForIdle(); ui.onNodeWithTag("bank_message").assertDoesNotExist()
        ui.onNodeWithTag("bank_detail_check").performScrollTo().performClick()
        settleDialog(); ui.onNodeWithText("Die Zahlung ist vollständig zugeordnet.").assertIsDisplayed(); ui.onNodeWithText("Schließen").performClick()
        ui.onNodeWithText("Darlehenszuordnung lösen").performScrollTo().performClick(); waitFor("bank_loan")
        assertTrue(vm.bankLoanAssignments.value.isEmpty())
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun messageNeverCoversTheLastButtons() {
        seed(AppScreen.BANK); openPayment()
        ui.onNodeWithText("Buchung ignorieren").performScrollTo().performClick(); waitFor("bank_message")
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Privat aufheben").fetchSemanticsNodes().isNotEmpty() }
        // Der Hinweis steht noch, während der nächste Knopf gedrückt wird; die Seite endet darüber, also liegt nie etwas darunter.
        ui.onNodeWithText("Privat aufheben").performScrollTo(); ui.onNodeWithTag("bank_message").assertIsDisplayed()
        val message = ui.onNodeWithTag("bank_message").getUnclippedBoundsInRoot(); val page = ui.onNodeWithTag("bank_transaction_detail").getUnclippedBoundsInRoot()
        assertTrue("Seite bis ${page.bottom}, Hinweis ab ${message.top}", page.bottom <= message.top)
        ui.onNodeWithText("Privat aufheben").performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.single().classification == BankTransactionClassification.NORMAL }
    }

    @Test fun refusedChangeOfALinkedAmountIsShownAndChangesNothing() {
        runBlocking { db.receiptDao().insertReceipt(Receipt(id = 9, aussteller = "Mietbeleg", datum = "2026-11-03", uhrzeit = "", bruttobetrag = 600.0,
            hauptkategorie = "Miete, Nebenkosten & Kaution", unterkategorie = "Warmmiete", kontoNr = "8100", beschreibung = "Miete", internalId = "beleg-9", propertyId = "haus-a")) }
        seed(AppScreen.BANK); ui.waitUntilAndroidState(15_000) { vm.receipts.value.any { it.id == 9 } }
        ui.runOnIdle { vm.confirmBankReceiptLink("zahlung", 9) }
        ui.waitUntilAndroidState(15_000) { vm.bankReceiptLinks.value.size == 1 }; openPayment()
        fun change(amount: String) {
            ui.onNodeWithText("Teilbetrag ändern").performScrollTo().performClick(); settleDialog(); waitFor("bank_link_amount")
            ui.onNodeWithTag("bank_link_amount").performTextReplacement(amount); ui.waitForIdle(); ui.onNodeWithText("Übernehmen").performClick()
        }
        change("700,00"); ui.waitUntilAndroidState(15_000) { vm.bankMessage.value.message.let { it.isNotBlank() && it != "Buchung und Beleg sind verbunden." } }
        waitFor("bank_message"); ui.onNodeWithText("Der Betrag ist höher als der noch offene Teil der Zahlung.").assertIsDisplayed(); capture("handy-abgelehnt")
        assertEquals(600.0, vm.bankReceiptLinks.value.single().allocatedAmount, 0.0)
        change("400,00"); ui.waitUntilAndroidState(15_000) { vm.bankReceiptLinks.value.single().allocatedAmount == 400.0 }
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.single().reconciliationStatus == BankReconciliationStatus.PARTIAL }
    }

    @Test fun lateSuggestionsNeverPushTheButtonsAway() {
        seed(AppScreen.BANK)
        repeat(5) { round ->
            waitFor("bank_transaction_list"); ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Mieter Test").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("Mieter Test").performClick()
            // Nicht auf Ruhe warten: Geprüft wird der erste Augenblick, in dem der Knopf da ist.
            ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("bank_detail_create_receipt").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithTag("bank_rent").assertExists(); val first = ui.onNodeWithTag("bank_detail_create_receipt").getUnclippedBoundsInRoot()
            Thread.sleep(300); ui.waitForIdle(); ui.onNodeWithTag("bank_detail_searching").assertDoesNotExist()
            assertEquals("Runde $round", first, ui.onNodeWithTag("bank_detail_create_receipt").getUnclippedBoundsInRoot()); back()
        }
    }

    @Test fun buttonsAppearEvenIfSuggestionsNeverArrive() {
        seed(AppScreen.DASHBOARD)
        ui.mainClock.autoAdvance = false
        ui.runOnUiThread { ui.activity.setContent { com.example.ui.theme.MyApplicationTheme {
            BankTransactionDetailsScreen(vm, payment, null, null, null, null, null, null, emptyList(), emptyList(), emptyMap(), null, suggestionsReady = false, {}, {}, {}, {}) } } }
        var frames = 0
        while (ui.onAllNodesWithTag("bank_detail_searching").fetchSemanticsNodes().isEmpty() && frames++ < 60) { ui.mainClock.advanceTimeByFrame(); ui.waitForIdle() }
        ui.mainClock.advanceTimeBy(1_000); ui.onNodeWithTag("bank_detail_searching").assertExists(); ui.onNodeWithTag("bank_detail_check").assertDoesNotExist(); ui.onNodeWithText("Mieter Test").assertExists()
        ui.mainClock.advanceTimeBy(3_000); ui.onNodeWithTag("bank_detail_check").assertExists(); ui.onNodeWithTag("bank_detail_searching").assertDoesNotExist()
    }

    @Test fun createReceiptFromPaymentReturnsToPayment() {
        seed(AppScreen.BANK); openPayment()
        ui.onNodeWithTag("bank_detail_create_receipt").performScrollTo().performClick(); waitFor("edit_aussteller")
        ui.waitUntilAndroidState(15_000) { ui.onAllNodes(hasTestTag("edit_aussteller") and hasText("Mieter Test")).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("edit_betrag").assertTextContains("600,00")
        back(); waitForDetail(); assertTrue(stored().isEmpty())
        ui.onNodeWithTag("bank_detail_category").performScrollTo().performClick()
        ui.onNodeWithText("Als Umbuchung markieren").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { vm.bankTransactions.value.single().classification == BankTransactionClassification.TRANSFER }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        seed(AppScreen.ADD_RECEIPT); capture("tablet-erfassen")
        fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(bounds("scan_camera_button").left >= bounds("scan_preview").right)
        ui.onNodeWithTag("scan_manual_button").performClick(); waitFor("edit_aussteller"); capture("tablet-formular")
        assertTrue(bounds("edit_aussteller").left >= bounds("capture_property").right)
        ui.runOnIdle { vm.setScreen(AppScreen.BANK) }; openPayment(); capture("tablet-buchung")
        ui.onNodeWithTag("bank_detail_split").performScrollTo().performClick(); waitFor("bank_split"); capture("tablet-aufteilen")
        assertTrue(bounds("bank_split_save").left >= bounds("bank_split_part_0").right)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largeFontInDarkModeStaysReadable() {
        seed(AppScreen.ADD_RECEIPT)
        val model = vm
        var split by mutableStateOf(false)
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                if (split) BankTransactionSplitPage(model, payment) {} else AddReceiptScreen(model)
            }
        } } }
        ui.waitForIdle(); capture("klein-dunkel-200-erfassen")
        assertTrue(ui.onNodeWithTag("scan_manual_button").performScrollTo().getUnclippedBoundsInRoot().right <= 320.dp); capture("klein-dunkel-200-knoepfe")
        ui.runOnIdle { split = true }; waitFor("bank_split"); capture("klein-dunkel-200-aufteilen")
        ui.onNodeWithTag("bank_split_save").performScrollTo().assertIsDisplayed()
    }
}
