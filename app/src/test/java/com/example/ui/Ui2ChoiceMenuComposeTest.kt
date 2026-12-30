package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Standard der Auswahlmenüs: aufklappen direkt unter dem Feld, immer nur eines offen, „Zurück“ schließt zuerst das Menü. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-420dpi")
class Ui2ChoiceMenuComposeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private var category by mutableStateOf<String?>(null)
    private var unit by mutableStateOf("fehlt")
    private var property by mutableStateOf("a")

    @Composable private fun Fields() = Column(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Ui2PropertyPicker(if (property == "a") "Haus A" else "Haus B", "2 Einheiten", listOf("a" to "Haus A", "b" to "Haus B"), property, "property") { property = it }
        Ui2Dropdown("Kategorie", category, listOf("Miete", "Kaution"), { it }, "category", Ui2MenuIcons.category) { category = it }
        Ui2Dropdown("Einheit", unit.takeIf { it != "fehlt" }, listOf("WE01", "WE02"), { it }, "unit", Ui2MenuIcons.unit,
            title = if (unit == "fehlt") "Einheit nicht mehr vorhanden" else unit) { unit = it }
        Ui2Dropdown("Mieter", null, emptyList<String>(), { it }, "tenant", Ui2MenuIcons.person) {}
    }
    private fun show(dark: Boolean = false, scale: Float = 1f, dialog: Boolean = false) = ui.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
            MyApplicationTheme(darkTheme = dark) {
                if (dialog) AlertDialog({}, { Button({}) { Text("Speichern") } }, text = { Fields() }) else Fields()
            }
        }
    }
    private fun back() = ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
    private fun bounds(tag: String) = ui.onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun verify(name: String) {
        ui.onNodeWithTag("category").assertTextContains("Bitte wählen").assertHeightIsAtLeast(48.dp).performClick(); ui.waitForIdle()
        ui.onRoot().captureRoboImage("build/reports/choice-menu/$name.png")
        val gap = bounds("category_choices").top - bounds("category").bottom
        assertTrue("Abstand $gap", gap >= 0.dp && gap <= 2.dp)
        assertTrue("Der Inhalt darunter rückt nach unten", bounds("unit").top >= bounds("category_choices").bottom)
        ui.onNodeWithTag("property").performClick()
        ui.onNodeWithTag("category_choices").assertDoesNotExist(); ui.onNodeWithTag("property_choices").assertExists()
        ui.onNodeWithTag("property").performClick(); ui.onNodeWithTag("property_choices").assertDoesNotExist()
        ui.onNodeWithTag("category").performClick(); ui.onNodeWithText("Kaution").performClick()
        ui.onNodeWithTag("category_choices").assertDoesNotExist(); ui.onNodeWithTag("category").assertTextContains("Kaution")
        assertEquals("Kaution", category)
        ui.onNodeWithTag("tenant").assertIsNotEnabled()
    }

    @Test fun phone() { show(); verify("handy") }
    @Test fun phoneDark() { show(dark = true); verify("handy-dunkel") }
    @Test @Config(qualifiers = "w360dp-h1400dp-320dpi") fun smallPhoneLargeFont() { show(scale = 1.6f); verify("klein-grosse-schrift") }
    @Test @Config(qualifiers = "w1280dp-h800dp-land-160dpi") fun tablet() { show(); verify("tablet") }

    @Test fun backClosesTheMenuAndKeepsTheStoredValue() {
        show(); ui.onNodeWithTag("unit").assertTextContains("Einheit nicht mehr vorhanden").performClick()
        ui.onAllNodes(isSelectable() and isSelected()).assertCountEquals(0)
        back(); ui.onNodeWithTag("unit_choices").assertDoesNotExist(); assertFalse(ui.activity.isFinishing); assertEquals("fehlt", unit)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.LEGACY) fun backInsideADialogClosesOnlyTheMenu() {
        show(dialog = true); ui.onNodeWithTag("unit").performClick(); ui.onNodeWithTag("unit_choices").assertExists()
        ui.runOnIdle { (org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithTag("unit_choices").assertDoesNotExist(); ui.onNodeWithText("Speichern").assertExists()
    }
}
