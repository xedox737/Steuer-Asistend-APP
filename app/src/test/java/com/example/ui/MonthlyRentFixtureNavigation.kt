package com.example.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import java.time.YearMonth
import kotlin.math.abs

/** Select the fixture's month through the real UI, independently of today's month/year. */
internal fun ComposeTestRule.selectMonthlyRentFixtureMonth(target: YearMonth) {
    val shown = onNodeWithTag("units_month").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
    val delta = target.year - shown.takeLast(4).toInt()
    onNodeWithTag("units_month").performClick(); waitForIdle()
    repeat(abs(delta)) { onNodeWithContentDescription(if (delta < 0) "Vorheriges Jahr" else "Nächstes Jahr").performClick() }
    onNodeWithContentDescription(monthLabel(target)).performClick(); waitForIdle()
    onNodeWithTag("units_month").assertTextContains(monthLabel(target))
}
