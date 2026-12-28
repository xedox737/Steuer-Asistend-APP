package com.example.data

import com.example.app.belege.ERechnung
import com.example.app.belege.ERechnungLesen
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Inflater

/** E-Rechnungen in Dateien: aus einem PDF herauslesen und eine reine XML als lesbares PDF ablegen. */
internal object ERechnungDatei {
    private const val MAX_PDF = 40L * 1024 * 1024
    private const val MAX_XML = 5 * 1024 * 1024
    private const val ANFANG = 8 * 1024

    /** Alle verschiedenen E-Rechnungen aus dem PDF; meist genau eine, bei gewöhnlichen PDFs keine. */
    fun lesen(pdf: File): List<ERechnung> =
        if (!pdf.isFile || pdf.length() > MAX_PDF) emptyList()
        else anhaenge(pdf.readBytes()).distinctBy(ByteArray::contentHashCode).mapNotNull(ERechnungLesen::lesen).distinct()

    /**
     * XML-Rechnungen im PDF. Anhänge sind in PDFs immer eigene Datenströme, auch wenn das Verzeichnis
     * gepackt ist. Deshalb genügt es, die Ströme zu prüfen; verschlüsselte PDFs ergeben nichts.
     */
    fun anhaenge(pdf: ByteArray): List<ByteArray> {
        val gefunden = mutableListOf<ByteArray>()
        var stelle = pdf.suche("stream", 0)
        while (stelle >= 0) {
            var start = stelle + 6
            val weiter = start
            val istAnfang = !(stelle >= 3 && pdf.passt("end", stelle - 3))
            if (istAnfang && start < pdf.size && (pdf[start] == '\n'.code.toByte() || pdf[start] == '\r'.code.toByte())) {
                if (pdf[start] == '\r'.code.toByte()) start++
                if (start < pdf.size && pdf[start] == '\n'.code.toByte()) start++
                val vorspann = String(pdf, maxOf(0, stelle - 1024), stelle - maxOf(0, stelle - 1024), Charsets.ISO_8859_1).substringAfterLast(" obj")
                xml(pdf, start, vorspann)?.let(gefunden::add)
            }
            stelle = pdf.suche("stream", weiter)
        }
        return gefunden
    }

    private fun xml(pdf: ByteArray, start: Int, vorspann: String): ByteArray? {
        if ("/Subtype/Image" in vorspann.filterNot(Char::isWhitespace)) return null
        val gepackt = "/FlateDecode" in vorspann || "/Fl " in vorspann
        if (!gepackt && "/Filter" in vorspann) return null
        fun daten(grenze: Int): ByteArray? = if (gepackt) entpacken(pdf, start, grenze) else {
            val laenge = Regex("""/Length\s+(\d{1,9})(?!\s+\d+\s+R)\b""").find(vorspann)?.groupValues?.get(1)?.toInt()?.takeIf { it <= pdf.size - start }
            val ende = laenge?.let { start + it } ?: pdf.suche("endstream", start).takeIf { it >= 0 } ?: pdf.size
            if (ende - start > MAX_XML) null else pdf.copyOfRange(start, minOf(ende, start + grenze))
        }
        val anfang = daten(ANFANG) ?: return null
        // UTF-16 hat ein Nullbyte je Zeichen; für die Vorprüfung stören sie nur.
        if (!ERechnungLesen.istMoeglich(String(anfang, Charsets.ISO_8859_1).replace("\u0000", ""))) return null
        return daten(MAX_XML)
    }

    /** Entpackt höchstens [grenze] Bytes; die vollständige Rechnung darf die Grenze nicht erreichen. */
    private fun entpacken(pdf: ByteArray, start: Int, grenze: Int): ByteArray? {
        val inflater = Inflater()
        return try {
            inflater.setInput(pdf, start, pdf.size - start)
            val ziel = ByteArrayOutputStream()
            val puffer = ByteArray(ANFANG)
            while (!inflater.finished() && ziel.size() < grenze) {
                val anzahl = inflater.inflate(puffer, 0, minOf(puffer.size, grenze - ziel.size()))
                if (anzahl == 0 && (inflater.needsInput() || inflater.needsDictionary())) return null
                ziel.write(puffer, 0, anzahl)
            }
            if (grenze == MAX_XML && !inflater.finished()) null else ziel.toByteArray()
        } catch (_: java.util.zip.DataFormatException) { null } finally { inflater.end() }
    }

    private fun ByteArray.passt(wort: String, ab: Int) = ab + wort.length <= size && wort.indices.all { this[ab + it] == wort[it].code.toByte() }
    private fun ByteArray.suche(wort: String, ab: Int): Int { for (i in ab..size - wort.length) if (this[i] == wort[0].code.toByte() && passt(wort, i)) return i; return -1 }

    // Reine XML-Rechnung

    /** Die Datei beginnt wie eine XML; ob sie eine Rechnung ist, entscheidet [alsPdf]. */
    fun istXml(datei: File): Boolean = datei.inputStream().use { eingang ->
        val anfang = ByteArray(64); val anzahl = eingang.read(anfang)
        anzahl > 0 && String(anfang, 0, anzahl, Charsets.ISO_8859_1).filter { it.code in 0x21..0x7E }.startsWith("<")
    }

    /**
     * Lesbares PDF mit der unveränderten XML als Anhang. So lässt sich die Rechnung ansehen, sichern und
     * weitergeben wie jeder andere Beleg, und das Original bleibt Byte für Byte erhalten. Null: keine E-Rechnung.
     */
    fun alsPdf(xml: File): ByteArray? {
        if (xml.length() > MAX_XML - 1) return null
        val daten = xml.readBytes()
        return ERechnungLesen.lesen(daten)?.let { pdf(seiten(it), daten) }
    }

    private class Text(val inhalt: String, val fett: Boolean = false)

    private fun seiten(r: ERechnung): List<List<Text>> {
        fun betrag(cent: Long?) = cent?.let { "%s %s".format(ERechnung.euro(it).removeSuffix(" €"), r.waehrung.ifEmpty { "EUR" }) }
        val zeilen = mutableListOf(Text(if (r.gutschrift) "Gutschrift" else "Rechnung", true), Text("Lesefassung einer E-Rechnung. Maßgeblich ist die angehängte Datei $ANHANG."), Text(""))
        fun block(titel: String, inhalt: List<String>) { if (inhalt.isNotEmpty()) { zeilen += Text(titel, true); inhalt.forEach { zeilen += Text(it) }; zeilen += Text("") } }
        block("Aussteller", r.ausstellerText)
        block("Empfänger", r.empfaengerText)
        block("Rechnungsdaten", listOfNotNull(r.nummer.takeIf(String::isNotBlank)?.let { "Nummer: $it" },
            r.datum?.let { "Datum: " + it.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")) }))
        block("Leistungen (netto)", r.zeilen.map { "${it.menge.stripTrailingZeros().toPlainString().replace('.', ',')} x ${it.bezeichnung}: ${betrag(it.nettoCent)}" +
            it.steuersatz?.let { satz -> ", ${satz.stripTrailingZeros().toPlainString().replace('.', ',')} % USt." }.orEmpty() })
        block("Summen", listOfNotNull(betrag(r.nettoCent)?.let { "Netto: $it" }, betrag(r.steuerCent)?.let { "Umsatzsteuer: $it" }, betrag(r.gesamtCent)?.let { "Brutto: $it" },
            betrag(r.offenCent)?.let { "Zahlbetrag: $it" }))
        block("Zahlung", listOfNotNull(r.zahlungsart) + r.ibans.map { "IBAN: $it" } + r.zahlungsziel)
        block("Hinweise", r.hinweise)
        return zeilen.flatMap { text -> umbrechen(text.inhalt).map { Text(it, text.fett) } }.chunked(ZEILEN_JE_SEITE)
    }

    private fun umbrechen(text: String): List<String> {
        val zeilen = mutableListOf(StringBuilder())
        text.split(' ').flatMap { it.chunked(ZEICHEN_JE_ZEILE).ifEmpty { listOf("") } }.forEach { wort ->
            if (zeilen.last().isNotEmpty() && zeilen.last().length + wort.length + 1 > ZEICHEN_JE_ZEILE) zeilen += StringBuilder()
            if (zeilen.last().isNotEmpty()) zeilen.last().append(' ')
            zeilen.last().append(wort)
        }
        return zeilen.map(StringBuilder::toString)
    }

    private fun pdf(seiten: List<List<Text>>, xml: ByteArray): ByteArray {
        val ziel = ByteArrayOutputStream()
        val stellen = mutableListOf<Int>()
        fun roh(text: String) = ziel.write(text.toByteArray(windows))
        fun objekt(vorspann: String, strom: ByteArray? = null) {
            stellen += ziel.size()
            roh("${stellen.size} 0 obj\n$vorspann\n")
            if (strom != null) { roh("stream\n"); ziel.write(strom); roh("\nendstream\n") }
            roh("endobj\n")
        }
        roh("%PDF-1.7\n%âãÏÓ\n")
        objekt("<</Type/Catalog/Pages 2 0 R/Names<</EmbeddedFiles<</Names[($ANHANG) 5 0 R]>>>>/AF[5 0 R]>>")
        objekt("<</Type/Pages/Count ${seiten.size}/Kids[${seiten.indices.joinToString(" ") { "${7 + it * 2} 0 R" }}]>>")
        objekt("<</Type/Font/Subtype/Type1/BaseFont/Helvetica/Encoding/WinAnsiEncoding>>")
        objekt("<</Type/Font/Subtype/Type1/BaseFont/Helvetica-Bold/Encoding/WinAnsiEncoding>>")
        objekt("<</Type/Filespec/F($ANHANG)/UF($ANHANG)/AFRelationship/Source/EF<</F 6 0 R/UF 6 0 R>>>>")
        objekt("<</Type/EmbeddedFile/Subtype/text#2Fxml/Length ${xml.size}>>", xml)
        seiten.forEachIndexed { index, zeilen ->
            objekt("<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<</Font<</F1 3 0 R/F2 4 0 R>>>>/Contents ${8 + index * 2} 0 R>>")
            val inhalt = zeilen.joinToString("\n", "BT 15 TL 50 780 Td\n", "\nET") { zeile ->
                val text = zeile.inhalt.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
                "/${if (zeile.fett) "F2 11" else "F1 10"} Tf ($text) Tj T*"
            }.toByteArray(windows)
            objekt("<</Length ${inhalt.size}>>", inhalt)
        }
        val verzeichnis = ziel.size()
        roh("xref\n0 ${stellen.size + 1}\n0000000000 65535 f \n")
        stellen.forEach { roh(String.format(java.util.Locale.ROOT, "%010d 00000 n \n", it)) }
        roh("trailer\n<</Size ${stellen.size + 1}/Root 1 0 R>>\nstartxref\n$verzeichnis\n%%EOF\n")
        return ziel.toByteArray()
    }

    const val ANHANG = "rechnung.xml"
    private val windows = charset("windows-1252")
    private const val ZEILEN_JE_SEITE = 48
    private const val ZEICHEN_JE_ZEILE = 88
}
