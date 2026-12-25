package com.example.ui

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.AppDatabase
import com.example.data.ManagedDocument
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.data.UnitIdentity
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.YearMonth

/** Einheitenübersicht und Einheit-Detail im echten Bildschirmaufbau, dazu Darstellung bei großer Schrift und dunkel. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class UnitsScreensComposeTest {
    private val property = PropertyMetadata(id = 91, propertyId = "p-units", name = "Mehrfamilienhaus A",
        wohneinheiten = UnitIdentity.encode((1..3).map { UnitIdentity.Entry("u-$it", "WE0$it") }))
    private val current = YearMonth.now()
    private val leases = mapOf(
        "u-1" to listOf(TenantPeriod(1, "WE01", "J. Vorher", "2017-05-01", "2021-02-28", 450.0, 90.0, 0.0),
            TenantPeriod(2, "WE01", "A. Muster", "2021-04-01", "", 500.0, 100.0, 0.0)),
        "u-2" to listOf(TenantPeriod(3, "WE02", "M. Beispiel", "2022-09-01", "", 500.0, 100.0, 0.0))
    )

    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val fixture = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val prefs = context.getSharedPreferences("wohneinheiten_prefs", 0).edit()
            (1..3).forEach { n ->
                val key = "property_p-units_unitid_u-${n}_"
                prefs.putString(key + "label", "WE0$n").putFloat(key + "area", 60f + n)
                    .putString(key + "status", if (n == 3) "Leerstand" else "Vermietet")
                    .putString(key + "mieter", listOf("A. Muster", "M. Beispiel", "")[n - 1])
                    .putFloat(key + "rent", if (n == 3) 0f else 500f)
            }
            check(prefs.commit())
            leases.forEach { (unit, periods) -> check(TenantHistoryStore.save(context, "p-units", unit, periods.first().unitName, periods)) }
            UnitRentalDetailStore.save(context, "p-units", "u-1", UnitRentalDetail("Überweisung", "3. Werktag", "1.500,00 €", "2"))
            runBlocking(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(context, CoroutineScope(Dispatchers.IO))
                db.propertyDao().insertPropertyMetadata(property)
                listOf(600.0, 500.0).forEachIndexed { i, amount ->
                    db.receiptDao().insertReceipt(Receipt(700 + i, "Mieter", LocalDate.now().toString(), "", amount,
                        "Miete, Nebenkosten & Kaution", "Miete", "", "Miete", propertyId = "p-units", unitId = "u-${i + 1}",
                        wohneinheit = "WE0${i + 1}", internalId = "units-$i", pruefstatus = "GEPRUEFT"))
                }
                db.managedDocumentDao().upsert(ManagedDocument(documentId = "doc-1", propertyId = "p-units", unitId = "u-1",
                    documentType = "MIETVERTRAG", title = "Mietvertrag WE01", documentDate = "2021-03-15"))
            }
        }
    }
    @get:Rule(order = 3) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]

    private fun open(): ReceiptViewModel {
        val model = ui.runOnIdle { vm }
        ui.onNodeWithTag("nav_item_properties").performClick()
        ui.waitUntilAndroidState(10_000) { model.properties.value.size == 1 && model.receipts.value.size == 2 }
        ui.onNodeWithTag("property_card_p-units").performClick()
        ui.waitUntilAndroidState(10_000) { model.wohneinheitenStatus.value.size == 3 }
        ui.onNode(hasText("Einheiten") and hasClickAction()).performScrollTo().performClick(); ui.waitForIdle()
        return model
    }
    private fun list(tag: String) = ui.onNodeWithTag("property_units_overview").performScrollToNode(hasTestTag(tag))
    private fun detail(tag: String) = ui.onNodeWithTag("unit_detail_list").performScrollToNode(hasTestTag(tag))
    /** Feste Fenstergröße für Dialoge mit Textfeldern, wie in den übrigen Robolectric-Dialogtests. */
    private fun settleDialog() {
        ui.mainClock.advanceTimeByFrame()
        ui.runOnUiThread {
            val density = ui.activity.resources.displayMetrics.density
            org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.setLayout((360 * density).toInt(), (700 * density).toInt())
        }
        ui.waitForIdle()
    }
    private fun within(tag: String, text: String) = hasText(text) and hasAnyAncestor(hasTestTag(tag))
    private fun capture(name: String) = onView(isRoot()).captureRoboImage("build/reports/units/$name.png")

    @Test @GraphicsMode(GraphicsMode.Mode.LEGACY) fun tenantContactIsStoredWithTheLeaseAndOpensPhoneAndMail() {
        open(); list("unit_card_u-1"); ui.onNodeWithTag("unit_card_u-1").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("unit_call").assertDoesNotExist()
        detail("unit_edit_contact"); ui.onNodeWithTag("unit_edit_contact").performScrollTo().performClick(); settleDialog()
        ui.onNodeWithTag("contact_phone").performTextReplacement("0731 / 123"); ui.onNodeWithTag("contact_email").performTextReplacement("falsch")
        ui.onNodeWithTag("contact_save").performClick(); ui.waitForIdle(); assertEquals("", TenantHistoryStore.load(ui.activity, "p-units", "u-1", "WE01").last().telefon)
        ui.onNodeWithTag("contact_email").performTextReplacement("muster@example.org"); ui.onNodeWithTag("contact_save").performClick(); ui.waitForIdle()
        assertEquals(listOf(leases.getValue("u-1")[0], leases.getValue("u-1")[1].copy(telefon = "0731 / 123", email = "muster@example.org")),
            TenantHistoryStore.load(ui.activity, "p-units", "u-1", "WE01"))
        val shadow = org.robolectric.Shadows.shadowOf(ui.activity)
        detail("unit_call"); ui.onNodeWithTag("unit_call").performClick(); assertEquals("tel:0731%20%2F%20123", shadow.nextStartedActivity.data.toString())
        ui.onNodeWithTag("unit_mail").performClick(); assertEquals("mailto:muster@example.org", shadow.nextStartedActivity.data.toString())
    }

    @Test fun overviewShowsPaymentsFiltersAndPastMonths() {
        open(); capture("handy-uebersicht")
        ui.onNodeWithText("Mehrfamilienhaus A · 3 Einheiten, 2 vermietet").assertIsDisplayed()
        ui.onNode(within("units_month_summary", "1 von 2 Zahlungen vollständig")).assertIsDisplayed()
        ui.onNode(within("units_month_summary", "1.100,00 € von 1.200,00 € erhalten")).assertIsDisplayed()
        ui.onNode(hasTestTag("unit_card_u-1") and hasText("Bezahlt")).assertIsDisplayed()
        ui.onNode(hasTestTag("unit_card_u-2") and hasText("100,00 € offen")).assertIsDisplayed()
        ui.onNodeWithTag("rent_batch_open").assertIsDisplayed()

        ui.onNodeWithTag("units_filter_OPEN").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("unit_card_u-2").assertExists(); ui.onNodeWithTag("unit_card_u-1").assertDoesNotExist()
        ui.onNodeWithTag("units_filter_VACANT").performClick(); ui.waitForIdle()
        list("unit_card_u-3"); ui.onNodeWithTag("unit_card_u-3").assertTextContains("Leerstand")
        ui.onNodeWithTag("unit_new_lease_u-3").assertHasClickAction()
        ui.onNodeWithTag("unit_card_u-2").assertDoesNotExist()
        ui.onNodeWithTag("units_filter_ALL").performClick(); ui.waitForIdle()

        ui.onNodeWithTag("units_month").performClick(); ui.waitForIdle(); capture("handy-monatswahl")
        repeat(current.year - 2020) { ui.onNodeWithContentDescription("Vorheriges Jahr").performClick() }
        ui.onNodeWithContentDescription("Mai 2020").performClick(); ui.waitForIdle()
        list("unit_card_u-1")
        ui.onNode(hasTestTag("unit_card_u-1") and hasText("J. Vorher") and hasText("540,00 € offen")).assertIsDisplayed()
        list("unit_annual"); ui.onNodeWithText("Jahresübersicht 2020").assertExists()
        ui.onNode(within("unit_annual_outstanding", "6.480,00 €")).assertExists()
    }

    @Test fun detailShowsLeaseHistoryDocumentsAndReturnsToTheList() {
        val model = open(); list("unit_card_u-1"); ui.onNodeWithTag("unit_card_u-1").performClick(); ui.waitForIdle(); capture("handy-einheit")
        ui.onNodeWithTag("unit_hero").assertIsDisplayed()
        ui.onNode(within("unit_rent", "600,00 €")).assertExists()
        detail("unit_payment_status"); ui.onNode(within("unit_payment_status", "Bezahlt")).assertExists()
        ui.onNodeWithText("01.04.2021").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("1.500,00 €").assertExists()
        detail("unit_change_status"); capture("handy-einheit-unten")
        ui.onNodeWithText("Mieterverlauf").performScrollTo().performClick(); ui.waitForIdle(); capture("handy-verlauf")
        listOf("A. Muster", "J. Vorher").forEach { ui.onNode(within("unit_history", it)).assertExists() }
        ui.onNode(within("unit_history", "01.03.2021 – 31.03.2021")).assertExists()
        ui.waitUntilAndroidState(10_000) { model.managedDocuments.value.size == 1 }
        ui.onNodeWithText("Dokumente").performScrollTo().performClick(); ui.waitForIdle(); capture("handy-dokumente")
        ui.onNodeWithTag("unit_document_doc-1").performScrollTo().assertIsDisplayed().assertTextContains("Mietvertrag · 15.03.2021")
        ui.onNodeWithTag("unit_document_doc-1").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("unit_detail_list").assertDoesNotExist()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        ui.onNodeWithTag("unit_detail_list").assertIsDisplayed()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        ui.onNodeWithTag("property_units_overview").assertIsDisplayed()
    }

    @Test fun editingAreaAndRoomsKeepsEverythingElse() {
        val model = open(); val before = model.wohneinheitenStatus.value
        list("unit_card_u-1"); ui.onNodeWithTag("unit_card_u-1").performClick()
        ui.onNodeWithTag("unit_edit").performClick(); settleDialog()
        ui.onNodeWithTag("unit_edit_area").performTextReplacement("-3"); ui.onNodeWithTag("unit_edit_save").performClick()
        ui.onNodeWithText("Der Wert darf nicht negativ sein.").assertExists()
        assertEquals(before, model.wohneinheitenStatus.value)
        ui.onNodeWithTag("unit_edit_area").performTextReplacement("62,5"); ui.onNodeWithTag("unit_edit_rooms").performTextReplacement("3")
        ui.onNodeWithTag("unit_edit_save").performClick()
        ui.waitUntilAndroidState(10_000) { model.wohneinheitenStatus.value.first().wohnflaeche == 62.5 }
        assertEquals(before.map { if (it.unitId == "u-1") it.copy(wohnflaeche = 62.5) else it }, model.wohneinheitenStatus.value)
        assertEquals(UnitRentalDetail("Überweisung", "3. Werktag", "1.500,00 €", "3"), UnitRentalDetailStore.load(ui.activity, "p-units", "u-1"))
        leases.forEach { (unit, periods) -> assertEquals(periods, TenantHistoryStore.load(ui.activity, "p-units", unit, periods.first().unitName)) }
        ui.onNodeWithTag("unit_detail_list").performScrollToNode(hasText("62,5 m²")); ui.onNodeWithText("62,5 m²").assertIsDisplayed()

        ui.onNodeWithTag("unit_edit_rental").performScrollTo().performClick(); settleDialog()
        ui.onNode(hasText("Zahlungsweise") and hasSetTextAction()).performTextReplacement("Lastschrift")
        ui.onNodeWithText("Speichern").performClick(); ui.waitForIdle()
        assertEquals(UnitRentalDetail("Lastschrift", "3. Werktag", "1.500,00 €", "3"), UnitRentalDetailStore.load(ui.activity, "p-units", "u-1"))
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tabletPreviewsUnitsBesideTheListAndOpensTheFile() {
        open(); ui.onNode(within("unit_preview", "A. Muster")).assertIsDisplayed()
        list("unit_card_u-2"); ui.onNodeWithTag("unit_card_u-2").performClick(); ui.waitForIdle(); capture("tablet-uebersicht")
        ui.onNodeWithTag("unit_card_u-2").assertIsSelected()
        ui.onNode(within("unit_preview", "M. Beispiel")).assertIsDisplayed()
        assertEquals("Vorschau nutzt die volle Breite", 1280f, ui.onNodeWithTag("unit_preview").fetchSemanticsNode().boundsInRoot.right, 24f)
        ui.onNodeWithTag("unit_open_file").performClick(); ui.waitForIdle(); capture("tablet-einheit")
        ui.onNodeWithTag("unit_check_payment").assertTextContains("Zahlung prüfen · 100,00 € offen")
        val hero = ui.onNodeWithTag("unit_hero").fetchSemanticsNode().boundsInRoot
        assertTrue(ui.onNodeWithText("Mietvertrag").fetchSemanticsNode().boundsInRoot.left > hero.right)
        ui.onNodeWithText("Mieterverlauf").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Mietvertrag").assertExists()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi")
    fun largeFontNeverCutsAmounts() = render("schrift-200", 2f)

    @Test @Config(qualifiers = "+night") fun darkModeRenders() = render("dunkel", 1f)

    private fun render(name: String, scale: Float) {
        fun show(content: @Composable () -> Unit) {
            ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    Column { AppHeader(tablet = false); content() }
                }
            } } }
            ui.waitForIdle()
        }
        val unit = WohneinheitStatus("WE01", "Dachgeschosswohnung links", "Vermietet", "Maximiliane Musterfrau-Beispiel", 12_500.0, 162.5, "2021-04-01", "u-1")
        val row = unitMonthRow(unit, "u-1", "2", RentMonthProjection(unit, 14_600.0, 1_100.0, unit.mieter, false), current)
        val profile = unitFacts(unit, "u-1", emptyList(), 2_100.0, 0.0, UnitRentalDetail("Überweisung", "3. Werktag im Monat", "37.500,00 €", "2"))
        show { UnitsOverviewScreen("Mehrfamilienhaus A", listOf(row), current, UnitYearTotals(current.year, 175_200.0, 41_100.0, 134_100.0),
            { profile }, UnitsOverviewActions({}, {}, {}, {}, {}, {}, {})) }
        capture("$name-uebersicht")
        list("unit_card_u-1"); capture("$name-karte"); complete("13.500,00 € offen", "unit_card_u-1")
        list("unit_annual"); complete("134.100,00 €", "unit_annual_outstanding")
        val payment = UnitPaymentInfo(current, 14_600.0, 1_100.0, 13_500.0, UnitPaymentState.OPEN, null, null,
            (5 downTo 0).map { UnitMonthState(current.minusMonths(it.toLong()), if (it == 0) UnitPaymentState.OPEN else UnitPaymentState.PAID) })
        show { UnitDetailScreen("Mehrfamilienhaus A", profile, payment, emptyList(), emptyList(), emptyList(), null,
            UnitDetailActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {})) }
        capture("$name-einheit")
        detail("unit_payment_status"); capture("$name-zahlungen")
        complete("14.600,00 €", "unit_rent"); complete("13.500,00 €", "unit_payment_status")
    }

    /** Der Betrag steht in einer Zeile und passt in sein Feld. */
    private fun complete(text: String, ancestor: String) {
        val node = ui.onNode(within(ancestor, text), useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertEquals("$text steht in einer Zeile", 1, layouts.single().lineCount)
        assertTrue("$text ist vollständig", layouts.single().getLineRight(0) <= node.size.width + .5f)
        assertTrue(node.positionInRoot.x + node.size.width <= ui.onNodeWithTag(ancestor, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.right)
    }
}
