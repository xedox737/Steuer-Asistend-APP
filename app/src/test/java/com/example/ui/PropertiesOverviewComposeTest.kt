package com.example.ui

import android.app.Application
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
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
import com.example.data.PropertyMetadata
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class PropertiesOverviewComposeTest {
    private val a = PropertyMetadata(id = 81, propertyId = "p-a", name = "Mehrfamilienhaus A", adresse = "Lindenstraße 1, 12345 Berlin", 
        wohneinheiten = UnitIdentity.encode(listOf(UnitIdentity.Entry("u-1", "WE 1"), UnitIdentity.Entry("u-2", "WE 2"))))
    private val b = PropertyMetadata(id = 82, propertyId = "p-b", name = "Mehrfamilienhaus B", wohneinheiten = "WE 1")
    private val c = PropertyMetadata(id = 83, propertyId = "p-c", name = "Altes Haus", wohneinheiten = "WE 9", notizen = "bleibt", status = "Archiviert")

    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val fixture = object : ExternalResource() {
        override fun before() = runBlocking(Dispatchers.IO) {
            val dao = AppDatabase.getDatabase(ApplicationProvider.getApplicationContext<Application>(), CoroutineScope(Dispatchers.IO)).propertyDao()
            listOf(a, b, c).forEach { dao.insertPropertyMetadata(it) }
        }
    }
    @get:Rule(order = 3) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]

    private fun open() {
        val model = ui.runOnIdle { vm }
        ui.onNodeWithTag("nav_item_properties").performClick()
        ui.waitUntilAndroidState(10_000) { model.properties.value.size == 3 }
        ui.waitForIdle()
    }
    private fun scrollTo(tag: String) = ui.onNodeWithTag("properties_overview").performScrollToNode(hasTestTag(tag))
    private fun capture(name: String) = onView(isRoot()).captureRoboImage("build/reports/properties-overview/$name.png")

    private fun units(vararg status: String) = status.mapIndexed { i, s -> WohneinheitStatus("WE $i", "", s, "", 500.0, 50.0, "") }

    @Test fun occupancyLabelNamesVacantAndRenovatingUnits() {
        assertEquals("Keine Einheiten", propertyOccupancyLabel(emptyList()))
        assertEquals("1 Einheit · vermietet", propertyOccupancyLabel(units("Vermietet")))
        assertEquals("3 Einheiten · 1 frei · 1 in Renovierung", propertyOccupancyLabel(units("Vermietet", "Leerstand", "Renovierung")))
        assertEquals("2 Einheiten · 1 nicht vermietet", propertyOccupancyLabel(units("Vermietet", "Sonstiges")))
    }

    @Test fun activeAndArchiveAreSeparatedAndActiveOpensDetail() {
        open(); capture("handy-aktiv")
        ui.onNodeWithText("Aktiv (2)").assertIsSelected(); ui.onNodeWithText("Archiv (1)").assertIsNotSelected()
        ui.onNodeWithTag("property_card_p-a").assertIsDisplayed()
        ui.onNodeWithTag("property_card_p-c").assertDoesNotExist()
        scrollTo("add_property_button"); ui.onNodeWithTag("add_property_button").assertIsDisplayed()
        scrollTo("property_card_p-b"); ui.onNodeWithTag("property_card_p-b").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("properties_overview").assertDoesNotExist()
        assertEquals("p-b", vm.selectedPropertyId.value)
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        ui.onNodeWithTag("properties_overview").assertIsDisplayed()
    }

    @Test fun archivedPropertyReturnsUnchangedAfterReactivation() {
        open(); val model = ui.runOnIdle { vm }
        ui.onNodeWithText("Archiv (1)").performClick(); ui.waitForIdle(); capture("handy-archiv")
        ui.onNodeWithTag("archived_property_p-c").assertIsDisplayed().assertHasNoClickAction()
        ui.onNodeWithTag("property_card_p-a").assertDoesNotExist()
        ui.onNodeWithTag("reactivate_property_p-c").performClick()
        ui.waitUntilAndroidState(10_000) { model.properties.value.single { it.propertyId == "p-c" }.status == "Aktiv" }
        ui.waitForIdle()
        assertEquals(listOf(a, b, c.copy(status = "Aktiv")), model.properties.value)
        ui.onNodeWithText("Keine archivierten Immobilien.").assertIsDisplayed()
        ui.onNodeWithText("Aktiv (3)").performClick(); ui.waitForIdle()
        scrollTo("property_card_p-c"); ui.onNodeWithTag("property_card_p-c").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun tabletShowsCardsSideBySide() {
        open(); capture("tablet-aktiv")
        val left = ui.onNodeWithTag("property_card_p-a").fetchSemanticsNode().boundsInRoot
        val right = ui.onNodeWithTag("property_card_p-b").fetchSemanticsNode().boundsInRoot
        assertEquals(left.top, right.top, 1f); assertTrue(right.left > left.right)
        assertEquals(1280f - 24f, right.right, 1f)
        listOf("properties_filter", "add_property_button").forEach {
            assertEquals(it, left.right, ui.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot.right, 1f)
        }
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi")
    fun largeFontAndLargeAmountsAreNeverCutOff() = render("schrift-200", 2f)

    @Test @Config(qualifiers = "+night") fun darkModeRenders() = render("dunkel", 1f)

    private fun render(name: String, scale: Float) {
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                Column {
                    AppHeader(tablet = false)
                    PropertiesOverviewScreen(listOf(a, b, c), { units("Vermietet", "Leerstand") },
                        { p, _, _ -> if (p == a) PropertyManagerSummary(2, 1, 1, 124_200.0, 104_100.0, 20_100.0)
                            else PropertyManagerSummary(2, 1, 1, 3_300.0, 3_300.0, 0.0) }, {}, {}, {})
                }
            }
        } } }
        ui.waitForIdle(); capture(name)
        val card = scrollTo("property_card_p-a").let { ui.onNodeWithTag("property_card_p-a").fetchSemanticsNode().boundsInRoot }
        listOf("124.200,00 €", "104.100,00 €", "20.100,00 €").forEach { amount ->
            val node = ui.onNodeWithText(amount, useUnmergedTree = true).fetchSemanticsNode()
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertEquals("$amount steht in einer Zeile", 1, layouts.single().lineCount)
            assertTrue("$amount ist vollständig", layouts.single().getLineRight(0) <= node.size.width + .5f)
            assertTrue(node.positionInRoot.x + node.size.width <= card.right)
        }
        ui.onNodeWithTag("properties_overview").performScrollToNode(hasText("20.100,00 €")); capture("$name-betraege")
    }
}
