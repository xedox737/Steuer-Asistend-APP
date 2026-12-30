package com.example.ui

import com.example.util.DateFormatUtils


import android.content.Context
import com.example.app.steuer.Bankmieten
import com.example.app.steuer.Mieteinnahmen
import com.example.app.steuer.Mietzahlung
import com.example.data.Loan
import com.example.data.PropertyMetadata
import com.example.data.Receipt
import com.example.data.TaxPropertyCalculator
import java.time.YearMonth
import java.util.Locale
import kotlin.math.abs

internal enum class TaxIssueSeverity { RED, YELLOW }
internal enum class ClosingCheckState { OK, REVIEW, BLOCKED }

internal data class TaxIssue(
    val title: String,
    val message: String,
    val severity: TaxIssueSeverity,
    val receipts: List<Receipt> = emptyList()
)

internal data class TaxBucket(
    val title: String,
    val amount: Double,
    val receipts: List<Receipt> = emptyList(),
    val note: String = "",
    val warning: Boolean = false,
    val payments: List<Mietzahlung> = emptyList()
)

internal data class AnnualTaxSummary(
    val year: Int,
    val totalIncome: Double,
    val totalExpenses: Double,
    val result: Double,
    val incomeBuckets: List<TaxBucket>,
    val expenseBuckets: List<TaxBucket>,
    val issues: List<TaxIssue>
) {
    val redCount: Int get() = issues.count { it.severity == TaxIssueSeverity.RED }
    val yellowCount: Int get() = issues.count { it.severity == TaxIssueSeverity.YELLOW }
}

internal data class UnitAnnualSummary(
    val name: String,
    val label: String,
    val income: Double,
    val expenses: Double,
    val receipts: List<Receipt>,
    val unitId: String,
    val payments: List<Mietzahlung> = emptyList()
) {
    val result: Double get() = income - expenses
}

internal data class AnnualRentRow(
    val unit: WohneinheitStatus,
    val expected: Double,
    val actual: Double,
    val missingMonths: List<Int>,
    val receipts: List<Receipt>,
    val payments: List<Mietzahlung> = emptyList()
) {
    val difference: Double get() = actual - expected
    val missing: Double get() = (expected - actual).coerceAtLeast(0.0)
}

internal data class AnnualClosingCheck(
    val title: String,
    val detail: String,
    val state: ClosingCheckState
)

internal data class AnlageVPreviewValue(
    val label: String,
    val amount: Double,
    val source: String,
    val checkStatus: String,
    val note: String = ""
)

internal const val ANNUAL_APPROVAL_PREFS = "annual_tax_approval_prefs"

/** Freigaben des Jahresabschlusses; Übersicht und Assistent lesen denselben Speicher. */
internal fun annualApprovalPrefs(context: android.content.Context) =
    com.example.data.PersistentPreferenceInventory.open(context, ANNUAL_APPROVAL_PREFS)

internal fun annualApprovalFingerprint(
    summary: AnnualTaxSummary,
    closingChecks: List<AnnualClosingCheck>,
    rentRows: List<AnnualRentRow>,
    receipts: List<Receipt>,
    metadata: PropertyMetadata,
    loans: List<Loan>
): String {
    val canonical = buildString {
        append("year=").append(summary.year).append('\n')
        append("income=").append(summary.totalIncome).append('\n')
        append("expenses=").append(summary.totalExpenses).append('\n')
        append("result=").append(summary.result).append('\n')
        summary.incomeBuckets.sortedBy { it.title }.forEach {
            append("I|").append(it.title).append('|').append(it.amount).append('\n')
        }
        summary.expenseBuckets.sortedBy { it.title }.forEach {
            append("E|").append(it.title).append('|').append(it.amount).append('|').append(it.warning).append('\n')
        }
        summary.issues.sortedWith(compareBy<TaxIssue> { it.title }.thenBy { it.severity.name }).forEach {
            append("ISSUE|").append(it.severity.name).append('|').append(it.title).append('|').append(it.receipts.size).append('\n')
        }
        closingChecks.sortedBy { it.title }.forEach {
            append("CHECK|").append(it.title).append('|').append(it.state.name).append('|').append(it.detail).append('\n')
        }
        rentRows.sortedBy { it.unit.name }.forEach {
            append("RENT|").append(it.unit.name).append('|').append(it.expected).append('|').append(it.actual)
                .append('|').append(it.missingMonths.joinToString(",")).append('\n')
        }
        receipts.filter { it.yearOrNull() == summary.year }
            .sortedWith(compareBy<Receipt> { it.internalId }.thenBy { it.id })
            .forEach { r ->
                append("R|").append(r.internalId).append('|').append(r.id).append('|').append(r.datum)
                    .append('|').append(r.bruttobetrag).append('|').append(r.hauptkategorie)
                    .append('|').append(r.unterkategorie).append('|').append(r.beschreibung)
                    .append('|').append(r.wohneinheit).append('|').append(r.freigabestatus)
                    .append('|').append(r.exportStatus).append('|').append(r.pruefstatus)
                    .append('|').append(r.syncStatus).append('\n')
            }
        append("META|").append(metadata.toString()).append('\n')
        loans.sortedBy { it.id }.forEach { append("LOAN|").append(it.toString()).append('\n') }
    }
    val digest = java.security.MessageDigest.getInstance("SHA-256")
        .digest(canonical.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}

internal fun Receipt.yearOrNull(): Int? = datum.take(4).toIntOrNull()

private fun receiptText(r: Receipt): String =
    (r.hauptkategorie + " " + r.unterkategorie + " " + r.beschreibung + " " + r.kontoNr).lowercase()

internal object AnnualTaxReceiptClassifier {
    fun isDeposit(r: Receipt): Boolean {
        // The broad main category contains the word "Kaution" for every rent receipt.
        // Deposit classification must therefore come from the specific booking semantics.
        val detail = (r.unterkategorie + " " + r.beschreibung).lowercase()
        return detail.contains("kaution")
    }

    fun isRentalIncome(r: Receipt): Boolean {
        if (isDeposit(r)) return false
        if (r.hauptkategorie == "Miete, Nebenkosten & Kaution") {
            val detail = (r.unterkategorie + " " + r.beschreibung).lowercase()
            return listOf("miete", "nebenkosten", "betriebskosten", "umlage").any { it in detail } ||
                r.unterkategorie.isBlank()
        }
        if (r.hauptkategorie == "Sonstige Einnahmen") {
            val text = receiptText(r)
            return text.contains("miete") || text.contains("betriebskosten") || text.contains("nebenkosten")
        }
        return false
    }
}

private fun isDeposit(r: Receipt): Boolean = AnnualTaxReceiptClassifier.isDeposit(r)
private fun isRentalIncome(r: Receipt): Boolean = AnnualTaxReceiptClassifier.isRentalIncome(r)

private fun isPrincipalOrLoanFlow(r: Receipt): Boolean {
    val text = receiptText(r)
    return text.contains("tilgung") || text.contains("kreditrate") || text.contains("darlehensrate") ||
        text.contains("kreditauszahlung") || text.contains("sondertilgung")
}

private fun isInterest(r: Receipt): Boolean =
    r.hauptkategorie == "Finanzierung, Kredite & Versicherungen" &&
        (r.unterkategorie.equals("Kreditzinsen", true) ||
            receiptText(r).contains("sollzins") || receiptText(r).contains("schuldzins"))

private fun afaForYear(metadata: PropertyMetadata, all: List<Receipt>, year: Int): Double {
    val phase1 = TaxPropertyCalculator.calculate(metadata, all)
    val startYear = phase1.afaStartDate.take(4).toIntOrNull() ?: return 0.0
    return when {
        year < startYear -> 0.0
        year == startYear -> phase1.firstYearAfa
        else -> phase1.annualAfa
    }
}

private fun classifyGenericExpense(r: Receipt): String {
    val text = receiptText(r)
    return when {
        text.contains("fahrt") || text.contains("kilometer") || text.contains("fahrtenbuch") -> "Fahrtkosten"
        text.contains("versicherung") || text.contains("rechtsschutz") -> "Versicherungen"
        text.contains("verwaltung") || text.contains("steuerberater") || text.contains("buchhaltung") ||
            text.contains("kontoführung") || text.contains("kontofuehrung") -> "Verwaltung & Beratung"
        text.contains("grundsteuer") || text.contains("wasser") || text.contains("abwasser") ||
            text.contains("müll") || text.contains("muell") || text.contains("strom") ||
            text.contains("heizung") || text.contains("schornstein") -> "Laufende Objektkosten"
        else -> "Sonstige Werbungskosten"
    }
}

internal fun buildUnitAnnualSummaries(
    year: Int,
    all: List<Receipt>,
    units: List<WohneinheitStatus>,
    propertyId: String,
    bank: Bankmieten = Bankmieten.LEER
): List<UnitAnnualSummary> {
    val rent = Mieteinnahmen.ermitteln(propertyId, all, bank)
    val yearReceipts = all.filter { it.yearOrNull() == year }
    return units.map { unit ->
        val payments = rent.imSteuerjahr(year).filter { it.zuordnung.unitId == PropertyUnitScopedData.stableUnitId(propertyId, unit) }
        val direct = yearReceipts.filter { ReceiptUnitResolver.belongs(it, propertyId, unit, units) }
        val income = direct.filter(::isRentalIncome).sumOf(rent::betrag) + payments.sumOf { it.betrag }
        val expenses = direct.filter {
            !isRentalIncome(it) && it.hauptkategorie != "Anschaffungskosten" && !isPrincipalOrLoanFlow(it)
        }.sumOf { it.bruttobetrag }
        UnitAnnualSummary(unit.name, unit.label, income, expenses, direct, unit.unitId, payments)
    }.filter { it.receipts.isNotEmpty() || it.income != 0.0 || it.expenses != 0.0 }
}

private fun fallbackTenantPeriod(unit: WohneinheitStatus, nk: Double, other: Double): TenantPeriod? {
    if (unit.status != "Vermietet") return null
    if (unit.mieter.isBlank() && unit.kaltmiete <= 0.0 && nk <= 0.0 && other <= 0.0) return null
    return TenantPeriod(
        -unit.unitId.ifBlank { unit.name }.hashCode().toLong(),
        unit.name,
        unit.mieter,
        unit.mietvertragsstart,
        "",
        unit.kaltmiete,
        nk,
        other
    )
}

private fun expectedInMonth(period: TenantPeriod, month: YearMonth): Double =
    TenantHistoryStore.expectedInMonth(period, month)

internal fun buildAnnualRentRows(
    context: Context,
    year: Int,
    all: List<Receipt>,
    units: List<WohneinheitStatus>,
    propertyId: String = "",
    bank: Bankmieten = Bankmieten.LEER
): List<AnnualRentRow> {
    val rent = Mieteinnahmen.ermitteln(propertyId, all.filter(com.example.util.DatevReceiptEligibility::isAccountingApproved), bank)
    val rentPrefs = com.example.data.PersistentPreferenceInventory.open(context, "rent_plan_prefs")
    return units.map { unit ->
        val nk = if (propertyId.isNotBlank()) PropertyUnitScopedData.rentValue(context, propertyId, unit, "nk")
            else rentPrefs.getFloat("nk_${unit.name}", 0f).toDouble()
        val other = if (propertyId.isNotBlank()) PropertyUnitScopedData.rentValue(context, propertyId, unit, "other")
            else rentPrefs.getFloat("other_${unit.name}", 0f).toDouble()
        val stored = if (propertyId.isNotBlank()) {
            val stableUnitId = PropertyUnitScopedData.stableUnitId(propertyId, unit)
            TenantHistoryStore.load(context, propertyId, stableUnitId, unit.name)
        } else {
            TenantHistoryStore.load(context, unit.name)
        }
        val periods = if (stored.isNotEmpty()) stored else listOfNotNull(fallbackTenantPeriod(unit, nk, other))
        val expected = TenantHistoryStore.expectedForYear(periods, year)
        val unitReceipts = all.filter {
            it.yearOrNull() == year &&
                ReceiptUnitResolver.belongs(it, propertyId, unit, units) &&
                isRentalIncome(it) &&
                com.example.util.DatevReceiptEligibility.isAccountingApproved(it)
        }
        // Die Mietprüfung vergleicht je Mietmonat; für die Einnahmen zählt dagegen das Jahr des Geldeingangs.
        val payments = rent.zahlungen.filter {
            it.zuordnung.unitId == PropertyUnitScopedData.stableUnitId(propertyId, unit) && it.zuordnung.rentMonth.startsWith("$year-")
        }
        val actual = unitReceipts.sumOf(rent::betrag) + payments.sumOf { it.betrag }
        val missingMonths = (1..12).filter { monthNo ->
            val month = YearMonth.of(year, monthNo)
            val monthExpected = periods.sumOf { expectedInMonth(it, month) }
            val monthActual = unitReceipts.filter { it.datum.take(7) == month.toString() }.sumOf(rent::betrag) +
                payments.filter { it.zuordnung.rentMonth == month.toString() }.sumOf { it.betrag }
            monthExpected > 0.01 && monthActual + 0.01 < monthExpected
        }
        AnnualRentRow(unit, expected, actual, missingMonths, unitReceipts, payments)
    }.filter { it.expected > 0.01 || it.actual > 0.01 }
}

internal fun buildAnnualTaxSummary(
    context: Context,
    year: Int,
    all: List<Receipt>,
    metadata: PropertyMetadata,
    loans: List<Loan>,
    bank: Bankmieten = Bankmieten.LEER
): AnnualTaxSummary {
    val yearReceipts = all.filter { it.yearOrNull() == year }
    val approvedAll = all.filter(com.example.util.DatevReceiptEligibility::isAccountingApproved)
    val receipts = approvedAll.filter { it.yearOrNull() == year }
    val excludedFromAnnualValues = yearReceipts.filterNot(com.example.util.DatevReceiptEligibility::isAccountingApproved)
    val phase1 = TaxPropertyCalculator.calculate(metadata, approvedAll)
    val rentalReceipts = receipts.filter(::isRentalIncome)
    val rent = Mieteinnahmen.ermitteln(metadata.propertyId, approvedAll, bank)
    val rentPayments = rent.imSteuerjahr(year)
    val regularRental = rentalReceipts.filter { it.hauptkategorie == "Miete, Nebenkosten & Kaution" }
    val otherRental = rentalReceipts.filter { it.hauptkategorie == "Sonstige Einnahmen" }

    val assignmentPrefs = com.example.data.PersistentPreferenceInventory.open(context, "loan_interest_assignments")
    val loansById = loans.associateBy { it.id }
    val interestReceipts = receipts.filter(::isInterest)
    val assignedInterest = interestReceipts.mapNotNull { r ->
        loansById[assignmentPrefs.getInt("receipt_${r.id}", 0)]?.let { r to it }
    }
    val debtInterest = assignedInterest.sumOf { (r, loan) ->
        r.bruttobetrag * loan.vermietungsanteilProzent.coerceIn(0.0, 100.0) / 100.0
    }

    val afa = afaForYear(metadata, approvedAll, year)
    val renovationReceipts = receipts.filter {
        it.hauptkategorie == "Renovierungs- / Reparaturkosten & Investitionen"
    }
    val inMonitor = phase1.monitorStartDate.take(4).toIntOrNull()?.let { start ->
        phase1.monitorEndDate.take(4).toIntOrNull()?.let { end -> year in start..end }
    } ?: false
    val renovationBlocked = phase1.is15PercentExceeded && inMonitor
    val renovationDeductible = if (renovationBlocked) 0.0 else renovationReceipts.sumOf { it.bruttobetrag }

    val otherFinancing = receipts.filter {
        it.hauptkategorie == "Finanzierung, Kredite & Versicherungen" &&
            !isInterest(it) && !isPrincipalOrLoanFlow(it)
    }
    val generic = receipts.filter {
        !isRentalIncome(it) && it.hauptkategorie !in setOf(
            "Anschaffungskosten",
            "Finanzierung, Kredite & Versicherungen",
            "Renovierungs- / Reparaturkosten & Investitionen"
        )
    }
    val grouped = generic.groupBy(::classifyGenericExpense)

    val incomeBuckets = listOf(
        TaxBucket(
            "Mieten & umlagefähige Nebenkosten",
            regularRental.sumOf(rent::betrag) + rentPayments.sumOf { it.betrag },
            regularRental,
            if (rentPayments.isEmpty()) "Kautionen ausgeschlossen"
            else "Kautionen ausgeschlossen. Mit Bankbuchungen verknüpfte Belege zählen nicht doppelt.",
            payments = rentPayments
        ),
        TaxBucket(
            "Sonstige Einnahmen aus Vermietung",
            otherRental.sumOf(rent::betrag),
            otherRental
        )
    ).filter { it.amount != 0.0 || it.receipts.isNotEmpty() || it.payments.isNotEmpty() }

    val expenseBuckets = mutableListOf(
        TaxBucket(
            "Schuldzinsen",
            debtInterest,
            assignedInterest.map { it.first },
            "Zugeordnete Zinsbelege × Vermietungsanteil"
        ),
        TaxBucket(
            "AfA Gebäude",
            afa,
            note = "Aus Objekt-Stammdaten und AfA-Bemessungsgrundlage"
        ),
        TaxBucket(
            "Erhaltungsaufwand / Reparaturen",
            renovationDeductible,
            renovationReceipts,
            if (renovationBlocked) "Nicht als Sofortaufwand angesetzt: 15-%-Prüfung erforderlich"
            else "Vorläufiger Sofortaufwand; steuerlich prüfen",
            renovationBlocked
        ),
        TaxBucket(
            "Weitere Finanzierungskosten",
            otherFinancing.sumOf { it.bruttobetrag },
            otherFinancing,
            "Tilgung und Darlehensauszahlung ausgeschlossen"
        )
    )
    listOf(
        "Verwaltung & Beratung",
        "Versicherungen",
        "Laufende Objektkosten",
        "Fahrtkosten",
        "Sonstige Werbungskosten"
    ).forEach { title ->
        grouped[title].orEmpty().takeIf { it.isNotEmpty() }?.let {
            expenseBuckets += TaxBucket(title, it.sumOf { r -> r.bruttobetrag }, it)
        }
    }

    val issues = mutableListOf<TaxIssue>()
    val unassignedInterest = interestReceipts.filter {
        loansById[assignmentPrefs.getInt("receipt_${it.id}", 0)] == null
    }
    if (unassignedInterest.isNotEmpty()) {
        issues += TaxIssue(
            "Schuldzinsen ohne Darlehenszuordnung",
            "${unassignedInterest.size} Zinsbeleg(e) ohne gültiges Darlehen.",
            TaxIssueSeverity.RED,
            unassignedInterest
        )
    }

    val rentWithoutUnit = rentalReceipts.filter {
        it.wohneinheit.isBlank() || it.wohneinheit == "Gesamtobjekt / Allgemein"
    }
    if (rentWithoutUnit.isNotEmpty()) {
        issues += TaxIssue(
            "Miete ohne Wohneinheit",
            "${rentWithoutUnit.size} Miet-/Nebenkostenbeleg(e) ohne konkrete Wohneinheit.",
            TaxIssueSeverity.YELLOW,
            rentWithoutUnit
        )
    }

    val possibleDoubles = rent.moeglicheDubletten(rentalReceipts)
    if (possibleDoubles.isNotEmpty()) {
        issues += TaxIssue(
            "Miete möglicherweise doppelt erfasst",
            "${possibleDoubles.size} Mietbeleg(e) stimmen mit einer zugeordneten Bankbuchung überein, sind aber nicht damit verknüpft. Beide zählen derzeit.",
            TaxIssueSeverity.YELLOW,
            possibleDoubles
        )
    }

    val open = yearReceipts.filter { it.freigabestatus != "FREIGEGEBEN" }
    if (open.isNotEmpty()) {
        issues += TaxIssue(
            "Nicht freigegebene Belege",
            "${open.size} Beleg(e) noch nicht steuerlich freigegeben.",
            TaxIssueSeverity.YELLOW,
            open
        )
    }

    val review = yearReceipts.filter {
        it.exportStatus == "ZU_PRUEFEN" || it.pruefstatus == "UNGEPRUEFT" || it.syncStatus == "REVIEW_REQUIRED"
    }
    if (review.isNotEmpty()) {
        issues += TaxIssue(
            "Belege mit Prüfstatus",
            "${review.size} Beleg(e) benötigen noch Prüfung.",
            TaxIssueSeverity.YELLOW,
            review
        )
    }

    if (excludedFromAnnualValues.isNotEmpty()) {
        issues += TaxIssue(
            "Nicht in Jahreswerten berücksichtigt",
            "${excludedFromAnnualValues.size} Beleg(e) sind nicht vollständig DATEV-freigegeben und wurden aus den verbindlichen Jahreswerten ausgeschlossen.",
            TaxIssueSeverity.YELLOW,
            excludedFromAnnualValues
        )
    }

    if (phase1.allocationNeedsReview) {
        issues += TaxIssue(
            "Kaufpreisaufteilung prüfen",
            "Gebäude und Grund/Boden weichen um ${NumberFormatter.format(abs(phase1.allocationDifference))} vom Gesamtkaufpreis ab.",
            TaxIssueSeverity.RED
        )
    }
    if (phase1.is15PercentExceeded) {
        issues += TaxIssue(
            "15-%-Grenze überschritten",
            "Betroffene Sanierungskosten werden nicht automatisch als Sofortaufwand angesetzt.",
            TaxIssueSeverity.RED,
            renovationReceipts
        )
    } else if (phase1.limitUsagePercent >= 80.0) {
        issues += TaxIssue(
            "15-%-Grenze nähert sich",
            "Monitor: ${"%.1f".format(phase1.limitUsagePercent)} %.",
            TaxIssueSeverity.YELLOW,
            renovationReceipts
        )
    }

    if (phase1.estimatedNetCount > 0) {
        val ids = phase1.monitorDetails.filter { it.included && it.estimatedNet }.map { it.displayId }.toSet()
        issues += TaxIssue(
            "Nettobeträge im 15-%-Monitor geschätzt",
            "Bei ${phase1.estimatedNetCount} Beleg(en) wurde netto geschätzt.",
            TaxIssueSeverity.YELLOW,
            all.filter { it.getEffectiveDisplayId() in ids }
        )
    }

    val duplicates = yearReceipts.filter { it.internalId.isNotBlank() }
        .groupBy { it.internalId }
        .filterValues { it.size > 1 }
        .values
        .flatten()
    if (duplicates.isNotEmpty()) {
        issues += TaxIssue(
            "Doppelte Beleg-ID erkannt",
            "Doppelte stabile Beleg-IDs vorhanden.",
            TaxIssueSeverity.RED,
            duplicates
        )
    }

    val totalIncome = incomeBuckets.sumOf { it.amount }
    val totalExpenses = expenseBuckets.sumOf { it.amount }
    return AnnualTaxSummary(
        year,
        totalIncome,
        totalExpenses,
        totalIncome - totalExpenses,
        incomeBuckets,
        expenseBuckets,
        issues
    )
}

internal fun buildAnnualClosingChecks(
    summary: AnnualTaxSummary,
    rentRows: List<AnnualRentRow>,
    metadata: PropertyMetadata,
    allReceipts: List<Receipt>
): List<AnnualClosingCheck> {
    val phase1 = TaxPropertyCalculator.calculate(metadata, allReceipts)
    val rentMissing = rentRows.sumOf { it.missing }
    val rentMonths = rentRows.sumOf { it.missingMonths.size }
    val titles = summary.issues.map { it.title }.toSet()
    val afa = summary.expenseBuckets.firstOrNull { it.title == "AfA Gebäude" }?.amount ?: 0.0

    return listOf(
        AnnualClosingCheck(
            "Mieteinnahmen abgeglichen",
            if (rentMissing <= 0.01 && rentMonths == 0)
                "Jahres-Soll und erfasste Zahlungen ohne offene Unterdeckung."
            else "${NumberFormatter.format(rentMissing)} Unterdeckung; $rentMonths auffällige Monatszuordnung(en).",
            if (rentMissing <= 0.01 && rentMonths == 0) ClosingCheckState.OK else ClosingCheckState.REVIEW
        ),
        AnnualClosingCheck(
            "Belege freigegeben",
            if ("Nicht freigegebene Belege" !in titles && "Belege mit Prüfstatus" !in titles)
                "Keine offenen Freigabe-/Prüfstatus gefunden."
            else "Es bestehen noch offene oder zu prüfende Belege.",
            if ("Nicht freigegebene Belege" !in titles && "Belege mit Prüfstatus" !in titles)
                ClosingCheckState.OK else ClosingCheckState.REVIEW
        ),
        AnnualClosingCheck(
            "Schuldzinsen zugeordnet",
            if ("Schuldzinsen ohne Darlehenszuordnung" !in titles)
                "Alle erkannten Schuldzinsen sind einem gültigen Darlehen zugeordnet."
            else "Mindestens ein Schuldzins-Beleg hat keine gültige Darlehenszuordnung.",
            if ("Schuldzinsen ohne Darlehenszuordnung" !in titles)
                ClosingCheckState.OK else ClosingCheckState.BLOCKED
        ),
        AnnualClosingCheck(
            "AfA-Grundlage plausibel",
            when {
                phase1.allocationNeedsReview -> "Kaufpreisaufteilung Gebäude/Grund und Boden ist nicht schlüssig."
                afa <= 0.0 -> "Für das gewählte Jahr wurde keine AfA ermittelt; Stammdaten prüfen."
                else -> "AfA ${NumberFormatter.format(afa)}; Kaufpreisaufteilung rechnerisch plausibel."
            },
            when {
                phase1.allocationNeedsReview -> ClosingCheckState.BLOCKED
                afa <= 0.0 -> ClosingCheckState.REVIEW
                else -> ClosingCheckState.OK
            }
        ),
        AnnualClosingCheck(
            "15-%-Sanierungsmonitor",
            when {
                phase1.is15PercentExceeded -> "Grenze überschritten; steuerliche Behandlung der betroffenen Maßnahmen muss geklärt werden."
                phase1.limitUsagePercent >= 80.0 -> "Monitor bei ${"%.1f".format(phase1.limitUsagePercent)} %; vor Abschluss prüfen."
                else -> "Monitor bei ${"%.1f".format(phase1.limitUsagePercent)} %; kein automatischer Grenzkonflikt."
            },
            when {
                phase1.is15PercentExceeded -> ClosingCheckState.BLOCKED
                phase1.limitUsagePercent >= 80.0 || phase1.estimatedNetCount > 0 -> ClosingCheckState.REVIEW
                else -> ClosingCheckState.OK
            }
        ),
        AnnualClosingCheck(
            "Miet-/Belegzuordnungen vollständig",
            when {
                "Miete ohne Wohneinheit" in titles -> "Mindestens eine Miet-/Nebenkostenzahlung ist keiner Wohneinheit zugeordnet."
                "Miete möglicherweise doppelt erfasst" in titles -> "Mietbeleg und Bankbuchung könnten dieselbe Zahlung sein; bitte verknüpfen."
                else -> "Keine erfasste Mietzahlung ohne Wohneinheit erkannt."
            },
            if ("Miete ohne Wohneinheit" !in titles && "Miete möglicherweise doppelt erfasst" !in titles) ClosingCheckState.OK else ClosingCheckState.REVIEW
        ),
        AnnualClosingCheck(
            "Keine Dubletten",
            if ("Doppelte Beleg-ID erkannt" !in titles)
                "Keine doppelte stabile Beleg-ID im Steuerjahr erkannt."
            else "Doppelte stabile Beleg-IDs müssen vor dem Abschluss bereinigt werden.",
            if ("Doppelte Beleg-ID erkannt" !in titles) ClosingCheckState.OK else ClosingCheckState.BLOCKED
        )
    )
}

internal fun buildAnlageVPreview(
    summary: AnnualTaxSummary,
    closingChecks: List<AnnualClosingCheck>
): Pair<List<AnlageVPreviewValue>, List<AnlageVPreviewValue>> {
    fun stateFor(vararg titles: String): String {
        val states = closingChecks.filter { it.title in titles }.map { it.state }
        return when {
            states.any { it == ClosingCheckState.BLOCKED } -> "KRITISCH"
            states.any { it == ClosingCheckState.REVIEW } -> "PRÜFEN"
            else -> "OK"
        }
    }

    fun sourceFor(bucket: TaxBucket): String = when (bucket.title) {
        "Mieten & umlagefähige Nebenkosten", "Sonstige Einnahmen aus Vermietung" ->
            "${bucket.receipts.size} erfasste Einnahmebeleg(e)" +
                (if (bucket.payments.isEmpty()) "" else " und ${bucket.payments.size} zugeordnete Bankzahlung(en)") + "; Kautionen ausgeschlossen"
        "Schuldzinsen" ->
            "${bucket.receipts.size} zugeordnete Zinsbeleg(e) + Vermietungsanteil des Darlehens"
        "AfA Gebäude" ->
            "Objekt-Stammdaten + Kaufpreisaufteilung + AfA-Berechnung"
        "Erhaltungsaufwand / Reparaturen" ->
            "${bucket.receipts.size} Sanierungs-/Reparaturbeleg(e) + 15-%-Monitor"
        else -> "${bucket.receipts.size} zugeordnete Beleg(e)"
    }

    fun statusFor(bucket: TaxBucket): String = when (bucket.title) {
        "Mieten & umlagefähige Nebenkosten", "Sonstige Einnahmen aus Vermietung" ->
            stateFor("Mieteinnahmen abgeglichen", "Miet-/Belegzuordnungen vollständig", "Belege freigegeben")
        "Schuldzinsen" -> stateFor("Schuldzinsen zugeordnet", "Belege freigegeben")
        "AfA Gebäude" -> stateFor("AfA-Grundlage plausibel")
        "Erhaltungsaufwand / Reparaturen" -> stateFor("15-%-Sanierungsmonitor", "Belege freigegeben")
        else -> stateFor("Belege freigegeben", "Keine Dubletten")
    }

    val income = summary.incomeBuckets.map { bucket ->
        AnlageVPreviewValue(
            label = bucket.title,
            amount = bucket.amount,
            source = sourceFor(bucket),
            checkStatus = statusFor(bucket),
            note = if (bucket.title.startsWith("Mieten"))
                "Tatsächlich erfasste Zahlungen; Kautionen ausgeschlossen"
            else bucket.note
        )
    }
    val expenses = summary.expenseBuckets.map { bucket ->
        AnlageVPreviewValue(
            label = bucket.title,
            amount = bucket.amount,
            source = sourceFor(bucket),
            checkStatus = statusFor(bucket),
            note = bucket.note
        )
    }
    return income to expenses
}


internal fun buildAdvisorAnnualSummary(
    context: Context,
    year: Int,
    receipts: List<Receipt>,
    metadata: PropertyMetadata,
    loans: List<Loan>,
    units: List<WohneinheitStatus>,
    bank: Bankmieten = Bankmieten.LEER
): com.example.util.AdvisorAnnualSummary {
    val summary = buildAnnualTaxSummary(context, year, receipts, metadata, loans, bank)
    val rentRows = buildAnnualRentRows(context, year, receipts, units, metadata.propertyId, bank)
    val closingChecks = buildAnnualClosingChecks(summary, rentRows, metadata, receipts)
    val preview = buildAnlageVPreview(summary, closingChecks)
    val dataFingerprint = annualApprovalFingerprint(
        summary,
        closingChecks,
        rentRows,
        receipts,
        metadata,
        loans
    )
    val approvalPrefs = annualApprovalPrefs(context)
    val approvalScope = metadata.propertyId.takeIf(String::isNotBlank)
    val scopedFingerprintKey = approvalScope?.let { "fingerprint_${it}_$year" }
    val scopedApprovedAtKey = approvalScope?.let { "approved_at_${it}_$year" }
    val approvedFingerprint = (scopedFingerprintKey?.let { approvalPrefs.getString(it, null) }
        ?: approvalPrefs.getString("fingerprint_$year", "")).orEmpty()
    val approvedAt = (scopedApprovedAtKey?.let { approvalPrefs.getString(it, null) }
        ?: approvalPrefs.getString("approved_at_$year", "")).orEmpty()
    val approvalIsCurrent =
        approvedFingerprint.isNotBlank() && approvedFingerprint == dataFingerprint
    val phase1 = TaxPropertyCalculator.calculate(metadata, receipts)

    val yearReceipts = receipts.filter { it.yearOrNull() == year }
    val exportEligibleReceipts = yearReceipts.filter {
        com.example.util.DatevReceiptEligibility.issues(it).isEmpty()
    }
    val originalsByReceipt = exportEligibleReceipts.associateWith {
        com.example.util.DatevOriginalAttachmentPolicy.resolve(it)
    }
    val attachedOriginals = originalsByReceipt
        .filterValues { it != null }
        .keys
        .map { it.getEffectiveDisplayId() }
    val missingOriginals = originalsByReceipt
        .filterValues { it == null }
        .keys
        .map { it.getEffectiveDisplayId() }

    fun money(value: Double): String =
        java.text.NumberFormat.getCurrencyInstance(Locale.GERMANY).format(value)

    fun percent(value: Double): String =
        "${GermanNumberInput.formatQuantity(value, minimumDecimals = 2)} %"

    fun area(value: Double): String =
        "${GermanNumberInput.formatQuantity(value, minimumDecimals = 2)} m²"

    fun germanDate(value: String): String = DateFormatUtils.safeFormat(value)

    val propertyOverview = buildList {
        if (metadata.name.isNotBlank()) add("Objektbezeichnung: ${metadata.name}")
        if (metadata.adresse.isNotBlank()) add("Adresse: ${metadata.adresse}")
        if (metadata.baujahr > 0) add("Baujahr: ${metadata.baujahr}")
        if (metadata.wohneinheiten.isNotBlank()) {
            add("Wohneinheiten: ${com.example.data.UnitIdentity.display(metadata.wohneinheiten)}")
        }
        if (metadata.wohnflaeche > 0.0) add("Wohnfläche: ${area(metadata.wohnflaeche)}")
        if (metadata.grundstuecksgroesse > 0.0) {
            add("Grundstücksgröße: ${area(metadata.grundstuecksgroesse)}")
        }
        if (metadata.gesamtKaufpreis > 0.0) {
            add("Gesamtkaufpreis: ${money(metadata.gesamtKaufpreis)}")
        }
        if (phase1.buildingPurchaseShare > 0.0) {
            add("Gebäudeanteil Kaufpreis: ${money(phase1.buildingPurchaseShare)}")
        }
        if (phase1.landPurchaseShare > 0.0) {
            add("Grund und Boden: ${money(phase1.landPurchaseShare)}")
        }
        if (metadata.kaufpreisAufteilungQuelle.isNotBlank()) {
            add("Quelle der Kaufpreisaufteilung: ${metadata.kaufpreisAufteilungQuelle}")
        }
        if (metadata.notariellesKaufdatum.isNotBlank()) {
            add("Notarielles Kaufdatum: ${germanDate(metadata.notariellesKaufdatum)}")
        }
        if (metadata.uebergangNutzenLasten.isNotBlank()) {
            add("Übergang Nutzen und Lasten: ${germanDate(metadata.uebergangNutzenLasten)}")
        }
        if (phase1.buildingAcquisitionCosts > 0.0) {
            add("AfA-Bemessungsgrundlage Gebäude: ${money(phase1.buildingAcquisitionCosts)}")
        }
        if (phase1.afaRatePercent > 0.0) {
            add("AfA-Satz: ${percent(phase1.afaRatePercent)}")
        }
        if (phase1.annualAfa > 0.0) {
            add("AfA pro vollem Jahr: ${money(phase1.annualAfa)}")
        }
        if (phase1.firstYearAfa > 0.0) {
            add("Zeitanteilige AfA im Anschaffungsjahr: ${money(phase1.firstYearAfa)}")
        }
        if (phase1.afaStartDate.isNotBlank()) {
            add("AfA-Beginn: ${germanDate(phase1.afaStartDate)}")
        }
    }

    val financing = loans.flatMapIndexed { index, loan ->
        buildList {
            val title = loan.bezeichnung.ifBlank { "Darlehen ${index + 1}" }
            add("Darlehen ${index + 1}: $title")
            if (loan.bank.isNotBlank()) add("  Bank: ${loan.bank}")
            if (loan.darlehensbetrag > 0.0) {
                add("  Darlehensbetrag: ${money(loan.darlehensbetrag)}")
            }
            if (loan.restschuld > 0.0) add("  Restschuld: ${money(loan.restschuld)}")
            if (loan.sollzinsProzent > 0.0) {
                add("  Sollzins: ${percent(loan.sollzinsProzent)}")
            }
            if (loan.tilgungProzent > 0.0) {
                add("  Tilgung: ${percent(loan.tilgungProzent)}")
            }
            if (loan.monatlicheRate > 0.0) {
                add("  Monatsrate: ${money(loan.monatlicheRate)}")
            }
            if (loan.startDatum.isNotBlank()) {
                add("  Startdatum: ${germanDate(loan.startDatum)}")
            }
            if (loan.zinsbindungBis.isNotBlank()) {
                add("  Zinsbindung bis: ${germanDate(loan.zinsbindungBis)}")
            }
            if (loan.laufzeitBis.isNotBlank()) {
                add("  Laufzeit bis: ${germanDate(loan.laufzeitBis)}")
            }
            add("  Vermietungsanteil: ${percent(loan.vermietungsanteilProzent)}")
            if (loan.notiz.isNotBlank()) add("  Notiz: ${loan.notiz}")
            if (!loan.aktiv) add("  Status: Inaktiv")
        }
    }

    val renovationsAndAfa = buildList {
        if (phase1.afaStartDate.isNotBlank()) {
            add("AfA-Beginn: ${germanDate(phase1.afaStartDate)}")
        }
        if (phase1.buildingAcquisitionCosts > 0.0) {
            add("AfA-Bemessungsgrundlage: ${money(phase1.buildingAcquisitionCosts)}")
        }
        if (phase1.annualAfa > 0.0) add("Jährliche AfA: ${money(phase1.annualAfa)}")
        if (phase1.monitorStartDate.isNotBlank() && phase1.monitorEndDate.isNotBlank()) {
            add(
                "15-%-Prüfzeitraum: ${germanDate(phase1.monitorStartDate)} bis " +
                    germanDate(phase1.monitorEndDate)
            )
        }
        if (phase1.limit15Percent > 0.0) {
            add("15-%-Grenze: ${money(phase1.limit15Percent)}")
            add("Berücksichtigte Modernisierungskosten netto: " +
                money(phase1.relevantModernizationNet))
            add("Auslastung der 15-%-Grenze: ${percent(phase1.limitUsagePercent)}")
            add(
                "Status 15-%-Monitor: " +
                    if (phase1.is15PercentExceeded) "Grenze überschritten – steuerlich prüfen"
                    else "Grenze nach aktuellem Datenstand nicht überschritten"
            )
        }
    }

    return com.example.util.AdvisorAnnualSummary(
        year = year,
        propertyTitle = metadata.name.ifBlank { "Immobilienobjekt" },
        closingStatus = when {
            closingChecks.any { it.state == ClosingCheckState.BLOCKED } -> "KRITISCH"
            closingChecks.any { it.state == ClosingCheckState.REVIEW } -> "PRÜFEN"
            else -> "OK"
        },
        manualApprovalCurrent = approvalIsCurrent,
        approvedAt = approvedAt,
        dataFingerprint = dataFingerprint,
        approvedFingerprint = approvedFingerprint,
        criticalAnnualIssues = summary.redCount,
        criticalClosingChecks = closingChecks.count {
            it.state == ClosingCheckState.BLOCKED
        },
        missingRequiredOriginals = missingOriginals,
        totalIncome = summary.totalIncome,
        totalExpenses = summary.totalExpenses,
        result = summary.result,
        propertyOverview = propertyOverview,
        financing = financing,
        rentOverview = rentRows.map {
            "${it.unit.label}: Soll ${money(it.expected)}, Ist ${money(it.actual)}, " +
                "Differenz ${money(it.difference)}"
        },
        renovationsAndAfa = renovationsAndAfa,
        incomeValues = preview.first.map {
            com.example.util.AdvisorAnnualValue(
                it.label,
                it.amount,
                it.source,
                it.checkStatus,
                it.note
            )
        },
        expenseValues = preview.second.map {
            com.example.util.AdvisorAnnualValue(
                it.label,
                it.amount,
                it.source,
                it.checkStatus,
                it.note
            )
        },
        openIssues = summary.issues.map {
            "${it.severity.name}: ${it.title} – ${it.message}"
        } + closingChecks.filter { it.state != ClosingCheckState.OK }.map {
            "${it.state.name}: ${it.title} – ${it.detail}"
        },
        attachedOriginalDocuments = attachedOriginals
    )
}


internal fun buildAdvisorPortfolioAnnualSummary(
    context: Context,
    year: Int,
    receipts: List<Receipt>,
    properties: List<PropertyMetadata>,
    loans: List<Loan>,
    unitsByProperty: Map<String, List<WohneinheitStatus>>,
    bank: Bankmieten = Bankmieten.LEER
): com.example.util.AdvisorAnnualSummary {
    val scopedProperties = properties.filter { property ->
        receipts.any { it.propertyId == property.propertyId } ||
            loans.any { it.propertyId == property.propertyId } ||
            bank.zuordnungen.any { it.propertyId == property.propertyId }
    }.ifEmpty { properties.take(1) }

    val summaries = scopedProperties.map { property ->
        buildAdvisorAnnualSummary(
            context = context,
            year = year,
            receipts = receipts.filter { it.propertyId == property.propertyId },
            metadata = property,
            loans = loans.filter { it.propertyId == property.propertyId },
            units = unitsByProperty[property.propertyId].orEmpty(),
            bank = bank
        )
    }
    if (summaries.size == 1) return summaries.single()

    val digestInput = summaries.sortedBy { it.propertyTitle }
        .joinToString("|") { it.dataFingerprint }
    val portfolioFingerprint = java.security.MessageDigest.getInstance("SHA-256")
        .digest(digestInput.toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    val allApproved = summaries.isNotEmpty() && summaries.all { it.manualApprovalCurrent }

    fun prefixed(summary: com.example.util.AdvisorAnnualSummary, lines: List<String>): List<String> =
        lines.map { "[${summary.propertyTitle}] $it" }

    return com.example.util.AdvisorAnnualSummary(
        year = year,
        propertyTitle = "Portfolio (${summaries.size} Immobilien)",
        closingStatus = when {
            summaries.any { it.closingStatus == "KRITISCH" } -> "KRITISCH"
            summaries.any { it.closingStatus == "PRÜFEN" } -> "PRÜFEN"
            else -> "OK"
        },
        manualApprovalCurrent = allApproved,
        approvedAt = summaries.map { it.approvedAt }.filter(String::isNotBlank).minOrNull().orEmpty(),
        dataFingerprint = portfolioFingerprint,
        approvedFingerprint = if (allApproved) portfolioFingerprint else "",
        criticalAnnualIssues = summaries.sumOf { it.criticalAnnualIssues },
        criticalClosingChecks = summaries.sumOf { it.criticalClosingChecks },
        missingRequiredOriginals = summaries.flatMap { it.missingRequiredOriginals }.distinct(),
        totalIncome = summaries.sumOf { it.totalIncome },
        totalExpenses = summaries.sumOf { it.totalExpenses },
        result = summaries.sumOf { it.result },
        propertyOverview = summaries.flatMap { prefixed(it, it.propertyOverview) },
        financing = summaries.flatMap { prefixed(it, it.financing) },
        rentOverview = summaries.flatMap { prefixed(it, it.rentOverview) },
        renovationsAndAfa = summaries.flatMap { prefixed(it, it.renovationsAndAfa) },
        incomeValues = summaries.flatMap { summary ->
            summary.incomeValues.map { value -> value.copy(label = "[${summary.propertyTitle}] ${value.label}") }
        },
        expenseValues = summaries.flatMap { summary ->
            summary.expenseValues.map { value -> value.copy(label = "[${summary.propertyTitle}] ${value.label}") }
        },
        openIssues = summaries.flatMap { prefixed(it, it.openIssues) },
        attachedOriginalDocuments = summaries.flatMap { it.attachedOriginalDocuments }.distinct()
    )
}
