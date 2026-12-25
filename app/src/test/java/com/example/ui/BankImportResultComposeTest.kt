package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import com.example.MainActivity
import com.example.data.AppDatabase
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.nio.charset.Charset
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

/** Ein Import endet immer mit einer sichtbaren Meldung, auch wenn er scheitert. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-port-320dpi")
class BankImportResultComposeTest {
    @get:Rule(order = 0) val isolation = IsolatedAndroidApplicationRule()
    @get:Rule(order = 1) val database = IsolatedAppDatabaseRule()
    @get:Rule(order = 2) val ui = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(ui.activity)[ReceiptViewModel::class.java]
    private val db get() = AppDatabase.getDatabase(ui.activity.application as Application, CoroutineScope(Dispatchers.IO))

    private fun import(name: String, bytes: ByteArray) {
        val file = File(ui.activity.cacheDir, name).apply { writeBytes(bytes) }
        ui.runOnIdle { vm.importBankFile(Uri.fromFile(file)) }
        ui.waitUntilAndroidState(15_000) { ui.onAllNodesWithTag("bank_import_result").fetchSemanticsNodes().isNotEmpty() }
    }
    private fun close() { ui.onNodeWithText("Schließen").performClick(); ui.waitForIdle(); ui.onNodeWithTag("bank_import_result").assertDoesNotExist() }

    @Test fun failureAndSuccessAreShownAndSecondImportAddsNothing() {
        ui.runOnIdle { vm.setScreen(AppScreen.BANK) }; ui.waitForIdle()
        import("Auszug.pdf", "%PDF-1.7".toByteArray())
        ui.onNodeWithText("Import fehlgeschlagen").assertIsDisplayed(); ui.onNodeWithText("PDF-Datei", substring = true).assertIsDisplayed()
        onView(isRoot()).inRoot(isDialog()).captureRoboImage("build/reports/bank-import/handy-fehler.png")
        close()
        val csv = ("Auftragskonto;Buchungstag;Valutadatum;Verwendungszweck;Beguenstigter/Zahlungspflichtiger;Kontonummer/IBAN;Betrag;Waehrung;Info\n" +
            "DE02120300000000202051;01.12.26;01.12.26;Miete;Jörg Müller;DE89370400440532013000;950,00;EUR;Umsatz gebucht\n").toByteArray(Charset.forName("windows-1252"))
        import("umsaetze.csv", csv)
        ui.onNodeWithText("Import abgeschlossen").assertIsDisplayed(); ui.onNodeWithText("1 neu", substring = true).assertIsDisplayed(); close()
        import("umsaetze-2.csv", csv); ui.onNodeWithText("0 neu • 1 Dubletten", substring = true).assertIsDisplayed(); close()
        val saved = runBlocking { db.bankDao().getAllTransactions() }.single()
        assertEquals("Jörg Müller", saved.counterparty); assertEquals("2026-12-01", saved.bookingDate)
    }
}
