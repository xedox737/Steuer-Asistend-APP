package com.example.ui

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.core.app.ApplicationProvider
import com.example.data.DistanceEvidence
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.data.TripRouteMode
import com.example.data.TripStop
import com.example.data.TripStopJson
import com.example.data.TripRouteNormalizer
import com.example.data.StandardRoute
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Before
import org.junit.After
import org.junit.rules.RuleChain
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class LogbookReferenceLayoutTest {
    private val databaseIsolation = IsolatedAppDatabaseRule()
    val ui = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(databaseIsolation).around(ui)
    private val models = ViewModelStore()
    private var fixtureSubscription: Job? = null

    @Before fun prepareOwnedState() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        listOf("google_drive_prefs", "wohneinheiten_prefs", "rent_plan_prefs", "tenant_history_prefs", "logbook_drafts")
            .forEach { application.getSharedPreferences(it, 0).edit().clear().commit() }
    }

    @After fun releaseOwnedState() { fixtureSubscription?.cancel(); models.clear() }

    private fun capture(name: String) {
        ui.mainClock.advanceTimeBy(300)
        ui.waitForIdle()
        val path = "build/reports/logbook-reference/$name.png"
        onView(isRoot()).captureRoboImage(path)
        assertTrue("Gerendertes Bild fehlt: $name", File(path).isFile)
    }

    @Test fun referenceScreensRenderInsideTheActualAppFrame() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val database = com.example.data.AppDatabase.getDatabase(application, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO))
        var viewModel = ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory(application))[ReceiptViewModel::class.java]
        viewModel.setScreen(AppScreen.LOGBOOK)
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            database.propertyDao().insertPropertyMetadata(PropertyMetadata(
                wohnort = "Dornstetten", adresse = "Sulzerstraße 32, Dornstetten"))
            database.receiptDao().insertReceipt(Receipt(id = 1001, aussteller = "Bauhaus", datum = LocalDate.now().toString(),
                uhrzeit = "", bruttobetrag = 0.0, hauptkategorie = "Sanierung", unterkategorie = "", kontoNr = "",
                beschreibung = "Besichtigung / Instandhaltung"))
        }
        runBlocking {
            val route = TripRouteNormalizer.normalize("Dornstetten", listOf(TripStop("Bauhaus", "Zwischenstopp 1", 0)),
                "Sulzerstraße 32, Dornstetten", TripRouteMode.HIN_UND_RUECKFAHRT, true)
            viewModel.saveStandardRoute(StandardRoute(name = "Teststrecke", startAddress = "Dornstetten",
                destinationAddress = "Sulzerstraße 32, Dornstetten", stopsJson = TripStopJson.encode(route.stops),
                routeMode = TripRouteMode.HIN_UND_RUECKFAHRT.name, sameReturnRoute = true, distanceKm = 28.4,
                routeSignature = route.signature, sourceProvider = "MANUELL", createdAt = "2026-09-30", updatedAt = "2026-09-30"))
            listOf("Bauhaus Freudenstadt", "Hornbach Freudenstadt", "Sulzerstraße 32").forEachIndexed { index, destination ->
                viewModel.saveLogbookTrip(
                    originalReceipt = Receipt(aussteller = "Manuelle Fahrt", datum = LocalDate.now().minusDays(index.toLong()).toString(),
                        uhrzeit = "", bruttobetrag = 0.0, hauptkategorie = "", unterkategorie = "", kontoNr = "", beschreibung = ""),
                    purpose = if (index == 2) "Besichtigung / Instandhaltung" else "Einkauf",
                    startAddress = "Dornstetten", destinationAddress = destination,
                    stops = listOf(TripStop("Dornstetten", "Start", 0), TripStop(destination, "Ziel", 1)),
                    routeMode = TripRouteMode.HIN_UND_RUECKFAHRT, sameReturnRoute = true,
                    evidence = DistanceEvidence(manualKm = 28.4, manuallyConfirmed = true)
                ).getOrThrow()
            }
        }
        // This layout/navigation test opens a complete stored fixture. Do not race
        // asynchronous fixture writes with its WhileSubscribed UI-reader snapshot.
        models.clear()
        viewModel = ViewModelProvider(models, ViewModelProvider.AndroidViewModelFactory(application))[ReceiptViewModel::class.java]
        viewModel.setScreen(AppScreen.LOGBOOK)
        // Own the WhileSubscribed fixture reader throughout this headless layout test.
        // The real Android E2E separately verifies lifecycle-driven screen subscriptions.
        fixtureSubscription = CoroutineScope(Dispatchers.Unconfined).launch { viewModel.logbookTrips.collect {} }
        lateinit var backDispatcher: OnBackPressedDispatcher
        ui.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            MyApplicationTheme(darkTheme = false) {
                // The activity's outer handler must only run after leaving the nested views.
                BackHandler { viewModel.setScreen(AppScreen.DASHBOARD) }
                ReceiptAppUi(viewModel)
            }
        }
        fun systemBack() {
            ui.runOnUiThread { backDispatcher.onBackPressed() }
            ui.waitForIdle()
            assertEquals(AppScreen.LOGBOOK, viewModel.currentScreen.value)
        }
        try {
            ui.waitUntilAndroidState(30000) { viewModel.logbookTrips.value.size >= 3 && viewModel.propertyMetadata.value?.wohnort == "Dornstetten" && viewModel.receipts.value.any { it.id == 1001 } }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            val stored = runBlocking(kotlinx.coroutines.Dispatchers.IO) {
                val db = com.example.data.AppDatabase.getDatabase(viewModel.getApplication<Application>(), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO))
                "trips=${db.logbookDao().getAllTrips().size}, receipts=${db.receiptDao().getAllReceiptsList().map { it.id }}, properties=${db.propertyDao().getAllProperties()}"
            }
            throw AssertionError("Fixture store: $stored; flows: trips=${viewModel.logbookTrips.value.size}, receipts=${viewModel.receipts.value.map { it.id }}, property=${viewModel.propertyMetadata.value}, screen=${viewModel.currentScreen.value}", failure)
        }
        ui.onNodeWithTag("bottom_navigation").assertIsDisplayed()
        ui.onNodeWithText("ImmoPilot").assertIsDisplayed()
        ui.onNodeWithText("Letzte Fahrt").performScrollTo().assertIsDisplayed()
        capture("overview")
        ui.onNodeWithTag("logbook_suggested").performScrollTo().performClick()
        ui.onNodeWithTag("logbook_suggestion_1001").performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("28,4 km").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Fahrtdetails").assertIsDisplayed()
        ui.onNodeWithText("Entfernung").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Kilometer prüfen").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithTag("bottom_navigation").assertIsDisplayed()
        capture("route")
        ui.onNodeWithText("Kilometer prüfen").performClick()
        ui.onNodeWithText("Strecke ermitteln und bestätigen").assertIsDisplayed()
        capture("distance")
        ui.onNodeWithText("Weiter zur Prüfung").assertIsDisplayed().performClick()
        ui.onNodeWithText("Neue Fahrt").assertDoesNotExist()
        ui.onNodeWithText("Fahrtdaten").assertIsDisplayed()
        ui.onNodeWithText("Strecke noch nicht bestätigt").assertIsDisplayed()
        ui.onNodeWithText("Als Werbungskosten erfassen").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Fahrt speichern").assertIsDisplayed()
        ui.onNodeWithTag("logbook_confirmation").performScrollTo().assertIsDisplayed()
        capture("review-unconfirmed")
        ui.onNodeWithTag("logbook_confirmation").performClick()
        ui.onNodeWithText("Strecke bestätigt").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Fahrt speichern").assertIsEnabled()
        ui.onNodeWithText("Fahrt speichern").assertIsDisplayed()
        ui.onNodeWithTag("bottom_navigation").assertIsDisplayed()
        capture("review")

        // An edit opened from review returns to review, including edits of the first step.
        ui.onNodeWithText("Strecke").performScrollTo().performClick()
        ui.onNodeWithText("Strecke ermitteln und bestätigen").assertIsDisplayed()
        ui.onNodeWithContentDescription("Zurück").performClick()
        ui.onNodeWithText("Fahrtdaten").assertIsDisplayed()
        ui.onNodeWithText("Zweck der Fahrt").performScrollTo().performClick()
        ui.onNodeWithText("Fahrtdetails").assertIsDisplayed()
        systemBack()
        ui.onNodeWithText("Fahrtdaten").assertIsDisplayed()
        systemBack()
        ui.onNodeWithText("Strecke ermitteln und bestätigen").assertIsDisplayed()
        systemBack()
        ui.onNodeWithText("Fahrtdetails").assertIsDisplayed()
        ui.onNodeWithText("28,4 km").performScrollTo().assertIsDisplayed()

        // Review reached from distance must return to distance before route and overview.
        ui.onNodeWithText("Entfernung").performScrollTo().performClick()
        ui.onNodeWithText("Weiter zur Prüfung").performClick()
        ui.onNodeWithText("Fahrtdaten").assertIsDisplayed()
        systemBack()
        ui.onNodeWithText("Strecke ermitteln und bestätigen").assertIsDisplayed()
        ui.onNodeWithContentDescription("Zurück").performClick()
        ui.onNodeWithText("Fahrtdetails").assertIsDisplayed()
        systemBack()
        ui.onNodeWithTag("logbook_suggestion_1001").assertIsDisplayed()
        systemBack()
        ui.onNodeWithText("Letzte Fahrt").performScrollTo().assertIsDisplayed()

        ui.onNodeWithTag("logbook_all").performScrollTo().performClick()
        ui.onNodeWithText("Dornstetten → Bauhaus Freudenstadt").performScrollTo().performClick()
        ui.onNodeWithText("Fahrtdaten").assertIsDisplayed()
        systemBack()
        ui.onNodeWithTag("logbook_trips").assertIsDisplayed()
        systemBack()
        ui.onNodeWithText("Letzte Fahrt").performScrollTo().assertIsDisplayed()
        ui.runOnUiThread { backDispatcher.onBackPressed() }
        ui.waitForIdle()
        assertEquals(AppScreen.DASHBOARD, viewModel.currentScreen.value)
    }
}
