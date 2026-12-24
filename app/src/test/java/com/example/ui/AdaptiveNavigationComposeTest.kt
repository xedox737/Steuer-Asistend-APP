package com.example.ui

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w390dp-h844dp-port-420dpi"
private const val PHONE_LANDSCAPE = "w844dp-h390dp-land-420dpi"
private const val TABLET = "w1280dp-h800dp-land-mdpi"
private const val TABLET_PORTRAIT = "w800dp-h1280dp-port-mdpi"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class AdaptiveNavigationComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]

    private fun assertBottomBar() {
        ui.onNodeWithTag("bottom_navigation").assertIsDisplayed()
        ui.onNodeWithTag("navigation_rail").assertDoesNotExist()
    }
    private fun assertRail() {
        ui.onNodeWithTag("navigation_rail").assertIsDisplayed()
        ui.onNodeWithTag("bottom_navigation").assertDoesNotExist()
    }
    private fun click(screen: AppScreen) {
        ui.onNodeWithTag("nav_item_${screen.name.lowercase()}").performClick()
        ui.waitForIdle()
    }
    private fun assertEveryDestinationWorks() {
        PRIMARY_NAVIGATION_SCREENS.forEach { destination ->
            click(destination)
            assertEquals(destination, vm.currentScreen.value)
            PRIMARY_NAVIGATION_SCREENS.forEach {
                val item = ui.onNodeWithTag("nav_item_${it.name.lowercase()}").assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                if (it == destination) item.assertIsSelected() else item.assertIsNotSelected()
            }
            if (destination != AppScreen.DASHBOARD) {
                ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
                assertEquals(AppScreen.DASHBOARD, vm.currentScreen.value)
            }
        }
    }
    private fun capture(name: String) = onView(isRoot()).captureRoboImage("build/reports/adaptive-navigation/$name.png")

    @Test fun railNeedsTabletWidthAndEnoughHeight() {
        assertFalse(usesNavigationRail(390, 844))
        assertFalse(usesNavigationRail(844, 390))
        assertFalse(usesNavigationRail(599, 900))
        assertTrue(usesNavigationRail(600, 960))
        assertTrue(usesNavigationRail(1280, 800))
    }

    @Test fun labelsKeepTemplateSizeAndOnlyShrinkWhenTheyWouldBeCutOff() {
        assertEquals(12f, navigationLabelSize(76f, 1f), 0f)
        assertEquals(12f, navigationLabelSize(76f, 1.15f), 0f)
        assertEquals(12f * 76f / 64f, navigationLabelSize(76f, 2f) * 2f, 0.01f)
    }

    @Test fun phoneKeepsBottomBar() { assertBottomBar(); assertEveryDestinationWorks(); click(AppScreen.MORE); capture("handy") }

    @Test @Config(qualifiers = PHONE_LANDSCAPE)
    fun phoneLandscapeKeepsBottomBar() { assertBottomBar(); assertEveryDestinationWorks() }

    @Test @Config(qualifiers = TABLET)
    fun tabletUsesRailLeftOfHeaderAndContent() {
        assertRail(); assertEveryDestinationWorks(); click(AppScreen.MORE); capture("tablet-quer")
        val rail = ui.onNodeWithTag("navigation_rail").fetchSemanticsNode().boundsInRoot
        assertEquals(0f, rail.left, 0f)
        assertEquals(93f, rail.width, 1f)
        assertTrue(ui.onNodeWithText("ImmoPilot").fetchSemanticsNode().boundsInRoot.left > rail.right)
        assertTrue(ui.onNodeWithTag("more_menu").fetchSemanticsNode().boundsInRoot.left >= rail.right)
    }

    @Test @Config(qualifiers = TABLET_PORTRAIT)
    fun tabletPortraitUsesRail() { assertRail(); assertEveryDestinationWorks(); click(AppScreen.DASHBOARD); capture("tablet-hoch") }

    @Test fun openSubPageSurvivesSwitchFromBottomBarToRailAndBack() {
        click(AppScreen.MORE)
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_App-Einstellungen"))
        ui.onNodeWithTag("more_item_App-Einstellungen").performClick()
        ui.onNodeWithTag("settings_overview").assertIsDisplayed()

        RuntimeEnvironment.setQualifiers("+$TABLET")
        ui.activityRule.scenario.recreate(); ui.waitForIdle()
        assertRail(); ui.onNodeWithTag("settings_overview").assertIsDisplayed()

        RuntimeEnvironment.setQualifiers("+$PHONE")
        ui.activityRule.scenario.recreate(); ui.waitForIdle()
        assertBottomBar(); ui.onNodeWithTag("settings_overview").assertIsDisplayed()
        assertEquals(AppScreen.MORE, vm.currentScreen.value)
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi")
    fun largestFontKeepsAllLabelsInsideTheirSlots() = assertLabelsFit("schrift-200")

    @Test @Config(qualifiers = "w844dp-h640dp-land-320dpi")
    fun largestFontKeepsAllLabelsInsideWideSlots() = assertLabelsFit("schrift-200-quer")

    private fun assertLabelsFit(name: String) {
        ui.runOnUiThread {
            ui.activity.setContent {
                MyApplicationTheme {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                        Column { PrimaryBottomBar(AppScreen.PROPERTIES) {}; Row { PrimaryNavigationRail(AppScreen.PROPERTIES) {} } }
                    }
                }
            }
        }
        ui.waitForIdle()
        capture(name)
        listOf("Start", "Belege", "Scannen", "Immobilien", "Mehr").forEach { label ->
            val texts = ui.onAllNodesWithText(label, useUnmergedTree = true)
            assertEquals("$label in Leiste unten und links", 2, texts.fetchSemanticsNodes().size)
            repeat(2) { index ->
                val node = texts[index].fetchSemanticsNode()
                val layouts = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
                val layout = layouts.single()
                // didOverflowWidth vergleicht hier mit der Feldbreite; entscheidend sind die gezeichneten Maße.
                assertTrue("$label $index ist seitlich abgeschnitten",
                    layout.getLineRight(0) - layout.getLineLeft(0) <= node.size.width + 0.5f)
                assertTrue("$label $index ist in der Höhe abgeschnitten",
                    layout.multiParagraph.height <= node.size.height + 0.5f)
                val slot = node.parent!!.boundsInRoot
                val top = node.positionInRoot
                assertTrue("$label $index ragt aus seinem Platz",
                    top.x >= slot.left && top.x + node.size.width <= slot.right && top.y + node.size.height <= slot.bottom)
            }
        }
    }
}
