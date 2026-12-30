package com.example.ui

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.*
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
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

/** Steuerübersicht, Jahresassistent, Vorschau, DATEV-Export und Exporthistorie nach Vorlage in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class TaxAndDatevComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val year = LocalDate.now().year

    private fun receipt(id: Int, issuer: String, amount: Double, main: String, sub: String, unit: String, approved: Boolean = true) = Receipt(
        id = id, internalId = "beleg-$id", aussteller = issuer, datum = "$year-01-15", uhrzeit = "", bruttobetrag = amount, hauptkategorie = main,
        unterkategorie = sub, kontoNr = "", beschreibung = "Test", propertyId = "haus-a", wohneinheit = unit,
        freigabestatus = if (approved) "FREIGEGEBEN" else "OFFEN",
        allocationsJson = if (!approved) "" else com.example.data.AccountingApprovalJson.encodeAllocations(
            listOf(com.example.data.PersistedAllocation("z-$id", sub, 100.0, Math.round(amount * 100)))),
        bookingProposalsJson = if (!approved) "" else com.example.data.AccountingApprovalJson.encodeBookingProposals(
            listOf(com.example.data.PersistedBookingProposal("z-$id", "4800", "1200", Math.round(amount * 100), ""))))

    private fun seed() {
        ui.runOnIdle { vm.createProperty(PropertyMetadata(id = 72, propertyId = "haus-b", name = "Haus B"), emptyList()) }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.any { it.propertyId == "haus-b" } }
        ui.runOnIdle {
            vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", gesamtKaufpreis = 300_000.0, gebaeudewert = 240_000.0,
                grundUndBodenWert = 60_000.0, notariellesKaufdatum = "2020-01-01", uebergangNutzenLasten = "2020-01-01"),
                listOf(WohneinheitStatus("WE01", "WE01", "Vermietet", "Mieter Test", 500.0, 60.0, "2020-01-01", "we-1"),
                    WohneinheitStatus("WE02", "WE02", "Leer", "", 0.0, 40.0, "", "we-2")))
        }
        ui.waitUntilAndroidState(15_000) { vm.properties.value.count { it.propertyId in listOf("haus-a", "haus-b") } == 2 }
        ui.runOnIdle { vm.selectProperty("haus-a") }
        runBlocking {
            db.receiptDao().insertReceipt(receipt(911, "Mieter Test", 500.0, "Miete, Nebenkosten & Kaution", "Mieteinnahmen", "WE01"))
            db.receiptDao().insertReceipt(receipt(912, "Handwerk Meyer", 238.0, "Renovierungs- / Reparaturkosten & Investitionen", "Reparatur", "WE01"))
            db.receiptDao().insertReceipt(receipt(913, "Stadtwerke", 80.0, "Allgemeine Betriebskosten & Verwaltung", "Strom", "WE01", approved = false))
        }
        ui.waitUntilAndroidState(15_000) { vm.receipts.value.size == 3 && vm.propertyMetadata.value?.propertyId == "haus-a" }
    }
    private fun run(index: Int, status: String = "SUCCESS") = ExportAuditRun("LAUF-$index", timestamp = java.time.Instant.parse("$year-0$index-06T12:00:00Z").toEpochMilli(),
        status = status, kanzleiprofilNameVersion = "Testkanzlei v1", propertyName = "Haus A", periodStart = "$year-01-01", periodEnd = "$year-12-31",
        zipFileName = if (index % 2 == 0) "EXTF-$index.csv" else "DATEV-$index.zip", bookingCount = index, totalAmount = index * 100.0, zipSha256 = "a".repeat(64))

    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }; ui.waitForIdle()
    }
    private fun open(screen: AppScreen, tag: String) { ui.runOnIdle { vm.setScreen(screen) }; waitFor(tag) }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(400); ui.waitForIdle(); onView(isRoot()).captureRoboImage("build/reports/tax/$name.png") }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun click(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun scrollList(tag: String, target: String) { ui.onNodeWithTag(tag).performScrollToNode(hasTestTag(target)); ui.waitForIdle() }
    private fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test fun overviewLeadsToAssistantPreviewAndReceiptAndBack() {
        seed(); open(AppScreen.TAX_CALCULATOR, "tax_overview"); capture("handy-uebersicht")
        ui.onNodeWithTag("tax_property").assert(hasText("2 Einheiten · 1 vermietet, 1 leer", substring = true))
        click("tax_preview"); waitFor("anlage_v_preview"); capture("handy-vorschau"); back()
        click("tax_work"); waitFor("anlage_v_annual_assistant"); capture("handy-assistent")
        val list = "anlage_v_annual_assistant"
        listOf("annual_result", "annual_tax_review_status", "annual_issues", "annual_rent_check", "annual_closing_check",
            "annual_tax_year_comparison", "annual_manual_approval", "tax_hint").forEach { scrollList(list, it); ui.onNodeWithTag(it).assertExists(); if (it == "annual_issues" || it == "annual_closing_check" || it == "tax_hint") capture("handy-assistent-$it") }
        ui.onNodeWithTag(list).performScrollToNode(hasText("Mieten & umlagefähige Nebenkosten"))
        ui.onNodeWithText("Mieten & umlagefähige Nebenkosten").performClick(); waitFor("tax_receipt_911"); capture("handy-belege")
        ui.onNodeWithTag("tax_receipt_911").performClick(); ui.waitForIdle()
        assertEquals(AppScreen.RECEIPT_DETAIL, vm.currentScreen.value); back(); assertEquals(AppScreen.TAX_CALCULATOR, vm.currentScreen.value)
        waitFor(list); back(); waitFor("tax_overview"); back(); assertNotEquals(AppScreen.TAX_CALCULATOR, vm.currentScreen.value)
    }

    @Test fun assignedBankRentCountsOnceInOverviewPreviewAndExport() {
        seed()
        runBlocking {
            db.receiptDao().insertReceipt(db.receiptDao().getReceiptById(911)!!.copy(unitId = "we-1", pruefstatus = "GEPRUEFT", exportStatus = "EXPORTBEREIT"))
            db.bankDao().upsertAccount(com.example.data.BankAccount("konto", "Testkonto"))
            db.bankDao().insertTransactions(listOf("$year-01-15", "$year-02-02").mapIndexed { index, date -> com.example.data.BankTransaction(
                transactionId = "t$index", accountId = "konto", bookingDate = date, amount = 500.0, counterparty = "Mieter Test", purpose = "Miete",
                reconciliationStatus = com.example.data.BankReconciliationStatus.MATCHED) })
            db.bankDao().upsertLink(com.example.data.BankReceiptLink(linkId = "l", transactionId = "t0", receiptId = 911, receiptInternalId = "beleg-911", allocatedAmount = 500.0))
            listOf("01", "02").forEachIndexed { index, month -> db.bankRentAssignmentDao().upsert(com.example.data.BankRentAssignment(assignmentId = "a$index",
                transactionId = "t$index", propertyId = "haus-a", unitId = "we-1", rentMonth = "$year-$month", tenantReference = "m", allocatedAmount = 500.0,
                paymentType = com.example.data.BankSplitPaymentType.RENT, createdAt = "", updatedAt = "")) }
        }
        ui.waitUntilAndroidState(15_000) { vm.bankRentAssignments.value.size == 2 && vm.bankTransactions.value.size == 2 && vm.bankReceiptLinks.value.size == 1 }
        open(AppScreen.TAX_CALCULATOR, "tax_overview"); click("tax_work"); val list = "anlage_v_annual_assistant"; waitFor(list)
        ui.onNodeWithTag("annual_result").assert(hasAnyDescendant(hasText("Einnahmen ${unitMoney(1000.0)}", substring = true)))
        ui.onNodeWithTag(list).performScrollToNode(hasText("Mieten & umlagefähige Nebenkosten"))
        ui.onNodeWithText("Mieten & umlagefähige Nebenkosten").performClick(); waitFor("tax_payment_a1"); capture("handy-bankmieten")
        ui.onNodeWithTag("tax_payment_a0").assertExists(); ui.onNodeWithText("Schließen").performClick()
        scrollList(list, "annual_manual_approval"); ui.onNodeWithTag("annual_approve").performScrollTo().performClick(); ui.waitForIdle()
        val export = vm.buildAdvisorAnnualSummaryForExport(ui.activity, year)
        assertEquals(1000.0, export.totalIncome, 0.001); assertTrue("Freigabe gilt auch für das Steuerberaterpaket", export.manualApprovalCurrent)
        back(); click("tax_preview"); waitFor("anlage_v_preview")
        ui.onNodeWithText("2 zugeordnete Bankzahlung(en)", substring = true).assertExists(); capture("handy-vorschau-bank")
    }

    @Test fun approvalIsStoredPerPropertyAndExpiresWithChangedData() {
        seed(); open(AppScreen.TAX_CALCULATOR, "tax_overview"); click("tax_work"); waitFor("anlage_v_annual_assistant")
        val list = "anlage_v_annual_assistant"
        scrollList(list, "annual_manual_approval"); ui.onNodeWithTag("annual_approve").performScrollTo().assertIsEnabled().performClick(); ui.waitForIdle()
        val prefs = PersistentPreferenceInventory.open(ui.activity, ANNUAL_APPROVAL_PREFS)
        assertTrue(prefs.getString("fingerprint_haus-a_$year", "").orEmpty().isNotBlank())
        ui.onNodeWithText("Manuell geprüft: Freigabe aktuell").assertExists(); ui.onNodeWithTag("annual_revoke").assertExists(); capture("handy-freigabe")
        runBlocking { db.receiptDao().insertReceipt(receipt(914, "Versicherung", 90.0, "Finanzierung, Kredite & Versicherungen", "Gebäudeversicherung", "WE01")) }
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Freigabe veraltet: Jahresdaten wurden geändert").fetchSemanticsNodes().isNotEmpty() }
        back(); click("tax_property"); ui.onNode(hasText("Haus B") and hasAnyAncestor(hasTestTag("tax_property_choices"))).performClick()
        ui.waitUntilAndroidState(15_000) { vm.propertyMetadata.value?.propertyId == "haus-b" }
        ui.onNodeWithText("Freigabe veraltet: Jahresdaten wurden geändert").assertDoesNotExist()
        assertTrue(prefs.getString("fingerprint_haus-a_$year", "").orEmpty().isNotBlank())
    }

    @Test fun datevStartShowsScopeAndKeepsOfficeDataWhenTheChartChanges() {
        seed()
        val office = DatevProfile.createDefaultSkr03().copy(beraterNummer = "1234567", mandantenNummer = "10001", mandantenName = "Muster", sachkontenLaenge = 5)
        ui.runOnIdle { vm.updateActiveDatevProfile(office) }
        open(AppScreen.DATEV_EXPORT, "datev_step"); capture("handy-datev")
        click("datev_scope"); capture("handy-datev-auswahl")
        ui.onNode(hasText("Ausgaben") and hasClickAction()).performScrollTo().performClick(); ui.waitForIdle(); assertEquals("AUSGABEN", vm.wizardCategoryTypeFilter.value)
        ui.onNodeWithText("SKR 04").performScrollTo().performClick(); ui.waitForIdle()
        val changed = vm.activeDatevProfile.value
        assertEquals(DatevProfile.createDefaultSkr04().keepingOffice(office).copy(lastModified = changed.lastModified), changed)
        assertEquals(listOf("SKR04", "1234567", "10001", "Muster", "5"),
            listOf(changed.kontenrahmen, changed.beraterNummer, changed.mandantenNummer, changed.mandantenName, changed.sachkontenLaenge.toString()))
        click("datev_accounts"); ui.onNodeWithText(changed.defaultEinnahmenKonto).assertExists()
        click("datev_profile"); assertEquals(2, vm.wizardStep.value); capture("handy-datev-profil")
        ui.onNodeWithTag("datev_client").performScrollTo().performTextReplacement("20002"); ui.waitForIdle(); assertEquals("20002", vm.activeDatevProfile.value.mandantenNummer)
        back(); assertEquals(1, vm.wizardStep.value)
        click("datev_precheck"); assertEquals(3, vm.wizardStep.value); capture("handy-datev-pruefung")
        ui.onNodeWithTag("datev_next").performClick(); ui.waitForIdle(); assertEquals(4, vm.wizardStep.value); capture("handy-datev-vorschau")
        ui.onNodeWithTag("datev_next").performClick(); ui.waitForIdle(); capture("handy-datev-paket")
        ui.onNodeWithText("Reiner EXTF Buchungsstapel (.csv)").performScrollTo().performClick(); ui.waitForIdle(); assertEquals("EXTF_CSV", vm.wizardTargetFormat.value)
        ui.onNodeWithText("Buchungsstapel jetzt erzeugen").assertExists()
        repeat(3) { back() }; assertEquals(1, vm.wizardStep.value); back(); assertNotEquals(AppScreen.DATEV_EXPORT, vm.currentScreen.value)
    }

    @Test fun openBookingLeadsToItsReceiptAndBackToTheExport() {
        seed(); open(AppScreen.DATEV_EXPORT, "datev_step"); click("datev_open")
        ui.onNode(hasText("Stadtwerke") and hasClickAction()).performScrollTo().performClick(); ui.waitForIdle()
        assertEquals(AppScreen.RECEIPT_DETAIL, vm.currentScreen.value); back(); assertEquals(AppScreen.DATEV_EXPORT, vm.currentScreen.value)
    }

    @Test fun historyShowsDetailsInTheTappedRun() {
        seed(); runBlocking { listOf(run(1), run(2), run(3, "FAILED")).forEach { db.exportAuditDao().insertRun(it) } }
        open(AppScreen.DATEV_EXPORT, "datev_step"); ui.waitUntilAndroidState(15_000) { vm.allAuditRuns.value.size == 3 }
        waitFor("datev_audit_open"); click("datev_audit_open"); capture("handy-historie")
        ui.onNodeWithText("Export-ID").assertDoesNotExist()
        ui.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("datev_audit_LAUF-2"))).performClick(); ui.waitForIdle()
        ui.onNodeWithText("LAUF-2").assertExists(); ui.onNodeWithText("EXTF-2.csv").assertExists(); capture("handy-historie-details")
        back(); ui.onNodeWithTag("datev_precheck").assertExists(); back(); assertNotEquals(AppScreen.DATEV_EXPORT, vm.currentScreen.value)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        seed(); runBlocking { listOf(run(1), run(2), run(3, "FAILED")).forEach { db.exportAuditDao().insertRun(it) } }
        open(AppScreen.TAX_CALCULATOR, "tax_overview"); capture("tablet-uebersicht")
        assertTrue(bounds("tax_work").left >= bounds("tax_property").right)
        click("tax_work"); waitFor("anlage_v_annual_assistant"); capture("tablet-assistent"); back()
        click("tax_preview"); capture("tablet-vorschau")
        open(AppScreen.DATEV_EXPORT, "datev_step"); ui.waitUntilAndroidState(15_000) { vm.allAuditRuns.value.size == 3 }; capture("tablet-datev")
        assertTrue(bounds("datev_precheck").left >= bounds("datev_scope").right)
        waitFor("datev_audit_open"); click("datev_audit_open"); waitFor("datev_audit_details"); capture("tablet-historie")
        assertTrue(bounds("datev_audit_details").left >= bounds("datev_audit_LAUF-3").right)
        ui.onNodeWithTag("datev_audit_details").assert(hasAnyDescendant(hasText("LAUF-3")))
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun smallPhoneWithLargeTextStaysUsable() {
        seed(); runBlocking { db.exportAuditDao().insertRun(run(2)) }
        ui.runOnIdle { vm.setScreen(AppScreen.TAX_CALCULATOR)
            ui.activity.setContent { MyApplicationTheme(darkTheme = true) { CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) { ReceiptAppUi(vm) } } } }
        waitFor("tax_overview"); capture("klein-dunkel-uebersicht"); ui.onNodeWithTag("tax_work").performScrollTo().assertIsDisplayed()
        click("tax_work"); waitFor("anlage_v_annual_assistant"); capture("klein-dunkel-assistent"); back()
        open(AppScreen.DATEV_EXPORT, "datev_step"); capture("klein-dunkel-datev")
        ui.onNodeWithTag("datev_ready").performScrollTo(); capture("klein-dunkel-datev-2")
        ui.onNodeWithTag("datev_precheck").performScrollTo().assertIsDisplayed()
        waitFor("datev_audit_open"); click("datev_audit_open"); capture("klein-dunkel-historie")
    }
}
