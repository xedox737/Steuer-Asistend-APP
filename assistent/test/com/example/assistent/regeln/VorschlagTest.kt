package com.example.assistent.regeln

import com.example.app.belege.*
import com.example.app.gehirn.*
import com.example.app.uebersicht.Zahlung
import com.example.data.BankTransaction
import com.example.data.Receipt
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Aufträge an den Assistenten: vorschlagen, übernehmen, zurücknehmen. */
class VorschlagTest {
    private val heute = LocalDate.of(2026, 11, 20)
    private val reparatur = "Renovierungs- / Reparaturkosten & Investitionen"; private val betrieb = "Betriebs- / Nebenkosten"
    private val buch = Woerterbuch(listOf(Woerterbuch.Immobilie("a", "Haus A", "Musterweg 1"), Woerterbuch.Immobilie("b", "Haus B", "Beispielstraße 2")),
        listOf(Woerterbuch.Einheit("a", "a1", "WE01"), Woerterbuch.Einheit("b", "b1", "WE01"), Woerterbuch.Einheit("b", "b2", "WE02")),
        mapOf(betrieb to listOf("Gebäudeversicherung", "Grundsteuer", "Gartenpflege"), reparatur to listOf("Sanitär", "Bad", "Stellplatz")),
        emptySet(), setOf("Sanitär Beispiel GmbH", "Neuer Händler", "Muster Versicherung AG"))
    private fun beleg(id: Int, name: String = "Sanitär Beispiel GmbH", haus: String = "", haupt: String = "", unter: String = "", datum: String = "2026-03-12", betrag: Double = 245.0) = Receipt(id = id, internalId = "r$id", aussteller = name, datum = datum,
        uhrzeit = "", bruttobetrag = betrag, hauptkategorie = haupt, unterkategorie = unter, kontoNr = "", beschreibung = "", propertyId = haus, pruefstatus = "ZU_PRUEFEN", exportStatus = "ENTWURF")

    private inner class Daten(val belege: List<Receipt>, val regeln: List<GehirnEintrag> = emptyList()) : AssistentDaten {
        override val heute = this@VorschlagTest.heute
        override suspend fun woerterbuch() = buch
        override suspend fun zahlungen() = emptyList<Zahlung>()
        override suspend fun offeneMieten(monate: List<YearMonth>) = emptyList<OffeneMiete>()
        override suspend fun wiederkehrend() = emptyList<Wiederkehrend>()
        override suspend fun aufgaben() = emptyList<Termin>()
        override suspend fun aufgabenIds() = emptySet<String>()
        override suspend fun belege() = belege
        override suspend fun buchungen() = emptyList<BankTransaction>()
        override suspend fun offeneBuchungen() = 0
        override fun istOffen(buchung: BankTransaction) = true
        override suspend fun buchungswissen(buchung: BankTransaction) = Buchungswissen()
        override suspend fun dokumente() = emptyList<Dokument>()
        override suspend fun notizen() = emptyList<Notiz>()
        override suspend fun gelerntes() = regeln
        override fun ohneImmobilie(beleg: Receipt) = beleg.propertyId.isBlank()
        override fun konto(hauptkategorie: String, unterkategorie: String) = "K-$unterkategorie"
        override suspend fun zuordnung(beleg: Receipt) = BelegErkennen { _, _ -> "" }.zuordnen(beleg, BelegErkennen.Eingabe(emptyList(), heute, regeln.map { it.alsBelegRegel() }, belege,
            buch.immobilien.map { haus -> BelegObjekt(haus.id, haus.name, haus.adresse, "", buch.einheiten.filter { it.propertyId == haus.id }.map { BelegEinheit(it.unitId, it.name, "", "") }) }, emptyList()))
    }
    private fun Daten.frage(text: String, offen: Int? = null, haus: String = "") = runBlocking { AssistentFragen(this@frage).ausfuehren(AssistentFragen.Eingabe(text, haus, offen)) }
    private fun Belegvorschlag.zeilen() = aenderungen.map { "${it.angabe.titel}: ${it.alt.ifEmpty { "leer" }} > ${it.neu}" }
    private val frueher = listOf(beleg(1, haus = "a", haupt = reparatur, unter = "Sanitär"), beleg(2, haus = "a", haupt = reparatur, unter = "Sanitär"))

    @Test fun `ordnet den offenen Beleg zu und macht ihn fertig`() {
        val antwort = Daten(frueher + beleg(3)).frage("Ordne den Beleg der WE01 in Haus A zu und mach ihn fertig", 3)
        val vorschlag = antwort.vorschlaege.single(); assertTrue(antwort.auftrag)
        assertEquals(listOf("Immobilie: leer > Haus A", "Wohnung: leer > WE01", "Kategorie: leer > Sanitär", "Status: Zu prüfen > Geprüft"), vorschlag.zeilen())
        assertEquals(listOf("Sanitär Beispiel GmbH war bei dir schon 2-mal „Sanitär“."), vorschlag.gruende); assertEquals("K-Sanitär", vorschlag.neu.kontoNr); assertEquals("EXPORTBEREIT", vorschlag.neu.exportStatus)
    }

    @Test fun `ändert Eingetragenes nur auf Wunsch`() {
        val daten = Daten(frueher + beleg(3, haus = "b", haupt = betrieb, unter = "Gartenpflege"))
        assertTrue(daten.frage("Diesen Beleg zuordnen", 3).vorschlaege.isEmpty())
        assertEquals(listOf("Kategorie: Gartenpflege > Bad"), daten.frage("Setze die Kategorie auf Bad", 3).vorschlaege.single().zeilen())
        assertEquals("gleich heißende Wohnung im Haus des Belegs", "b1", daten.frage("Ordne ihn WE01 zu", 3).vorschlaege.single().neu.unitId)
        // Beim Umzug in ein anderes Haus bleibt keine fremde Wohnung stehen.
        val mitWohnung = Daten(listOf(beleg(4, haus = "b", haupt = betrieb, unter = "Gartenpflege").copy(unitId = "b2", wohneinheit = "WE02")))
        mitWohnung.frage("Ordne den Beleg Haus A zu", 4).vorschlaege.single().let { assertEquals("a", it.neu.propertyId); assertEquals("" to "", it.neu.unitId to it.neu.einheit); assertEquals(listOf("Immobilie: Haus B > Haus A", "Wohnung: WE02 > Ganzes Haus"), it.zeilen()) }
    }

    private fun selbst(daten: AssistentDaten, vararg belege: Receipt) = runBlocking { SelbstVorschlagen(daten).ausfuehren(SelbstVorschlagen.Eingabe(belege.toList())).filterIsInstance<Belegvorschlag>() }
    private fun regel(haus: String = "", eigene: Boolean = true, oft: Int = 1) = GehirnEintrag("Sanitär Beispiel GmbH", reparatur, "Sanitär", "", count = oft, eigene = eigene, propertyId = haus)

    @Test fun `erledigt selbst nur, was sicher ist`() {
        val neu = beleg(3)
        assertTrue("Wie früher ist nur eine Vermutung", selbst(Daten(frueher + neu), neu).isEmpty())
        assertEquals(listOf("Immobilie: leer > Haus A", "Kategorie: leer > Sanitär"), selbst(Daten(listOf(neu), listOf(regel("a"))), neu).single().zeilen())
        assertEquals("Oft bestätigte Kategorie, der Ort bleibt offen", listOf("Kategorie: leer > Sanitär"), selbst(Daten(listOf(neu), listOf(regel("a", eigene = false, oft = 5))), neu).single().zeilen())
        assertTrue("Einmal gesehen reicht nicht", selbst(Daten(listOf(neu), listOf(regel(eigene = false))), neu).isEmpty())
        assertTrue("Freigegebenes nie", neu.copy(freigabestatus = "FREIGEGEBEN").let { selbst(Daten(listOf(it), listOf(regel("a"))), it) }.isEmpty())
        val fertig = beleg(4, haus = "b", haupt = betrieb, unter = "Gartenpflege"); assertTrue("Eingetragenes bleibt", selbst(Daten(listOf(fertig), listOf(regel("a"))), fertig).isEmpty())
    }

    @Test fun `Ausgeschaltetes wird nicht vorgeschlagen`() {
        val daten = object : AssistentDaten by Daten(frueher + beleg(3)) { override fun erlaubt(aufgabe: Aufgabe) = false }; val fragen = AssistentFragen(daten)
        for ((text, aufgabe) in listOf("Diesen Beleg zuordnen" to Aufgabe.BELEGE, "Vorschläge für offene Buchungen" to Aufgabe.BUCHUNGEN, "Fristen aus Dokumenten vorschlagen" to Aufgabe.FRISTEN)) runBlocking {
            val eingabe = AssistentFragen.Eingabe(text, belegId = 3); val antwort = fragen.ausfuehren(eingabe); assertEquals(text, aufgabe.aus, antwort.text); assertNull(fragen.auftrag(eingabe, antwort)) }
        assertEquals("", runBlocking { fragen.ausfuehren(AssistentFragen.Eingabe("Belege ohne Zuordnung")) }.weiter)
    }

    @Test fun `findet Belege über Händler und Liste`() {
        val daten = Daten(frueher + beleg(3) + beleg(4, "Neuer Händler") + beleg(5, "Muster Versicherung AG", haus = "b", haupt = betrieb, unter = "Gebäudeversicherung"))
        daten.frage("Vorschläge für Belege ohne Zuordnung").let { assertEquals(listOf("Auch die früheren Belege von Sanitär Beispiel GmbH gehören zu dieser Immobilie.", "Sanitär Beispiel GmbH war bei dir schon 2-mal „Sanitär“."), it.vorschlaege.single().gruende); assertEquals(listOf(3), it.vorschlaege.map { v -> v.belegId }); assertEquals(listOf("Neuer Händler"), it.zeilen.map { z -> z.titel }) }
        assertEquals(listOf(5), daten.frage("Ordne den Beleg von Muster Versicherung Haus A zu").vorschlaege.map { it.belegId })
        assertEquals("die Liste gilt auch neben einem offenen Beleg", listOf(3), daten.frage("Vorschläge für alle Belege", 5).vorschlaege.map { it.belegId })
        assertEquals(AssistentFragen(daten).let { "Vorschläge für Belege ohne Zuordnung" }, daten.frage("Belege ohne Zuordnung").weiter)
    }

    @Test fun `fragt zurück statt zu raten`() {
        val daten = Daten(frueher + beleg(3))
        fun absage(text: String, offen: Int? = 3) = daten.frage(text, offen).also { assertTrue(text, it.auftrag && it.vorschlaege.isEmpty()) }.text
        assertTrue("Raumschiff" in absage("Ordne den Beleg Raumschiff zu")); assertTrue("Welchen Beleg" in absage("Ordne den Beleg Haus A zu", null))
        assertTrue("mehrere Kategorien" in absage("Setze die Kategorie auf Reparaturen")); assertTrue("Beleg für Beleg" in absage("Mach alle Belege fertig"))
        assertTrue("Löschen" in absage("Lösche den Beleg")); assertTrue("Welche Buchung" in absage("Ordne die Buchung Haus A zu")); assertTrue("mehrere Immobilien" in absage("Ordne ihn Haus A und Haus B zu"))
        assertTrue(Daten(listOf(beleg(3))).frage("Ordne ihn WE01 zu", 3).let { it.vorschlaege.isEmpty() && "mehreren Immobilien" in it.zeilen.single().untertitel })
        listOf("Welche Belege muss ich prüfen?", "Belege ohne Zuordnung", "Was habe ich 2026 für Gartenpflege ausgegeben?", "Welche Belege sind nicht bestätigt?", "Feuerlöscher", "Sanitär Beispiel").forEach { assertNull(it, AuftragVerstehen.verstehen(it, heute, buch)) }
        assertNull("Bei mehreren Kategorien entscheidet der Nutzer, nicht die KI", daten.kiAuftrag("Setze die Kategorie auf Reparaturen", 3))
    }

    private fun Daten.kiAuftrag(text: String, offen: Int? = 3) = runBlocking { AssistentFragen(this@kiAuftrag).let { f -> AssistentFragen.Eingabe(text, belegId = offen).let { e -> f.auftrag(e, f.ausfuehren(e)) } } }
    private fun Daten.gedeutet(text: String, ki: String, offen: Int? = 3) = runBlocking { AssistentFragen(this@gedeutet).mitDeutung(AssistentFragen.Eingabe(text, belegId = offen), ki, "Lokale KI") }
    private fun ki(tun: String, vararg woerter: Pair<String, String>) = """{"woerter":{${woerter.joinToString(",") { "\"${it.first}\":\"${it.second}\"" }}},"tun":"$tun"}"""

    @Test fun `versteht freie Aufträge mit Hilfe der KI`() {
        val daten = Daten(listOf(beleg(3, "Neuer Händler"), beleg(4, "Sanitär Beispiel GmbH")))
        daten.kiAuftrag("Trag das beim Klempner in Haus A ein")!!.let { assertTrue(it, it.endsWith("Unbekannte Wörter: Klempner") && "UMBUCHUNG" in it); listOf("Neuer Händler", "Haus B", "WE02", "245").forEach { name -> assertFalse(name, name in it) } }
        daten.gedeutet("Trag das beim Klempner in Haus A ein", ki("ZUORDNEN", "Klempner" to "Sanitär"))!!.let {
            assertEquals(listOf("Immobilie: leer > Haus A", "Kategorie: leer > Sanitär"), it.vorschlaege.single().zeilen()); assertEquals("„Klempner“ als Sanitär", it.hinweise.single().untertitel); assertEquals("Lokale KI", it.mitKi) }
        daten.gedeutet("Das war der Klempner für Haus B", ki("FERTIG", "Klempner" to "Sanitär"))!!.let {
            assertEquals("Eine Kategorie heißt zuordnen, nicht bestätigen", listOf("Immobilie: leer > Haus B", "Kategorie: leer > Sanitär"), it.vorschlaege.single().zeilen()); assertEquals("Auftrag: zuordnen, „Klempner“ als Sanitär", it.hinweise.single().untertitel) }
        assertEquals("Status: Zu prüfen > Geprüft", Daten(listOf(beleg(3, haus = "a", haupt = reparatur, unter = "Bad"))).gedeutet("Das stimmt so", ki("FERTIG"))!!.vorschlaege.single().zeilen().single())
        assertTrue("Die Tätigkeit steht beim Wort", "Bankbuchungen" in daten.gedeutet("Das habe ich für mich selbst gekauft", ki("PRIVAT", "selbst" to "PRIVAT", "gekauft" to "PRIVAT"))!!.text)
        assertEquals(listOf(4), daten.gedeutet("Ordne den Beleg von Sanitär Beispiel dem Fliesenleger zu", ki("ZUORDNEN", "Fliesenleger" to "Bad"), null)!!.vorschlaege.map { it.belegId })
        assertTrue("Löschen" in daten.gedeutet("Schmeiß das bitte weg", ki("LOESCHEN", "Schmeiß" to "EGAL", "weg" to "EGAL"))!!.text)
        assertTrue("Privat gibt es nur bei Buchungen", "Bankbuchungen" in daten.gedeutet("Das war mein Wocheneinkauf", ki("PRIVAT", "Wocheneinkauf" to "EGAL"))!!.text)
    }

    @Test fun `ohne KI gehen auch gewöhnliche Wendungen`() {
        val daten = Daten(listOf(beleg(3, "Neuer Händler")))
        listOf("Trag das in Haus A ein", "Schreib das auf Haus A", "Kannst du das für Haus A eintragen?").forEach { assertEquals(it, "Immobilie: leer > Haus A", daten.frage(it, 3).vorschlaege.single().zeilen().single()) }
        assertEquals("Status: Zu prüfen > Geprüft", Daten(listOf(beleg(3, haus = "a", haupt = reparatur, unter = "Bad"))).frage("Hak das ab", 3).vorschlaege.single().zeilen().single())
        listOf("Muss ich das in der Steuererklärung eintragen?", "Wie trage ich das ein?", "Soll ich das als privat markieren?").forEach { assertNull(it, AuftragVerstehen.verstehen(it, heute, buch)) }
    }

    @Test fun `die KI darf nichts Falsches unterschieben`() {
        val daten = Daten(frueher + beleg(3, "Neuer Händler") + beleg(5, "Muster Versicherung AG"))
        assertFalse("Verneintes geht nicht als Auftrag an die KI", "UMBUCHUNG" in daten.kiAuftrag("Das ist nicht privat gewesen").orEmpty()); assertNull(daten.gedeutet("Das gehört nicht zum Klempner", ki("ZUORDNEN", "Klempner" to "Sanitär"))?.takeIf { it.auftrag || it.vorschlaege.isNotEmpty() })
        assertNull("Ein Name bleibt eine Rückfrage", daten.gedeutet("Ordne den Beleg Schulze zu", ki("ZUORDNEN", "Schulze" to "NAME")))
        assertNull("Auch wenn die KI das einzige Ziel für unwichtig hält", daten.gedeutet("Ordne den Beleg Raumschiff zu", ki("ZUORDNEN", "Raumschiff" to "EGAL")))
        assertNull("In einer Liste fällt nichts weg", daten.gedeutet("Ordne alle Belege von Schulze Haus A zu", ki("ZUORDNEN", "Schulze" to "EGAL"))); assertNull(daten.gedeutet("Ordne alle Belege vom Klempner Haus A zu", ki("ZUORDNEN", "Klempner" to "Sanitär")))
        assertNull("Ein ausgelassenes Wort könnte das Ziel sein", daten.gedeutet("das war der klempner", ki("ZUORDNEN"))?.takeIf { it.auftrag })
        assertNull("Erfundene Kategorie", daten.gedeutet("Ordne das dem Klempner zu", ki("ZUORDNEN", "Klempner" to "Raumfahrt")))
        assertTrue("Zwei Kategorien klärt der Nutzer", "mehrere Kategorien" in daten.gedeutet("Das war der Klempner mit Fliesen", ki("ZUORDNEN", "Klempner" to "Sanitär", "Fliesen" to "Bad"))!!.text)
        assertEquals("Die selbst genannte Kategorie gilt", listOf("Kategorie: leer > Gartenpflege"), daten.gedeutet("Der Beleg von Meier gehört zur Gartenpflege", ki("ZUORDNEN", "Meier" to "Sanitär"))!!.vorschlaege.single().zeilen())
        assertEquals("Was die Regeln verstehen, gilt", listOf("Immobilie: leer > Haus A", "Kategorie: leer > Sanitär"), daten.gedeutet("Ordne das dem Klempner in Haus A zu", ki("LOESCHEN", "Klempner" to "Sanitär"))!!.vorschlaege.single().zeilen())
        listOf("", "Erledigt!", "{", ki("QUATSCH"), ki("UNKLAR")).forEach { assertNull(it, daten.gedeutet("Das war für die Hütte", it)?.takeIf { antwort -> antwort.auftrag || antwort.vorschlaege.isNotEmpty() }) }
        assertNull("Ohne offenen Beleg bleibt es eine Suche", AssistentFragen(daten).let { daten.kiAuftrag("Das war der Klempner", null)?.takeIf { text -> "UMBUCHUNG" in text } })
    }

    @Test fun `eine Suche neben dem offenen Beleg bleibt eine Suche`() {
        val daten = Daten(listOf(beleg(3, "Neuer Händler"), beleg(4)))
        assertFalse("UMBUCHUNG" in daten.kiAuftrag("Rechnung Klempner vom Mai").orEmpty())
        assertNull("Die KI hält es für eine Frage", daten.gedeutet("Das Fahrrad im Keller", ki("FRAGE", "Fahrrad" to "NAME"))?.takeIf { it.auftrag })
    }

    @Test fun `die Vorschau eines Auftrags verdeckt Namen`() {
        val vorschau = runBlocking { AssistentFragen(Daten(listOf(beleg(3)))).vorschau(AssistentFragen.Eingabe("Trag das von Schulze beim Klempner in Haus A ein", belegId = 3), setOf("Schulze")) }!!
        assertEquals("Trag das von [Name 1] beim Klempner in [Immobilie 1] ein", vorschau.frage); assertTrue(vorschau.auftrag.endsWith("Unbekannte Wörter: Klempner")); assertFalse("Schulze" in vorschau.auftrag || "Haus A" in vorschau.auftrag)
    }

    @Test fun `bestätigt nichts Unvollständiges und nichts Freigegebenes`() {
        Daten(listOf(beleg(3, haus = "a", haupt = betrieb, unter = "Grundsteuer", betrag = 0.0))).frage("Mach ihn fertig", 3).let { assertTrue(it.vorschlaege.isEmpty()); assertTrue("Betrag fehlt" in it.zeilen.single().untertitel) }
        listOf(beleg(3).copy(freigabestatus = "FREIGEGEBEN"), beleg(3).copy(exportStatus = "EXPORTIERT")).forEach { fest ->
            Daten(frueher + fest).frage("Diesen Beleg zuordnen", 3).let { assertTrue(it.vorschlaege.isEmpty()); assertTrue("nur du selbst" in it.zeilen.single().untertitel) }
        }
    }

    private class Ablage(var belege: List<Receipt>) : Belegablage, ProtokollSpeicher, GehirnSpeicher {
        val eintraege = linkedMapOf<String, Protokolleintrag>(); val wissen = mutableMapOf<String, GehirnEintrag>(); var kaputt = false
        override suspend fun beleg(id: Int, internalId: String) = belege.firstOrNull { it.internalId == internalId }
        override suspend fun speichern(beleg: Receipt) { check(!kaputt); belege = belege.map { if (it.internalId == beleg.internalId) beleg else it } }
        override fun eintrag(id: String) = eintraege[id]
        override fun sichern(eintrag: Protokolleintrag) { eintraege[eintrag.id] = eintrag }
        override fun entfernen(id: String) { eintraege.remove(id) }
        override fun aendern(aussteller: String, aenderung: (GehirnEintrag?) -> GehirnEintrag?) { aenderung(wissen[aussteller]).let { if (it == null) wissen.remove(aussteller) else wissen[aussteller] = it } }
        fun uebernehmen(v: Belegvorschlag) = runBlocking { VorschlagUebernehmen(this@Ablage, this@Ablage, this@Ablage) { LocalDateTime.of(2026, 11, 20, 10, 0) }.ausfuehren(v) }
        fun zurueck(id: String) = runBlocking { AenderungZuruecknehmen(this@Ablage, this@Ablage, this@Ablage, KeineBuchungen, KeineAufgaben).ausfuehren(id) }
    }

    @Test fun `übernimmt, lernt und nimmt beides genau zurück`() {
        val vorher = frueher + beleg(3).copy(beschreibung = "bleibt", allocationsJson = "x"); val ablage = Ablage(vorher)
        val alteRegel = GehirnEintrag("Sanitär Beispiel GmbH", reparatur, "Bad", "1", count = 3); ablage.wissen[alteRegel.aussteller] = alteRegel
        val vorschlag = Daten(vorher).frage("Ordne ihn Haus A zu, Kategorie Sanitär, und mach ihn fertig", 3).vorschlaege.single()
        val ergebnis = ablage.uebernehmen(vorschlag); assertEquals("", ergebnis.fehler)
        ablage.belege.last().let { assertEquals(vorschlag.neu, Belegstand.von(it)); assertEquals("bleibt", it.beschreibung); assertEquals("x", it.allocationsJson) }
        assertEquals("Sanitär" to 1, ablage.wissen.getValue(alteRegel.aussteller).let { it.unterkategorie to it.count })
        assertTrue("Zweimal geht nicht", ablage.uebernehmen(vorschlag).fehler.isNotEmpty()); assertEquals(1, ablage.eintraege.size)
        assertEquals("", ablage.zurueck(ergebnis.protokollId).fehler); assertEquals(vorher, ablage.belege); assertEquals(alteRegel, ablage.wissen[alteRegel.aussteller])
        assertTrue(ablage.eintraege.getValue(ergebnis.protokollId).zurueckgenommen.isNotEmpty()); assertEquals("", ablage.zurueck(ergebnis.protokollId).fehler); assertEquals(vorher, ablage.belege)
    }

    @Test fun `überschreibt nie, was jemand danach eingetragen hat`() {
        val vorher = frueher + beleg(3); val ablage = Ablage(vorher); val vorschlag = Daten(vorher).frage("Diesen Beleg zuordnen", 3).vorschlaege.single()
        ablage.belege = vorher.map { if (it.id == 3) it.copy(bruttobetrag = 1.0) else it }; assertTrue(ablage.uebernehmen(vorschlag).fehler.isNotEmpty()); assertTrue(ablage.eintraege.isEmpty())
        ablage.belege = vorher; val id = ablage.uebernehmen(vorschlag).protokollId
        val spaeter = ablage.belege.map { if (it.id == 3) it.copy(propertyId = "b") else it }; ablage.belege = spaeter; assertTrue(ablage.zurueck(id).fehler.isNotEmpty()); assertEquals(spaeter, ablage.belege)
        ablage.belege = spaeter.map { if (it.id == 3) vorschlag.neu.auf(it).copy(freigabestatus = "FREIGEGEBEN") else it }; assertTrue("DATEV" in ablage.zurueck(id).fehler)
        Ablage(vorher).let { it.kaputt = true; assertThrows(IllegalStateException::class.java) { it.uebernehmen(vorschlag) }; assertTrue("kein Eintrag ohne Änderung", it.eintraege.isEmpty() && it.wissen.isEmpty()) }
    }
}

internal object KeineBuchungen : Buchungsablage {
    override suspend fun buchung(id: String): BankTransaction? = null
    override suspend fun <T> zusammen(block: suspend () -> T) = block()
    override suspend fun sperre(transactionId: String, belegId: Int?): String? = null
    override suspend fun aendern(vorschlag: Buchungsvorschlag, selbst: Boolean) = error("Hier geht es nur um Belege")
    override suspend fun zuruecksetzen(buchungen: List<BankTransaction>, verbindung: Belegverbindung?) = error("Hier geht es nur um Belege")
}
