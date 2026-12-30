package com.example.app.gehirn

import com.example.app.Gefahrenstufe
import com.example.app.belege.BelegKategorien
import com.example.ui.ReceiptCategories
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class GehirnTest {
    private val speicher = object : GehirnSpeicher {
        val werte = mutableMapOf<String, GehirnEintrag>()
        override fun aendern(aussteller: String, aenderung: (GehirnEintrag?) -> GehirnEintrag?) {
            val key = aussteller.trim().lowercase(); aenderung(werte[key]).let { if (it == null) werte.remove(key) else werte[key] = it }
        }
    }
    private val heute = { LocalDate.of(2026, 12, 29) }
    private val eintrag get() = speicher.werte["probe"]
    private fun lerne(haupt: String, unter: String = "", name: String = "Probe", konto: String = "4830", zaehlen: Boolean = true) =
        runBlocking { GehirnLernen(speicher, heute).ausfuehren(GehirnLernen.Eingabe(name, haupt, unter, konto, zaehlen = zaehlen)) }
    private fun entscheide(stimmt: Boolean) = runBlocking { GehirnEntscheiden(speicher, heute).ausfuehren(GehirnEntscheiden.Eingabe("Probe", stimmt)) }
    private fun speichere(eintrag: GehirnEintrag, neu: Boolean = false) = runBlocking { GehirnSpeichern(speicher, heute).ausfuehren(GehirnSpeichern.Eingabe(eintrag, neu)) }

    @Test fun onlyRepetitionMakesKnowledgeCertain() {
        lerne("A"); assertEquals(GehirnStand.PRUEFEN, eintrag!!.stand); assertEquals("2026-12-29", eintrag!!.zuletzt)
        lerne("A"); assertEquals(GehirnStand.SICHER, eintrag!!.stand)
        // Eine andere Kategorie ist ein neuer Vorschlag und erbt die alte Sicherheit nicht.
        lerne("B"); assertEquals("B" to 1, eintrag!!.hauptkategorie to eintrag!!.count); assertEquals(GehirnStand.PRUEFEN, eintrag!!.stand)
    }

    @Test fun nothingIsLearnedWithoutVendorOrCategory() {
        lerne(""); lerne("A", name = " "); lerne("A", name = "Unbekannter Händler"); assertTrue(speicher.werte.isEmpty())
    }

    @Test fun editingOtherFieldsDoesNotCountAsConfirmation() {
        lerne("A", zaehlen = false); assertNull(eintrag)
        lerne("A"); lerne("A", konto = "4970", zaehlen = false); assertEquals(1 to "4970", eintrag!!.count to eintrag!!.kontoNr)
        lerne("B", zaehlen = false); assertEquals("A", eintrag!!.hauptkategorie)
    }

    @Test fun decisionIsKeptUntilAnotherCategoryIsUsed() {
        lerne("A"); entscheide(false); assertEquals(GehirnStand.KEIN_VORSCHLAG, eintrag!!.stand)
        lerne("A"); assertEquals(GehirnStand.KEIN_VORSCHLAG, eintrag!!.stand)
        lerne("B"); assertEquals(GehirnStand.PRUEFEN, eintrag!!.stand)
        entscheide(true); assertEquals(GehirnStand.SICHER, eintrag!!.stand)
    }

    @Test fun ownRuleIsNeverChangedByLearning() {
        lerne("A"); lerne("A")
        assertNull(speichere(eintrag!!.copy(hauptkategorie = "R", eigene = true, propertyId = "haus-a")))
        val regel = eintrag!!; lerne("B"); lerne("B"); entscheide(false); assertEquals(regel, eintrag)
        assertEquals(GehirnStand.REGEL, regel.stand); assertEquals("haus-a", regel.propertyId)
        assertEquals("Für „Probe“ gibt es schon eine feste Regel.", speichere(regel.copy(hauptkategorie = "C"), neu = true)); assertEquals(regel, eintrag)
        assertNotNull(speichere(regel.copy(aussteller = " "))); assertNotNull(speichere(regel.copy(hauptkategorie = "")))
    }

    @Test fun savingByHandIsCertainAndForgettingIsCritical() {
        lerne("A"); assertNull(speichere(eintrag!!.copy(hauptkategorie = "B"))); assertEquals(GehirnStand.SICHER, eintrag!!.stand)
        val vergessen = GehirnVergessen(speicher); assertEquals(Gefahrenstufe.KRITISCH, vergessen.stufe)
        runBlocking { vergessen.ausfuehren(setOf("Probe")) }; assertNull(eintrag)
    }

    /** Die Liste verspricht nur, was die Erkennung wirklich kann, und umgekehrt fehlt kein erkannter Begriff. */
    @Test fun deliveredKnowledgeMatchesTheRecognition() {
        assertEquals(Vorwissen.belege.size, Vorwissen.belege.map { it.id }.distinct().size)
        Vorwissen.belege.forEach { wissen ->
            val kategorie = wissen.hauptkategorie to wissen.unterkategorie
            assertTrue(wissen.id, wissen.unterkategorie in ReceiptCategories.subCategoriesMap.getValue(wissen.hauptkategorie))
            assertTrue(wissen.id, wissen.beispiele.isNotEmpty()); assertEquals(wissen.id, wissen.hinweis.isBlank(), wissen.quelle.isBlank())
            wissen.beispiele.forEach { assertEquals(it, kategorie, BelegKategorien.vorschlag(listOf(it), "")) }
        }
        assertEquals((BelegKategorien.stichworte + BelegKategorien.gewerke).map { it.second }.toSet(), Vorwissen.belege.map { it.hauptkategorie to it.unterkategorie }.toSet())
    }

    @Test fun knowledgeForAReceiptFollowsItsCategoryAndThePurchaseDate() {
        val betrieb = "Betriebs- / Nebenkosten"; val renovierung = "Renovierungs- / Reparaturkosten & Investitionen"
        with(Vorwissen.zumBeleg(betrieb, "Grundsteuer", true)!!) {
            assertEquals("Kann auf Mieter umgelegt werden, wenn es im Mietvertrag vereinbart ist.", text); assertEquals("§ 2 Nr. 1 BetrKV", quelle)
        }
        fun sanitaer(nachKauf: Boolean?) = Vorwissen.zumBeleg(renovierung, "Sanitär", nachKauf)!!.text
        assertTrue(sanitaer(true).endsWith("kann für die 15-%-Grenze zählen.")); assertTrue(sanitaer(false).contains("nicht in den drei Jahren"))
        assertEquals(Vorwissen.belege.single { it.id == "sanitaer" }.hinweis, sanitaer(null))
        assertNull("Ohne belegten Hinweis bleibt der Platz leer", Vorwissen.zumBeleg(betrieb, "Winterdienst", null))
        assertNull(Vorwissen.zumBeleg("Mieteinnahmen", "Grundsteuer", null)); assertNull(Vorwissen.zumBeleg(betrieb, "", null))
    }
}
