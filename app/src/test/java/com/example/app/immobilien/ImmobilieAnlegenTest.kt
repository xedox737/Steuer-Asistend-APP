package com.example.app.immobilien

import com.example.app.immobilien.ImmobilieAnlegen.Ergebnis
import com.example.data.Loan
import com.example.data.PropertyMetadata
import com.example.ui.WohneinheitStatus
import com.example.ui.savedPropertyDraft
import com.example.ui.toSaved
import org.junit.Assert.*
import org.junit.Test

class ImmobilieAnlegenTest {
    private val saved = mutableListOf<Triple<PropertyMetadata, List<WohneinheitStatus>, Loan?>>()
    private val anlegen = ImmobilieAnlegen { p, u, l -> saved += Triple(p, u, l) }
    private val valid = ImmobilienEntwurf("p-1", name = "Haus A", strasse = "Weg 1")

    @Test fun passesEveryFieldOnWithGermanNumbers() {
        val draft = valid.copy(objektart = "Einfamilienhaus", plz = "12345", ort = "Berlin", kaufdatum = "2021-03-15",
            kaufpreis = "1.050.000,25", baujahr = "1968", wohnflaeche = "620,50", grundstuecksflaeche = "950,25",
            darlehen = "Hausdarlehen", bank = "Testbank", darlehensbetrag = "300.000", gebaeudeanteil = "800.000", bodenanteil = "250.000,25",
            einheiten = listOf(EinheitEntwurf("WE 01", "EG links", "41,25")))
        assertEquals(Ergebnis.Uebergeben("p-1"), anlegen(draft))
        val (p, units, loan) = saved.single()
        assertEquals("p-1", p.propertyId); assertEquals("Haus A", p.name); assertEquals("Einfamilienhaus", p.objektart)
        assertEquals("Weg 1, 12345 Berlin", p.adresse); assertEquals("2021-03-15", p.notariellesKaufdatum)
        assertEquals(1050000.25, p.gesamtKaufpreis, 0.0); assertEquals(1968, p.baujahr)
        assertEquals(620.5, p.wohnflaeche, 0.0); assertEquals(950.25, p.grundstuecksgroesse, 0.0)
        assertEquals(800000.0, p.gebaeudewert, 0.0); assertEquals(250000.25, p.grundUndBodenWert, 0.0)
        val unit = units.single()
        assertEquals("WE 01", unit.name); assertEquals("EG links", unit.label); assertEquals("Leerstand", unit.status)
        assertEquals(41.25, unit.wohnflaeche, 0.0); assertTrue(unit.unitId.isNotBlank())
        assertEquals("Hausdarlehen", loan!!.bezeichnung); assertEquals("Testbank", loan.bank)
        assertEquals(300000.0, loan.darlehensbetrag, 0.0); assertEquals(300000.0, loan.restschuld, 0.0)
    }

    @Test fun optionalFieldsMayStayEmpty() {
        assertEquals(Ergebnis.Uebergeben("p-1"), anlegen(valid))
        val (p, units, loan) = saved.single()
        assertEquals("Weg 1", p.adresse); assertEquals("WE 01", units.single().label); assertNull(loan)
    }

    @Test fun invalidDraftIsNeverSavedAndNamesTheStep() {
        fun invalid(draft: ImmobilienEntwurf, step: AnlegeSchritt, field: String) {
            val result = anlegen(draft) as Ergebnis.Ungueltig
            assertEquals(step, result.schritt); assertEquals(setOf(field), result.fehler.keys)
        }
        invalid(valid.copy(name = " "), AnlegeSchritt.OBJEKT, ImmobilienFeld.NAME)
        invalid(valid.copy(strasse = ""), AnlegeSchritt.OBJEKT, ImmobilienFeld.STRASSE)
        invalid(valid.copy(kaufpreis = "-1"), AnlegeSchritt.OBJEKT, ImmobilienFeld.KAUFPREIS)
        invalid(valid.copy(baujahr = "9999"), AnlegeSchritt.GEBAEUDE, ImmobilienFeld.BAUJAHR)
        listOf("", "0", "-1", "2,5", "10001", "9".repeat(40)).forEach {
            invalid(valid.copy(einheitenzahl = it), AnlegeSchritt.GEBAEUDE, ImmobilienFeld.ANZAHL)
        }
        invalid(valid.copy(darlehensbetrag = "1" + "0".repeat(200)), AnlegeSchritt.FINANZIERUNG, ImmobilienFeld.DARLEHENSBETRAG)
        invalid(valid.copy(bank = "Testbank"), AnlegeSchritt.FINANZIERUNG, ImmobilienFeld.DARLEHENSBETRAG)
        invalid(valid.copy(einheiten = listOf(EinheitEntwurf("WE 01", flaeche = "abc"))), AnlegeSchritt.EINHEITEN, ImmobilienFeld.einheitFlaeche(0))
        invalid(valid.copy(einheitenzahl = "2", einheiten = listOf(EinheitEntwurf("WE 01"), EinheitEntwurf(" we 01 "))),
            AnlegeSchritt.EINHEITEN, ImmobilienFeld.einheitName(1))
        invalid(valid.copy(bodenanteil = "x"), AnlegeSchritt.STEUERWERTE, ImmobilienFeld.BODENANTEIL)
        assertTrue(saved.isEmpty())
    }

    @Test fun unitListFollowsCountWithoutLosingEntries() {
        val three = valid.copy(schritt = AnlegeSchritt.GEBAEUDE, einheitenzahl = "3").weiter().mitEinheit(2) { it.copy(lage = "DG") }
        assertEquals(listOf("WE 01", "WE 02", "WE 03"), three.sichtbareEinheiten.map { it.name })
        val fewer = three.copy(einheitenzahl = "1")
        assertEquals(1, fewer.sichtbareEinheiten.size)
        assertEquals("DG", fewer.copy(einheitenzahl = "3").weiter().sichtbareEinheiten[2].lage)
        assertEquals(listOf("WE 01", "WE 03"), three.einheitEntfernen(1).sichtbareEinheiten.map { it.name })
        // Der frei gewordene Name wird wieder vergeben, bestehende Einheiten bleiben unverändert.
        val refilled = three.einheitEntfernen(1).einheitHinzufuegen()
        assertEquals("3", refilled.einheitenzahl)
        assertEquals(listOf("WE 01", "WE 03", "WE 02"), refilled.sichtbareEinheiten.map { it.name })
        assertEquals(1, valid.einheitEntfernen(0).sichtbareEinheiten.size)
        // Verborgene Einheiten tauchen beim Hinzufügen nicht unbemerkt wieder auf.
        assertEquals(2, fewer.einheitHinzufuegen().sichtbareEinheiten.size)
        assertEquals("", fewer.einheitHinzufuegen().sichtbareEinheiten[1].lage)
    }

    @Test fun changesAreDetectedAndStepsStayInRange() {
        val fresh = ImmobilienEntwurf("p")
        assertFalse(fresh.geaendert); assertFalse(fresh.weiter().geaendert); assertTrue(fresh.copy(ort = "B").geaendert)
        assertEquals(AnlegeSchritt.OBJEKT, fresh.zurueck().schritt)
        assertEquals(AnlegeSchritt.STEUERWERTE, fresh.copy(schritt = AnlegeSchritt.STEUERWERTE).weiter().schritt)
        assertEquals("1", valid.copy(einheitenzahl = "4").mitObjektart("Eigentumswohnung").einheitenzahl)
    }

    @Test fun savedStateRestoresTheWholeDraft() {
        val draft = ImmobilienEntwurf("p", AnlegeSchritt.EINHEITEN, "n", "Grundstück", "s", "z", "o", "2020-01-02", "1,5", "1900", "2", "3", "2",
            "d", "b", "4", "5", "6", listOf(EinheitEntwurf("A, B", "lage", ""), EinheitEntwurf("", "", "7")))
        assertEquals(draft, savedPropertyDraft(draft.toSaved()))
        val many = valid.copy(schritt = AnlegeSchritt.GEBAEUDE, einheitenzahl = "10000").weiter()
        assertEquals(many, savedPropertyDraft(many.toSaved()))
        // Android bricht ab, wenn der gesicherte Zustand etwa 1 MB überschreitet (2 Byte je Zeichen).
        assertTrue(many.toSaved().sumOf { it.length } * 2 < 300_000)
    }

    @Test fun areaCheckNamesMissingAndDifferingAreas() {
        val units = listOf(EinheitEntwurf("1", flaeche = "40"), EinheitEntwurf("2", flaeche = "60"))
        val draft = valid.copy(wohnflaeche = "100", einheitenzahl = "2", einheiten = units)
        assertNull(draft.flaechenabgleich().hinweis)
        assertTrue(draft.copy(wohnflaeche = "120").flaechenabgleich().hinweis!!.contains("weicht"))
        assertTrue(draft.mitEinheit(0) { it.copy(flaeche = "") }.flaechenabgleich().hinweis!!.startsWith("1 Einheit ohne Wohnfläche."))
    }
}
