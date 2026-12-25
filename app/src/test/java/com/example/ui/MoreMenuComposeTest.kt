package com.example.ui

import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.OfflineBackupHistory
import com.example.ui.theme.ImmoPalette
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
@Config(sdk = [35], qualifiers = "w393dp-h852dp-420dpi")
class MoreMenuComposeTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    // Kennungen der Einträge; die letzte Gruppe hat nach Vorlage keine Überschrift.
    private val groups = linkedMapOf(
        "Finanzen" to listOf("Bank & Kontoauszüge", "Einnahmen & Ausgaben", "Mieteingänge"),
        "Steuern" to listOf("Steuerliche Übersicht", "AfA Gebäude", "Sanierungs-Monitor", "DATEV Export"),
        "Verwaltung" to listOf("Dokumentenakte", "Fahrtenbuch"),
        "App" to listOf("Gelernte Regeln", "Backup & Cloud", "Hilfe & FAQ", "Über ImmoPilot", "App-Einstellungen")
    )
    private val success = ImmoPalette.OnGreenContainer
    private val info = ImmoPalette.OnBlueContainer
    private val warning = ImmoPalette.OnOrangeContainer
    private val neutral = ImmoPalette.InkMuted
    private val iconColors = mapOf(
        "Bank & Kontoauszüge" to success, "Einnahmen & Ausgaben" to success, "Mieteingänge" to success,
        "Steuerliche Übersicht" to warning, "AfA Gebäude" to success, "Sanierungs-Monitor" to warning, "DATEV Export" to success,
        "Dokumentenakte" to info, "Fahrtenbuch" to info,
        "Gelernte Regeln" to ImmoPalette.OnPurpleContainer, "Backup & Cloud" to warning,
        "Hilfe & FAQ" to info, "Über ImmoPilot" to neutral, "App-Einstellungen" to neutral
    )
    private fun openMore() { ui.onNodeWithTag("nav_item_more").performClick(); ui.waitForIdle() }
    private fun menu() = ui.onNodeWithTag("more_menu")
    private fun click(title: String) {
        menu().performScrollToNode(hasTestTag("more_item_$title"))
        ui.onNodeWithTag("more_item_$title").performClick()
    }
    private fun shell() {
        ui.onNodeWithText("ImmoPilot").assertIsDisplayed()
        ui.onNodeWithTag("bottom_navigation").assertIsDisplayed()
    }
    private fun systemBack() { ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
    private fun assertMenu() { assertEquals(AppScreen.MORE, vm.currentScreen.value); menu().assertExists(); shell() }

    private fun capture(name: String): Set<String> {
        ui.runOnIdle {
            fun redraw(view: android.view.View) {
                if (view.javaClass.name == "androidx.compose.ui.platform.AndroidComposeView") {
                    view.javaClass.getMethod("invalidateDescendants").invoke(view)
                }
                view.requestLayout(); view.invalidate()
                if (view is android.view.ViewGroup) for (i in 0 until view.childCount) redraw(view.getChildAt(i))
            }
            redraw(ui.activity.window.decorView)
        }
        ui.mainClock.advanceTimeBy(300); ui.waitForIdle()
        val path = "build/reports/more-menu/$name.png"
        onView(isRoot()).captureRoboImage(path)
        val bitmap = android.graphics.BitmapFactory.decodeFile(path)
        val navTop = ui.onNodeWithTag("bottom_navigation").fetchSemanticsNode().boundsInRoot.top
        val checked = mutableSetOf<String>()
        iconColors.forEach { (title, color) ->
            val node = ui.onAllNodesWithTag("more_item_$title").fetchSemanticsNodes().singleOrNull()
            if (node != null && ui.onNodeWithTag("more_item_$title").isDisplayed() && node.boundsInRoot.width > 0 && node.boundsInRoot.height > 0 &&
                node.boundsInRoot.top >= menu().fetchSemanticsNode().boundsInRoot.top && node.boundsInRoot.bottom <= navTop) {
                val bounds = node.boundsInRoot
                val expected = color.toArgb()
                var matching = 0
                for (y in bounds.top.toInt().coerceAtLeast(0) until bounds.bottom.toInt().coerceAtMost(bitmap.height)) {
                    // Nur die 36 dp breite Symbolkachel am Zeilenanfang.
                    for (x in bounds.left.toInt().coerceAtLeast(0) until (bounds.left + 36 * ui.activity.resources.displayMetrics.density).toInt()) {
                        val actual = bitmap.getPixel(x, y)
                        if (listOf(android.graphics.Color.red(actual) - android.graphics.Color.red(expected),
                                android.graphics.Color.green(actual) - android.graphics.Color.green(expected),
                                android.graphics.Color.blue(actual) - android.graphics.Color.blue(expected)).all { kotlin.math.abs(it) < 12 }) matching++
                    }
                }
                assertTrue("$title must retain its colored icon in the screenshot", matching > 3)
                checked += title
            }
        }
        bitmap.recycle()
        return checked
    }

    @Test fun taskGroupsOrderMembershipWidthsAndColoredIconsMatchTheRequestedMenu() {
        openMore()
        var commonLeft: Float? = null
        var commonRight: Float? = null
        groups.entries.forEachIndexed { index, (group, entries) ->
            menu().performScrollToIndex(index)
            val card = ui.onNodeWithTag("more_group_$group").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            if (commonLeft == null) { commonLeft = card.left; commonRight = card.right }
            assertEquals(commonLeft!!, card.left, .5f); assertEquals(commonRight!!, card.right, .5f)
            if (index < groups.size - 1) {
                val next = groups.keys.elementAt(index + 1)
                val nextCard = ui.onNodeWithTag("more_group_$next").fetchSemanticsNode().boundsInRoot
                assertTrue("$group must precede $next", card.bottom <= nextCard.top)
            }
            entries.forEach { title ->
                ui.onNode(hasTestTag("more_item_$title") and hasAnyAncestor(hasTestTag("more_group_$group"))).assertExists()
            }
        }
        ui.onNodeWithText("Immobilien verwalten").assertDoesNotExist()
        ui.onNodeWithText("Objekte & Steuern").assertDoesNotExist()
        menu().performScrollToIndex(0); shell()
        val colored = capture("393-overview").toMutableSet()
        menu().performScrollToNode(hasTestTag("more_item_App-Einstellungen")); shell()
        colored += capture("393-end")
        assertEquals("Scroll screenshots must cover all colored icons", iconColors.keys, colored)
    }

    @Test fun existingExternalDestinationsAndDatevEntryRemainUnchanged() {
        openMore()
        listOf("Bank & Kontoauszüge" to AppScreen.BANK, "Einnahmen & Ausgaben" to AppScreen.LEDGER,
            "Mieteingänge" to AppScreen.RENT_OVERVIEW, "Steuerliche Übersicht" to AppScreen.TAX_CALCULATOR,
            "DATEV Export" to AppScreen.DATEV_EXPORT, "Dokumentenakte" to AppScreen.DOCUMENTS,
            "Fahrtenbuch" to AppScreen.LOGBOOK).forEach { (title, target) ->
            click(title); ui.waitForIdle(); assertEquals(title, target, vm.currentScreen.value); shell()
            openMore(); assertMenu()
        }
    }

    // Sub-pages inside the More LazyColumn start at their top, so content further down
    // must be scrolled into the composed window before it can be asserted or clicked.
    private fun scrollMenuTo(matcher: SemanticsMatcher) {
        if (ui.onAllNodesWithTag("more_menu").fetchSemanticsNodes().isNotEmpty()) menu().performScrollToNode(matcher)
    }

    private fun internalPages(back: Boolean) {
        openMore()
        listOf("AfA Gebäude" to "Gebäude abschreiben", "Sanierungs-Monitor" to "Sanierung & Prüfung",
            "Gelernte Regeln" to "Gelerntes KI-Wissen", "Backup & Cloud" to "Datensicherung").forEach { (title, content) ->
            val groupIndex = groups.values.indexOfFirst { title in it }
            menu().performScrollToIndex(groupIndex)
            val entryTag = "more_item_$title"
            menu().performScrollToNode(hasTestTag(entryTag))
            val entry = ui.onNodeWithTag(entryTag).assertIsDisplayed()
            val entryTop = entry.fetchSemanticsNode().boundsInRoot.top
            entry.performClick()
            if (title == "Backup & Cloud") ui.onNodeWithContentDescription("Zurück zu Mehr").assertIsDisplayed()
            scrollMenuTo(hasText(content))
            ui.onNodeWithText(content).assertExists(); shell()
            assertEquals("Internal pages keep the existing More route", AppScreen.MORE, vm.currentScreen.value)
            if (back) systemBack()
            else if (title == "AfA Gebäude") ui.onNodeWithContentDescription("Zurück").performClick()
            else if (title == "Sanierungs-Monitor") ui.onNodeWithContentDescription("Zurück").performClick()
            else if (title == "Backup & Cloud") ui.onNodeWithContentDescription("Zurück zu Mehr").performClick()
            else ui.onNodeWithContentDescription("Zurück").performClick()
            assertMenu()
            assertEquals(
                "$title must return to the same menu position",
                entryTop,
                entry.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top,
                1f
            )
        }
        systemBack()
        assertEquals("Internal pages must not add duplicate main backstack entries", AppScreen.DASHBOARD, vm.currentScreen.value)
    }
    @Test fun backupHistoryOnlyOpensVerifiedArchivesAndRequiresPassword() {
        fun id() = java.util.UUID.randomUUID().toString()
        openMore()
        click("Backup & Cloud")
        val controller = vm.offlineBackupControllerForUi()
        ui.waitUntil(15000) { controller.state.value.loaded && !controller.state.value.busy }
        val history = OfflineBackupHistory(vm.getApplication())
        val now = java.time.LocalDate.now().atTime(3, 20).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val success = OfflineBackupHistory.Event(id(), OfflineBackupHistory.Kind.FULL, OfflineBackupHistory.Outcome.VERIFIED,
            now, 587000, null, OfflineBackupHistory.Origin.AUTOMATIC, id(), "content://synthetic/document/full", 2, 10)
        history.record(success.copy(operationId = id(), timeMillis = now - 86400000))
        history.record(OfflineBackupHistory.Event(id(), OfflineBackupHistory.Kind.FULL, OfflineBackupHistory.Outcome.FAILED,
            now - 7200000, failure = OfflineBackupHistory.Failure.STORAGE, origin = OfflineBackupHistory.Origin.MANUAL))
        history.record(success)
        assertEquals(3, history.load().recent.size)
        val reload = requireNotNull(controller.reload())
        ui.waitUntil(15000) { reload.isCompleted }
        assertEquals(3, controller.state.value.history?.recent?.size)
        ui.onNodeWithTag("backup_restore").performScrollTo().assertIsEnabled().performClick()
        ui.onNodeWithText("Lokal").assertIsDisplayed()
        ui.mainClock.advanceTimeBy(400)
        onView(isRoot()).captureRoboImage("build/reports/backup-screens/14-Wiederherstellen.png")
        ui.onNodeWithText("Fehlgeschlagen", substring = true).assertHasNoClickAction()
        ui.onNodeWithText("Heute").assertIsDisplayed()
        ui.onNodeWithText("Gestern").assertExists()
        ui.onAllNodesWithText("03:20 Uhr")[0].performClick()
        // Bound the text-input dialog in Robolectric as in OfflineBackupPickerComposeTest.
        ui.mainClock.advanceTimeByFrame()
        ui.runOnUiThread {
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            assertTrue(dialog.isShowing)
            val density = ui.activity.resources.displayMetrics.density
            dialog.window!!.setLayout((360 * density).toInt(), (700 * density).toInt())
        }
        ui.onNodeWithTag("offline_restore_password").assertExists()
        ui.onNodeWithTag("offline_restore_replace_confirm").assertDoesNotExist()
        ui.onNodeWithText("Abbrechen").performClick()
        ui.onNodeWithText("Heute").assertIsDisplayed()
    }

    @Test fun backupDashboardKeepsLocalAndCloudSeparateAndReturnsToPreviousPage() {
        openMore()
        click("Backup & Cloud")
        ui.waitUntil(15_000) { vm.offlineBackupControllerForUi().state.value.loaded }
        fun shot(name: String) {
            ui.mainClock.advanceTimeBy(400)
            ui.waitForIdle()
            onView(isRoot()).captureRoboImage("build/reports/backup-screens/$name.png")
        }
        fun tap(tag: String) = ui.onNodeWithTag(tag).performScrollTo().performClick()
        ui.onNodeWithText("Datensicherung").assertIsDisplayed()
        ui.onNodeWithTag("connect_drive_button").assertDoesNotExist()
        shot("01-Bestand")
        tap("backup_inventory")
        ui.onNodeWithText("Datenintegrität").assertIsDisplayed()
        systemBack()
        ui.onNodeWithText("Datensicherung").assertIsDisplayed()
        tap("backup_settings")
        ui.onNodeWithTag("offline_backup_password_setup").assertExists()
        ui.onNodeWithText("Technische Details").assertDoesNotExist()
        shot("02-Einstellungen")
        ui.onNodeWithText("Akku & Hintergrund").performScrollTo().performClick()
        shot("15-Hintergrund")
        tap("backup_back")
        tap("offline_backup_legacy_options")
        shot("16-ZIP")
        tap("backup_back")
        tap("backup_back")
        ui.onNodeWithTag("backup_history").assertDoesNotExist()
        ui.onNodeWithText("Sicherungsverlauf").assertDoesNotExist()
        tap("backup_restore")
        ui.onNodeWithText("Sicherung wiederherstellen").assertIsDisplayed()
        ui.onNodeWithText("Lokal").assertIsDisplayed()
        ui.onNodeWithText("Sicherungsdatei auswählen").assertIsDisplayed()
        shot("03-Historie")
        ui.onNodeWithText("Ältere ZIP-Sicherung öffnen").performScrollTo().performClick()
        ui.onNodeWithTag("offline_backup_import").assertExists()
        tap("backup_back")
        ui.onNodeWithText("Google Drive").performScrollTo().performClick()
        ui.onNodeWithText("Verfügbare Sicherungen").assertIsDisplayed()
        ui.onNodeWithText("Lokal").performClick()
        ui.onNodeWithTag("offline_backup_restore_inspect").assertExists()
        systemBack()
        tap("backup_settings")
        tap("backup_details")
        ui.onNodeWithText("Prüfergebnis").performScrollTo().assertIsDisplayed()
        shot("04-Integritaet")
        tap("backup_back")
        tap("backup_back")
        tap("backup_local")
        shot("05-Zeitplan")
        tap("backup_back")
        tap("backup_drive")
        ui.onNodeWithText("Google Drive verbinden").assertIsDisplayed()
        ui.onNodeWithTag("offline_backup_export").assertDoesNotExist()
        val rejected = com.example.api.NativeDriveSignIn.failure(0, 10)
        ui.runOnIdle { vm.completeNativeDriveSignIn(vm.nativeDriveSignInSession(), rejected) }
        ui.onNodeWithTag("drive_login_status").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText(rejected.message).assertIsDisplayed()
        shot("06-Verbindung")
        ui.onNodeWithTag("drive_advanced").performScrollTo()
        shot("07-Drive")
        tap("drive_advanced")
        ui.onNodeWithTag("drive_advanced").performScrollTo()
        ui.onNodeWithTag("google_drive_diagnose_card").performScrollTo()
        shot("08-Diagnose")
        ui.onNodeWithText("Cloud-Sicherungsverlauf").performScrollTo().performClick()
        ui.onNodeWithText("Verfügbare Sicherungen").assertIsDisplayed()
        shot("09-Cloudverlauf")
        tap("backup_back")
        ui.onNodeWithText("Google Drive verbinden").assertIsDisplayed()
        systemBack()
        ui.onNodeWithText("Datensicherung").assertIsDisplayed()
        systemBack()
        assertMenu()
    }

    @Test fun internalPagesReturnToMoreByAndroidBack() = internalPages(true)
    @Test fun internalPagesReturnToMoreByTheirVisibleBackAction() = internalPages(false)


    @Test fun helpAndAboutAreReachableFromMoreAndReturnCleanly() {
        openMore(); click("Hilfe & FAQ")
        ui.onNodeWithTag("help_faq").assertIsDisplayed()
        ui.onNodeWithText("Antworten, Anleitungen und Unterstützung").assertIsDisplayed()
        ui.onNodeWithText("Erste Schritte").assertExists()
        shell()
        systemBack(); assertMenu()

        click("Über ImmoPilot")
        ui.onNodeWithTag("about").assertIsDisplayed()
        ui.onNodeWithText("App-Informationen und wichtige Hinweise").assertIsDisplayed()
        ui.onNodeWithText("Datenhaltung").assertExists()
        shell()
        ui.onNodeWithTag("about_back").performClick()
        assertMenu()
    }

    @Test fun settingsPageAndDirectPropertiesBottomNavigationRemainReachable() {
        openMore(); click("App-Einstellungen")
        ui.onNodeWithTag("settings_overview").assertIsDisplayed(); shell()
        systemBack(); assertMenu()
        ui.onNodeWithTag("nav_item_properties").performClick()
        assertEquals(AppScreen.PROPERTIES, vm.currentScreen.value)
        ui.onNodeWithTag("properties_overview").assertIsDisplayed(); shell()
    }
}
