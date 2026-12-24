package com.example.app.immobilien

import com.example.data.Loan
import com.example.data.PropertyMetadata
import com.example.ui.GermanNumberInput
import com.example.ui.NumberFieldInput
import com.example.ui.PropertyFormInput
import com.example.ui.PropertyWizardInput
import com.example.ui.WohneinheitStatus
import java.util.UUID

internal enum class AnlegeSchritt(val titel: String) {
    OBJEKT("Objekt und Adresse"), GEBAEUDE("Gebäude"), FINANZIERUNG("Finanzierung"),
    EINHEITEN("Einheiten"), STEUERWERTE("Steuerwerte")
}

/** Eingaben bleiben Text, wie sie getippt wurden; umgerechnet wird erst beim Speichern. */
internal data class EinheitEntwurf(val name: String, val lage: String = "", val flaeche: String = "")

/** Noch nicht gespeicherte Immobilie. [propertyId] steht von Anfang an fest, damit doppeltes Speichern keine Dublette erzeugt. */
internal data class ImmobilienEntwurf(
    val propertyId: String,
    val schritt: AnlegeSchritt = AnlegeSchritt.OBJEKT,
    val name: String = "", val objektart: String = "Mehrfamilienhaus",
    val strasse: String = "", val plz: String = "", val ort: String = "",
    val kaufdatum: String = "", val kaufpreis: String = "",
    val baujahr: String = "", val wohnflaeche: String = "", val grundstuecksflaeche: String = "",
    val einheitenzahl: String = "1",
    val darlehen: String = "", val bank: String = "", val darlehensbetrag: String = "",
    val gebaeudeanteil: String = "", val bodenanteil: String = "",
    /** Kann nach dem Verringern der Anzahl länger als [einheitenzahl] sein: Schon Eingetragenes geht so nicht verloren. */
    val einheiten: List<EinheitEntwurf> = listOf(EinheitEntwurf("WE 01"))
) {
    val sichtbareEinheiten: List<EinheitEntwurf>
        get() = einheiten.take(PropertyFormInput.unitCount(einheitenzahl) ?: 1)

    val geaendert: Boolean get() = this != ImmobilienEntwurf(propertyId, schritt)

    fun mitObjektart(art: String) = copy(objektart = art, einheitenzahl = if (art == "Eigentumswohnung") "1" else einheitenzahl)

    fun mitEinheit(index: Int, aendern: (EinheitEntwurf) -> EinheitEntwurf) =
        copy(einheiten = einheiten.mapIndexed { i, einheit -> if (i == index) aendern(einheit) else einheit })

    fun einheitHinzufuegen(): ImmobilienEntwurf {
        val vorhanden = sichtbareEinheiten
        return mitEinheiten(vorhanden + EinheitEntwurf(freierName(vorhanden.map { it.name }.toSet(), 1)))
    }

    fun einheitEntfernen(index: Int) = if (sichtbareEinheiten.size <= 1) this
        else mitEinheiten(sichtbareEinheiten.filterIndexed { i, _ -> i != index })

    private fun mitEinheiten(neu: List<EinheitEntwurf>) = copy(einheiten = neu, einheitenzahl = neu.size.toString())

    /** Nächster Schritt; legt beim Verlassen von „Gebäude“ fehlende Einheiten bis zur gewünschten Anzahl an. */
    fun weiter(): ImmobilienEntwurf {
        val anzahl = PropertyFormInput.unitCount(einheitenzahl) ?: einheiten.size
        return copy(
            schritt = AnlegeSchritt.entries.getOrElse(schritt.ordinal + 1) { schritt },
            einheiten = einheiten + (einheiten.size until anzahl).map { EinheitEntwurf(standardName(it + 1)) }
        )
    }

    fun zurueck() = copy(schritt = AnlegeSchritt.entries.getOrElse(schritt.ordinal - 1) { schritt })

    /** Fehlermeldungen eines Schritts, nach Feld (siehe [ImmobilienFeld]) in Anzeigereihenfolge. */
    fun fehler(pruefen: AnlegeSchritt = schritt): Map<String, String> {
        val werte by lazy(LazyThreadSafetyMode.NONE) { pruefung().errors }
        fun aus(vararg felder: String) = felder.mapNotNull { feld -> werte[feld]?.let { feld to it } }
        return when (pruefen) {
            AnlegeSchritt.OBJEKT -> {
                val pflicht = PropertyFormInput.requiredErrors(name, strasse, objektart)
                listOfNotNull(pflicht["name"]?.let { ImmobilienFeld.NAME to it }, pflicht["address"]?.let { ImmobilienFeld.STRASSE to it }) +
                    aus(ImmobilienFeld.KAUFDATUM, ImmobilienFeld.KAUFPREIS)
            }
            AnlegeSchritt.GEBAEUDE -> aus(ImmobilienFeld.BAUJAHR, ImmobilienFeld.WOHNFLAECHE, ImmobilienFeld.GRUNDSTUECK) +
                listOfNotNull(anzahlFehler()?.let { ImmobilienFeld.ANZAHL to it })
            AnlegeSchritt.FINANZIERUNG -> aus(ImmobilienFeld.DARLEHENSBETRAG).ifEmpty {
                if (darlehensbetrag.isBlank() && (darlehen.isNotBlank() || bank.isNotBlank()))
                    listOf(ImmobilienFeld.DARLEHENSBETRAG to "Bitte den Darlehensbetrag angeben oder die anderen Felder leeren.")
                else emptyList()
            }
            AnlegeSchritt.EINHEITEN -> einheitenFehler()
            AnlegeSchritt.STEUERWERTE -> aus(ImmobilienFeld.GEBAEUDEANTEIL, ImmobilienFeld.BODENANTEIL)
        }.toMap(LinkedHashMap())
    }

    private fun anzahlFehler(): String? = when {
        PropertyFormInput.unitCount(einheitenzahl) != null -> null
        (einheitenzahl.trim().takeIf { Regex("[0-9]+").matches(it) }?.toBigInteger()?.signum() ?: 0) > 0 ->
            "Bitte höchstens ${PropertyFormInput.MAX_CREATION_UNITS} Einheiten eingeben."
        else -> "Bitte eine positive Ganzzahl für die Einheitenzahl eingeben; Dezimalzahlen und Minuszeichen sind nicht erlaubt."
    }

    private fun einheitenFehler(): List<Pair<String, String>> {
        val vergeben = HashSet<String>()
        return sichtbareEinheiten.flatMapIndexed { index, einheit ->
            val neu = vergeben.add(einheit.name.trim().lowercase())
            listOfNotNull(
                when {
                    einheit.name.isBlank() -> "Bitte für Einheit ${index + 1} einen Namen eingeben."
                    !neu -> "Bitte eindeutige Einheitsnamen vergeben."
                    else -> null
                }?.let { ImmobilienFeld.einheitName(index) to it },
                if (PropertyWizardInput.unitArea(einheit.flaeche) == null)
                    ImmobilienFeld.einheitFlaeche(index) to "Bitte für Einheit ${index + 1} eine gültige, nicht negative Wohnfläche eingeben."
                else null
            )
        }
    }

    internal fun pruefung() = PropertyWizardInput.validate(
        purchasePrice = kaufpreis, livingArea = wohnflaeche, landArea = grundstuecksflaeche, purchaseDate = kaufdatum,
        yearBuilt = baujahr, buildingValue = gebaeudeanteil, landValue = bodenanteil, loanAmount = darlehensbetrag
    )

    /** Vergleich der Einheitenflächen mit der Gesamtfläche; blockiert das Speichern nicht. */
    fun flaechenabgleich(): Flaechenabgleich {
        val flaechen = sichtbareEinheiten.map { PropertyWizardInput.unitArea(it.flaeche) ?: 0.0 }
        val gesamt = NumberFieldInput.nonNegative(wohnflaeche, optional = true).value ?: 0.0
        val ohne = flaechen.count { it <= 0.0 }
        return Flaechenabgleich(
            "Flächen prüfen: Einheiten ${GermanNumberInput.formatQuantity(flaechen.sum())}\u00A0m² · " +
                "Gesamtwohnfläche ${GermanNumberInput.formatQuantity(gesamt)}\u00A0m²",
            when {
                ohne > 0 -> "$ohne ${if (ohne == 1) "Einheit" else "Einheiten"} ohne Wohnfläche. Du kannst die Angaben später ergänzen."
                kotlin.math.abs(flaechen.sum() - gesamt) > 0.01 ->
                    "Die Summe der Einheiten weicht von der Gesamtwohnfläche ab. Du kannst die Angaben später ergänzen."
                else -> null
            }
        )
    }

    companion object {
        val OBJEKTARTEN = listOf("Eigentumswohnung", "Einfamilienhaus", "Mehrfamilienhaus", "Gewerbeeinheit", "Grundstück")
        fun neu() = ImmobilienEntwurf(UUID.randomUUID().toString())
        private fun standardName(nummer: Int) = "WE ${nummer.toString().padStart(2, '0')}"
        private fun freierName(vergeben: Set<String>, ab: Int) = generateSequence(ab) { it + 1 }.map(::standardName).first { it !in vergeben }
    }
}

internal data class Flaechenabgleich(val vergleich: String, val hinweis: String?)

/** Feldnamen; die festen Namen sind zugleich die Beschriftungen. */
internal object ImmobilienFeld {
    const val NAME = "Objektname"
    const val STRASSE = "Straße und Hausnummer"
    const val KAUFDATUM = PropertyWizardInput.PURCHASE_DATE
    const val KAUFPREIS = PropertyWizardInput.PURCHASE_PRICE
    const val BAUJAHR = PropertyWizardInput.YEAR_BUILT
    const val WOHNFLAECHE = PropertyWizardInput.LIVING_AREA
    const val GRUNDSTUECK = PropertyWizardInput.LAND_AREA
    const val ANZAHL = "Anzahl Einheiten"
    const val DARLEHENSBETRAG = PropertyWizardInput.LOAN_AMOUNT
    const val GEBAEUDEANTEIL = PropertyWizardInput.BUILDING_VALUE
    const val BODENANTEIL = PropertyWizardInput.LAND_VALUE
    fun einheitName(index: Int) = "einheit-$index-name"
    fun einheitFlaeche(index: Int) = "einheit-$index-flaeche"
    fun einheitIndex(feld: String): Int? = feld.split("-").takeIf { it.size == 3 && it[0] == "einheit" }?.get(1)?.toIntOrNull()
}

/**
 * Prüft einen Entwurf vollständig und übergibt Immobilie, Einheiten und optionales Darlehen zum Speichern.
 * Gefahrenstufe: ANLEGEN. Rückgängig: Immobilie archivieren.
 */
internal class ImmobilieAnlegen(
    private val speichern: (PropertyMetadata, List<WohneinheitStatus>, Loan?) -> Unit
) {
    sealed interface Ergebnis {
        data class Uebergeben(val propertyId: String) : Ergebnis
        data class Ungueltig(val schritt: AnlegeSchritt, val fehler: Map<String, String>) : Ergebnis
    }

    operator fun invoke(entwurf: ImmobilienEntwurf): Ergebnis {
        AnlegeSchritt.entries.forEach { schritt ->
            entwurf.fehler(schritt).takeIf { it.isNotEmpty() }?.let { return Ergebnis.Ungueltig(schritt, it) }
        }
        val werte = requireNotNull(entwurf.pruefung().values)
        val immobilie = PropertyMetadata(
            propertyId = entwurf.propertyId,
            name = entwurf.name,
            objektart = entwurf.objektart,
            adresse = listOf(entwurf.strasse, "${entwurf.plz} ${entwurf.ort}".trim()).filter(String::isNotBlank).joinToString(", "),
            baujahr = werte.yearBuilt,
            wohnflaeche = werte.livingArea,
            grundstuecksgroesse = werte.landArea,
            notariellesKaufdatum = entwurf.kaufdatum.trim(),
            wohneinheiten = "",
            gesamtKaufpreis = werte.purchasePrice,
            gebaeudewert = werte.buildingValue,
            grundUndBodenWert = werte.landValue
        )
        val einheiten = entwurf.sichtbareEinheiten.map {
            WohneinheitStatus(it.name, it.lage.ifBlank { it.name }, "Leerstand", "", 0.0,
                requireNotNull(PropertyWizardInput.unitArea(it.flaeche)), unitId = UUID.randomUUID().toString())
        }
        val darlehen = werte.loanAmount?.takeIf { it > 0.0 }?.let {
            Loan(bezeichnung = entwurf.darlehen.ifBlank { "Darlehen ${immobilie.name}" }, bank = entwurf.bank,
                darlehensbetrag = it, restschuld = it)
        }
        speichern(immobilie, einheiten, darlehen)
        return Ergebnis.Uebergeben(immobilie.propertyId)
    }
}
