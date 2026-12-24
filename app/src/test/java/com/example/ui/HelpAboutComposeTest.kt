package com.example.ui

import androidx.activity.compose.setContent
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w390dp-h844dp-port-320dpi"
private const val TABLET = "w1280dp-h800dp-land-mdpi"
private const val TABLET_PORTRAIT = "w800dp-h1280dp-port-mdpi"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class HelpAboutComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]

    private fun openFromMore(title: String) {
        ui.onNodeWithTag("nav_item_more").performClick(); ui.waitForIdle()
        ui.onNodeWithTag("more_menu").performScrollToNode(hasTestTag("more_item_$title"))
        ui.onNodeWithTag("more_item_$title").performClick(); ui.waitForIdle()
    }
    private fun systemBack() {
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle()
    }
    private fun tap(tag: String) { ui.onNodeWithTag(tag).performScrollTo().performClick(); ui.waitForIdle() }
    private fun capture(name: String) = onView(isRoot()).captureRoboImage("build/reports/help-about/$name.png")
    private fun bounds(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    @Test fun searchMatchesAllWordsInQuestionAnswerAndTopic() {
        assertNull(searchHelp("  "))
        assertTrue(searchHelp("PAPIERKORB beleg")!!.any { it.id == "top_missing_receipt" })
        assertTrue(searchHelp("fahrtenbuch google")!!.any { it.id == "logbook_routes" })
        assertTrue(searchHelp("gibtesnicht").orEmpty().isEmpty())
    }

    @Test fun questionIdsAreUniqueAndEveryEarlierTopicIsStillThere() {
        val ids = (topHelpQuestions + helpSections.flatMap { it.questions }).map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(10, helpSections.size)
        assertEquals(19, helpSections.sumOf { it.questions.size })
    }

    @Test fun twoColumnsNeedRoomAlsoWithLargeFont() {
        assertFalse(usesTwoColumns(390f, 1f)); assertFalse(usesTwoColumns(707f, 1f))
        assertTrue(usesTwoColumns(1187f, 1f)); assertFalse(usesTwoColumns(1187f, 2f))
    }

    @Test fun phoneHelpSearchesExpandsAndKeepsStateWhenReturningFromAbout() {
        openFromMore("Hilfe & FAQ"); capture("handy-hilfe")
        val answer = topHelpQuestions.first().answer
        ui.onNodeWithText(answer).assertDoesNotExist()
        tap("faq_top_restore"); ui.onNodeWithText(answer).assertIsDisplayed()
        helpSections.forEach { ui.onNodeWithTag("help_section_${it.id}").performScrollTo().assertIsDisplayed() }

        tap("help_open_about"); ui.onNodeWithTag("about").assertIsDisplayed()
        systemBack()
        ui.onNodeWithTag("help_faq").assertIsDisplayed(); ui.onNodeWithText(answer).assertExists()

        ui.onNodeWithTag("help_search").performScrollTo().performTextInput("datev"); ui.waitForIdle()
        ui.onNodeWithTag("faq_tax_datev").assertIsDisplayed()
        ui.onNodeWithTag("help_backup_steps").assertDoesNotExist(); capture("handy-hilfe-suche")
        ui.onNodeWithTag("help_search").performTextReplacement("gibtesnicht")
        ui.onNodeWithTag("help_no_results").assertIsDisplayed()
        ui.onNodeWithContentDescription("Suche löschen").performClick()
        ui.onNodeWithTag("help_backup_steps").assertExists()
        systemBack(); ui.onNodeWithTag("more_menu").assertIsDisplayed()

        openFromMore("Hilfe & FAQ")
        ui.onNodeWithText(answer).assertDoesNotExist()
    }

    @Test fun linkedPagesReturnToWhereTheyWereOpened() {
        openFromMore("Hilfe & FAQ")
        listOf(1, 3).forEach {
            tap("help_backup_step_$it")
            ui.onNodeWithText("Datensicherung").assertIsDisplayed()
            ui.onNodeWithContentDescription("Zurück zur Hilfe").performClick()
            ui.onNodeWithTag("help_faq").assertIsDisplayed()
        }
        ui.onNodeWithTag("help_backup_step_2").assertHasNoClickAction()
        tap("help_open_about")
        tap("about_open_backup")
        ui.onNodeWithContentDescription("Zurück zu Über ImmoPilot").assertIsDisplayed(); systemBack()
        tap("about_open_settings")
        ui.onNodeWithTag("settings_overview").assertIsDisplayed(); systemBack()
        ui.onNodeWithTag("about_back").performClick()
        ui.onNodeWithTag("help_faq_back").performClick()
        ui.onNodeWithTag("more_menu").assertIsDisplayed()
        assertEquals(AppScreen.MORE, vm.currentScreen.value)
    }

    @Test fun phoneAboutShowsAllFacts() {
        openFromMore("Über ImmoPilot"); capture("handy-ueber")
        listOf("Version", com.example.BuildConfig.VERSION_NAME, "Lokal-first · Cloud optional", "Wichtiger Hinweis",
            "Datenschutz & Sicherheit", "App-Einstellungen", "Datensicherung").forEach { ui.onNodeWithText(it).assertExists() }
        ui.onNodeWithTag("about_back").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
    }

    @Test @Config(qualifiers = TABLET)
    fun tabletUsesTwoColumnsOverTheFullWidth() {
        openFromMore("Hilfe & FAQ"); capture("tablet-hilfe")
        assertTrue(bounds("help_backup_steps").left > bounds("help_search").right)
        assertEquals(1280f - 24f, bounds("help_backup_steps").right, 1f)
        assertEquals(bounds("help_search").left, bounds("app_header").left, 1f)
        tap("help_open_about"); capture("tablet-ueber")
        assertTrue(bounds("about_open_settings").left > 640f)
    }

    @Test @Config(qualifiers = TABLET_PORTRAIT)
    fun tabletPortraitStaysInOneColumn() {
        openFromMore("Hilfe & FAQ"); capture("tablet-hoch-hilfe")
        assertTrue(bounds("help_backup_steps").top > bounds("help_search").bottom)
    }

    @Test fun openHelpPathSurvivesRotationToTablet() {
        openFromMore("Hilfe & FAQ"); tap("faq_top_restore"); tap("help_open_about")
        RuntimeEnvironment.setQualifiers("+$TABLET")
        ui.activityRule.scenario.recreate(); ui.waitForIdle()
        ui.onNodeWithTag("about").assertIsDisplayed(); systemBack()
        ui.onNodeWithText(topHelpQuestions.first().answer).assertIsDisplayed()
    }

    @Test @Config(qualifiers = "+night") fun darkModeRenders() = renderPages("dunkel", 1f)
    @Test @Config(qualifiers = "w320dp-h640dp-port-320dpi") fun largestFontRenders() = renderPages("schrift-200", 2f)

    private fun renderPages(name: String, fontScale: Float) {
        listOf("hilfe", "ueber").forEach { page ->
            ui.runOnUiThread {
                ui.activity.setContent {
                    MyApplicationTheme {
                        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                            androidx.compose.foundation.layout.Column {
                                AppHeader(tablet = false)
                                if (page == "hilfe") HelpFaqScreen({}, {}, {}) else AboutImmoPilotScreen({}, {}, {})
                            }
                        }
                    }
                }
            }
            ui.waitForIdle()
            ui.onNodeWithTag(if (page == "hilfe") "help_faq" else "about").assertIsDisplayed()
            capture("$name-$page")
        }
    }
}
