package com.example.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredHeight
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
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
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
class PropertyCreationComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]

    private fun open() {
        ui.onNodeWithTag("nav_item_properties").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("add_property_button").performClick(); ui.waitForIdle()
    }
    private fun field(label: String) = ui.onNode(hasText(label) and hasSetTextAction())
    private fun type(label: String, value: String) { field(label).performScrollTo().performTextReplacement(value); ui.waitForIdle() }
    private fun next() { ui.onNodeWithTag("property_wizard_next").performClick(); ui.waitForIdle() }
    private fun capture(name: String) = onView(isRoot()).captureRoboImage("build/reports/property-creation/$name.png")

    @Test fun fiveStepsCreateThePropertyAndOpenIt() {
        val model = ui.runOnIdle { vm }
        open(); capture("handy-1")
        type("Objektname", "Haus A"); type("Straße und Hausnummer", "Weg 1"); next()
        type("Wohnfläche m²", "100"); type("Anzahl Einheiten", "2"); capture("handy-2"); next()
        capture("handy-3"); next()
        capture("handy-4"); ui.onNodeWithText("Einheit 1").assertIsDisplayed(); next()
        capture("handy-5"); ui.onNodeWithText("Immobilie speichern").performClick()
        ui.waitUntilAndroidState(10_000) { model.properties.value.singleOrNull()?.name == "Haus A" }
        ui.waitForIdle()
        ui.onNodeWithTag("property_wizard").assertDoesNotExist()
        ui.onNodeWithTag("properties_overview").assertDoesNotExist()
        assertEquals(2, model.getWohneinheitenForProperty(model.properties.value.single()).size)
        // Der nächste Entwurf beginnt leer.
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
        ui.onNodeWithTag("properties_overview").performScrollToNode(hasTestTag("add_property_button"))
        ui.onNodeWithTag("add_property_button").performClick(); ui.waitForIdle()
        ui.onNodeWithText("Schritt 1 von 5 · Objekt und Adresse").assertIsDisplayed()
        ui.onNodeWithText("Haus A").assertDoesNotExist()
    }

    @Test fun navigationAndRecreationKeepTheDraft() {
        open(); type("Objektname", "Angefangen"); type("Straße und Hausnummer", "Weg 1"); next(); type("Baujahr", "1970")
        ui.activityRule.scenario.recreate(); ui.waitForIdle()
        field("Baujahr").assertTextContains("1970")
        ui.onNodeWithTag("nav_item_dashboard").performClick(); ui.waitForIdle()
        open()
        ui.onNodeWithText("Schritt 2 von 5 · Gebäude").assertIsDisplayed(); field("Baujahr").assertTextContains("1970")
        ui.onNodeWithTag("property_wizard_previous").performClick(); ui.waitForIdle()
        field("Objektname").assertTextContains("Angefangen")
    }

    /** Geht die Tastatur auf, bleibt weniger Platz. Verliert das Feld dabei den Fokus, schließt sie sich sofort wieder. */
    @Test fun openingTheKeyboardKeepsTheFieldFocused() {
        val height = androidx.compose.runtime.mutableStateOf(700.dp)
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.requiredHeight(height.value)) { PropertyCreationWizard({}, { _, _, _ -> }) }
        } } }
        fun keyboard(open: Boolean) { ui.runOnIdle { height.value = if (open) 300.dp else 700.dp }; ui.waitForIdle() }
        fun check(label: String) {
            field(label).performScrollTo().performClick(); ui.waitForIdle(); field(label).assertIsFocused()
            keyboard(true); field(label).assertIsFocused().assertIsDisplayed()
            if (label == "Objektname") capture("handy-tastatur")
            keyboard(false); field(label).assertIsFocused()
        }
        check("Objektname"); field("Objektname").performTextInput("Haus A"); check("Straße und Hausnummer"); check("PLZ"); check("Kaufpreis €")
        type("Straße und Hausnummer", "Weg 1"); next(); check("Baujahr"); type("Wohnfläche m²", "100"); type("Anzahl Einheiten", "2"); check("Anzahl Einheiten"); next()
        check("Bank"); next()
        ui.onAllNodes(hasText("Name") and hasSetTextAction())[1].performScrollTo().performClick(); ui.waitForIdle()
        keyboard(true); ui.onNode(isFocused() and hasSetTextAction()).assertTextContains("WE 02"); keyboard(false); next()
        ui.onNodeWithText("Schritt 5 von 5 · Steuerwerte").assertExists()
    }

    @Test fun missingRequiredFieldIsShownEvenWhenScrolledAway() {
        open(); field("Kaufpreis €").performScrollTo(); next()
        ui.onNodeWithText("Bitte einen Objektnamen eingeben.").assertIsDisplayed()
        ui.onNodeWithText("Schritt 1 von 5 · Objekt und Adresse").assertIsDisplayed(); capture("handy-fehler")
    }

    @Test fun invalidUnitFarDownIsScrolledIntoView() {
        open(); type("Objektname", "Haus"); type("Straße und Hausnummer", "Weg 1"); next(); type("Anzahl Einheiten", "40"); next(); next()
        ui.onNodeWithTag("property_wizard").performScrollToNode(hasText("Einheit 40"))
        ui.onNode(hasText("WE 40") and hasSetTextAction()).performScrollTo().performTextReplacement("")
        ui.onNodeWithTag("property_wizard").performScrollToIndex(0); next()
        ui.onNodeWithText("Bitte für Einheit 40 einen Namen eingeben.").assertIsDisplayed()
        ui.onNodeWithTag("property_wizard_remove_39").performScrollTo().performClick(); ui.waitForIdle()
        next(); ui.onNodeWithText("Schritt 5 von 5 · Steuerwerte").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi")
    fun tabletCentersTheForm() {
        open(); capture("tablet-1")
        val bounds = ui.onNodeWithTag("property_wizard").getUnclippedBoundsInRoot()
        assertEquals(720f, (bounds.right - bounds.left).value, 1f)
        ui.onNodeWithTag("property_wizard_next").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi")
    fun darkLargeFontStaysOperable() {
        ui.runOnUiThread { ui.activity.setContent { MyApplicationTheme(darkTheme = true) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Column { PropertyCreationWizard({}, { _, _, _ -> }) }
            }
        } } }
        ui.waitForIdle(); capture("schrift-200-oben")
        ui.onNodeWithTag("property_wizard").performScrollToNode(hasTestTag("property_wizard_next"))
        ui.onNodeWithTag("property_wizard_next").assertIsDisplayed(); ui.onNodeWithTag("property_wizard_previous").assertHeightIsAtLeast(46.dp)
        capture("schrift-200-unten")
    }
}
