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
import org.json.JSONObject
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

/** „Fahrtenbuch“ und „Neue Fahrt“ nach Vorlage in der echten App. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class LogbookComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))
    private val today = LocalDate.now()

    private fun seed(trips: Boolean = true) {
        ui.runOnIdle {
            vm.createProperty(PropertyMetadata(id = 71, propertyId = "haus-a", name = "Haus A", adresse = "Teststraße 1, Ulm", wohnort = "Dornstetten"),
                listOf(WohneinheitStatus("WE01", "WE01", "Vermietet", "Mieter Test", 500.0, 60.0, "2020-01-01", "we-1"),
                    WohneinheitStatus("WE02", "WE02", "Leer", "", 0.0, 40.0, "", "we-2")))
        }
        ui.waitUntilAndroidState(15_000) { vm.propertyMetadata.value?.propertyId == "haus-a" }
        runBlocking {
            db.receiptDao().insertReceipt(Receipt(id = 801, aussteller = "Bauhaus", datum = today.toString(), uhrzeit = "", bruttobetrag = 20.0,
                hauptkategorie = "Sanierung", unterkategorie = "Material", kontoNr = "", beschreibung = "Farbe", propertyId = "haus-a", wohneinheit = "WE01"))
            if (trips) {
                db.logbookDao().upsertTrip(trip(1, today.toString(), "Besichtigung", 18.4))
                db.logbookDao().upsertTrip(trip(2, today.minusYears(1).toString(), "Übergabe", 30.0).copy(sourceReceiptId = 801))
                db.logbookDao().upsertTrip(trip(3, today.minusDays(400).toString(), "Irrtum", 5.0).copy(cancelledAt = "2026-01-01T00:00:00Z"))
                db.logbookDao().upsertStandardRoute(StandardRoute(id = 5, name = "Baumarkt", startAddress = "Dornstetten", destinationAddress = "Teststraße 1, Ulm",
                    distanceKm = 28.4, routeSignature = "eigene-signatur", createdAt = "2026-01-01", updatedAt = "2026-01-01"))
            }
        }
    }
    private fun trip(id: Long, date: String, purpose: String, km: Double) = LogbookTrip(id = id, date = date, purpose = purpose, startAddress = "Dornstetten",
        destinationAddress = "Teststraße 1, Ulm", taxDistanceKm = km, kilometerSource = "MANUELL", manuallyConfirmed = true, createdAt = date, updatedAt = date,
        propertyId = "haus-a", bookingKey = "fahrt-$id", stopsJson = TripStopJson.encode(listOf(TripStop("Dornstetten", "Start", 0), TripStop("Teststraße 1, Ulm", "Ziel", 1))))

    private fun waitFor(tag: String) {
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }; ui.waitForIdle()
    }
    private fun open(ready: String = "logbook_last_trip") { ui.runOnIdle { vm.setScreen(AppScreen.LOGBOOK) }; waitFor(ready) }
    private fun capture(name: String) { ui.mainClock.advanceTimeBy(400); ui.waitForIdle(); onView(isRoot()).captureRoboImage("build/reports/logbook/$name.png") }
    private fun back() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun click(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    @Test fun overviewLeadsToTripsRoutesAndSuggestionsAndBack() {
        seed(); open(); capture("handy-fahrtenbuch")
        ui.onNodeWithTag("logbook_last_trip").assert(hasText("18,4 km"))
        click("logbook_all"); capture("handy-alle-fahrten")
        ui.onNodeWithTag("logbook_trip_3").assertDoesNotExist()
        ui.onNodeWithText("Stornierte Fahrten anzeigen").performScrollTo().performClick(); ui.waitForIdle(); ui.onNodeWithTag("logbook_trip_3").assertExists()
        ui.onNodeWithTag("logbook_search").performScrollTo().performTextReplacement("Übergabe"); ui.waitForIdle(); ui.onNodeWithTag("logbook_trip_1").assertDoesNotExist()
        click("logbook_trip_2"); capture("handy-fahrt"); ui.onNodeWithText("30,0 km").assertExists()
        back(); ui.onNodeWithTag("logbook_search").assertTextContains("Übergabe"); back()
        click("logbook_routes"); click("logbook_route_5"); capture("handy-standardroute")
        ui.onNode(hasText("Gesamtstrecke (km)") and hasSetTextAction()).performScrollTo().performTextReplacement("31,5")
        ui.onNodeWithText("Änderung speichern").performScrollTo().performClick()
        ui.waitUntilAndroidState(15_000) { vm.standardRoutes.value.any { it.id == 5L && it.distanceKm == 31.5 } }
        ui.onNodeWithText("Löschen").performScrollTo().performClick(); ui.waitForIdle()
        ui.onNode(hasText("Abbrechen") and hasAnyAncestor(isDialog())).performClick(); ui.waitForIdle(); assertEquals(1, vm.standardRoutes.value.size)
        back(); ui.onNodeWithTag("logbook_new").assertExists(); back(); assertNotEquals(AppScreen.LOGBOOK, vm.currentScreen.value)
    }

    @Test fun menusOpenBelowTheirFieldAndBackClosesOnlyTheMenu() {
        seed(); open(); click("logbook_all"); click("logbook_year"); capture("handy-fahrten-jahr")
        assertTrue(bounds("logbook_year_choices").top >= bounds("logbook_year").bottom)
        click("logbook_month"); ui.onNodeWithTag("logbook_year_choices").assertDoesNotExist(); ui.onNodeWithTag("logbook_month_choices").assertExists()
        back(); ui.onNodeWithTag("logbook_month_choices").assertDoesNotExist(); ui.onNodeWithTag("logbook_search").assertExists()
        click("logbook_year")
        ui.onNode(hasText("${today.year - 1}") and hasAnyAncestor(hasTestTag("logbook_year_choices"))).performScrollTo().performClick(); ui.waitForIdle()
        ui.onNodeWithTag("logbook_year").assertTextContains("${today.year - 1}"); ui.onNodeWithTag("logbook_trip_2").assertExists(); ui.onNodeWithTag("logbook_trip_1").assertDoesNotExist()
        back(); click("logbook_new"); ui.onNodeWithTag("logbook_property").performScrollTo().assertTextContains("Haus A"); click("logbook_property"); capture("handy-fahrt-immobilie")
        ui.onNode(hasText("Haus A") and hasAnyAncestor(hasTestTag("logbook_property_choices"))).performClick(); ui.waitForIdle()
        ui.onNodeWithTag("logbook_property_choices").assertDoesNotExist()
    }

    @Test fun newTripKeepsItsDraftAndStoresExactlyOneTrip() {
        seed(trips = false); open("logbook_new"); click("logbook_new"); capture("handy-neue-fahrt")
        ui.onNodeWithText("Noch angeben: Zweck").assertExists(); ui.onNodeWithTag("book_trip_button_0").assertIsNotEnabled()
        back()
        // Texteingaben in Dialogen beruhigen sich unter Robolectric nicht; sie prüft AppDatePersistenceEmulatorTest. Hier kommen sie aus dem Entwurf.
        val draft = JSONObject(vm.logbookDrafts.value.getValue("0")).put("purpose", "Besichtigung").put("stops", org.json.JSONArray(listOf("Hornbach")))
        ui.runOnIdle { vm.saveLogbookDraft("0", draft.toString()) }; waitFor("logbook_draft_0"); click("logbook_draft_0")
        ui.onNodeWithText("Hornbach").performScrollTo().assertExists()
        ui.onNodeWithTag("book_trip_button_0").assertIsEnabled().performClick(); ui.waitForIdle(); capture("handy-kilometer")
        ui.onNode(hasText("Tacho Start") and hasSetTextAction()).performScrollTo().performTextReplacement("1000")
        ui.onNode(hasText("Tacho Ende") and hasSetTextAction()).performScrollTo().performTextReplacement("1020")
        ui.activityRule.scenario.recreate(); waitFor("book_trip_button_0")
        ui.onNode(hasText("Tacho Ende") and hasSetTextAction()).performScrollTo().assertTextContains("1020")
        repeat(2) { back() }; waitFor("logbook_drafts"); capture("handy-entwurf")
        assertEquals("Besichtigung", JSONObject(vm.logbookDrafts.value.getValue("0")).getString("purpose"))
        click("logbook_draft_0"); repeat(1) { if (ui.onAllNodesWithText("Kilometer prüfen").fetchSemanticsNodes().isNotEmpty()) { ui.onNodeWithTag("book_trip_button_0").performClick(); ui.waitForIdle() } }
        ui.onNodeWithText("Weiter zur Prüfung").performClick(); ui.waitForIdle(); capture("handy-pruefen")
        ui.onNodeWithTag("book_trip_button_0").assertIsNotEnabled(); click("logbook_confirmation"); capture("handy-pruefen-bestaetigt")
        ui.onNodeWithTag("book_trip_button_0").assertIsEnabled().performClick()
        waitFor("logbook_last_trip")
        val stored = runBlocking { db.logbookDao().getAllTrips() }.single()
        assertEquals(20.0, stored.taxDistanceKm, 0.0); assertEquals("haus-a", stored.propertyId); assertEquals("TACHO", stored.kilometerSource)
        assertEquals(listOf("Dornstetten", "Hornbach", "Teststraße 1, Ulm"), stored.stops.map { it.address }.take(3))
        assertFalse(vm.logbookDrafts.value.containsKey("0"))
    }

    @Test fun suggestionStartsWithTheReceiptAndCancellingKeepsTheTrip() {
        seed(); runBlocking { db.logbookDao().getTrip(2)!!.let { db.logbookDao().upsertTrip(it.copy(sourceReceiptId = null)) } }
        open(); click("logbook_suggested"); waitFor("logbook_suggestion_801"); capture("handy-vorschlaege"); click("logbook_suggestion_801")
        ui.onNodeWithText("Vorschlag aus Beleg: Bauhaus").performScrollTo().assertExists(); back(); back()
        click("logbook_last_trip"); ui.onNodeWithText("Stornieren").performScrollTo().assertIsEnabled()
        // Gebuchte Fahrten haben immer einen Fahrtkostenbeleg; ohne ihn lässt sich nicht stornieren.
        runBlocking {
            db.receiptDao().insertReceipt(Receipt(id = 802, aussteller = "Fahrtkosten", datum = today.toString(), uhrzeit = "", bruttobetrag = 5.52,
                hauptkategorie = "Fahrtkosten", unterkategorie = "Fahrtkosten", kontoNr = "", beschreibung = "Besichtigung", propertyId = "haus-a"))
            db.logbookDao().upsertTrip(db.logbookDao().getTrip(1)!!.copy(expenseReceiptId = 802))
        }
        runBlocking { vm.cancelLogbookTrip(1, "Doppelt") }.getOrThrow()
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithText("Fahrt storniert").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Änderungsverlauf").performScrollTo().assertExists()
        assertEquals(3, runBlocking { db.logbookDao().getAllTrips() }.size)
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tabletUsesTwoColumns() {
        seed(); open(); capture("tablet-fahrtenbuch")
        assertTrue(bounds("logbook_new").left >= bounds("logbook_month").right)
        click("logbook_new"); capture("tablet-neue-fahrt")
        assertTrue(bounds("book_trip_button_0").left >= bounds("logbook_mode").right)
        back(); click("logbook_last_trip"); capture("tablet-fahrt")
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun smallPhoneWithLargeTextStaysUsable() {
        seed()
        ui.runOnIdle { vm.setScreen(AppScreen.LOGBOOK)
            ui.activity.setContent { MyApplicationTheme(darkTheme = true) { CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) { ReceiptAppUi(vm) } } } }
        waitFor("logbook_last_trip"); capture("klein-dunkel-fahrtenbuch")
        ui.onNodeWithTag("logbook_routes").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-fahrtenbuch-2")
        click("logbook_new"); capture("klein-dunkel-neue-fahrt"); ui.onNodeWithTag("logbook_mode").performScrollTo().assertIsDisplayed(); capture("klein-dunkel-neue-fahrt-2")
    }
}
