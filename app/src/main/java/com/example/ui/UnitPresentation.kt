package com.example.ui

import com.example.data.ManagedDocument
import com.example.data.ManagedDocumentType
import com.example.util.DateFormatUtils
import java.time.LocalDate
import java.time.Period
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Anzeigeregeln für Einheitenübersicht und Einheit-Detail. Ohne Compose, ohne Schreibzugriffe. */

internal const val UNIT_STATUS_RENTED = "Vermietet"
internal const val UNIT_STATUS_NOTICE = "Kündigung / Auszug geplant"

/** Bei geplantem Auszug läuft das Mietverhältnis bis zum Mietende weiter. */
internal fun unitIsLet(status: String): Boolean = status == UNIT_STATUS_RENTED || status == UNIT_STATUS_NOTICE

internal enum class UnitPaymentState { PAID, OPEN, UPCOMING, NO_RENT, VACANT }

/** Beträge unter einem Cent gelten wie in der Mietberechnung als ausgeglichen. */
private const val CENT = 0.01

internal fun unitPaymentState(let: Boolean, expected: Double, missing: Double, month: YearMonth, current: YearMonth): UnitPaymentState =
    when {
        expected > CENT && missing > CENT && !month.isAfter(current) -> UnitPaymentState.OPEN
        !let && !month.isBefore(current) -> UnitPaymentState.VACANT
        expected > CENT && missing <= CENT -> UnitPaymentState.PAID
        expected > CENT -> UnitPaymentState.UPCOMING
        let -> UnitPaymentState.NO_RENT
        else -> UnitPaymentState.VACANT
    }

/** Eine Einheit in der Übersicht für den gewählten Monat. */
internal data class UnitMonthRow(
    val unitId: String,
    /** Gespeicherte Kennung aus dem Datensatz, bei Altbeständen leer. */
    val storedUnitId: String,
    val label: String,
    val tenant: String,
    val details: String,
    val let: Boolean,
    val expected: Double,
    val actual: Double,
    val missing: Double,
    val state: UnitPaymentState
)

internal fun unitMonthRow(
    unit: WohneinheitStatus, unitId: String, rooms: String, projection: RentMonthProjection,
    month: YearMonth, current: YearMonth = YearMonth.now()
): UnitMonthRow {
    val let = unitIsLet(unit.status)
    val tenant = when {
        month != current && projection.expected > CENT -> projection.tenantNames
        month != current -> "Kein Mietverhältnis"
        let -> unit.mieter.ifBlank { "Mieter nicht hinterlegt" }
        else -> unit.status.ifBlank { "Leerstand" }
    }
    return UnitMonthRow(
        unitId, unit.unitId, unitTitle(unit), tenant,
        listOfNotNull(
            unitArea(unit).takeIf { unit.wohnflaeche.isFinite() && unit.wohnflaeche > 0.0 },
            rooms.takeIf { it.isNotBlank() }?.let { "$it Zi." },
            "Auszug geplant".takeIf { unit.status == UNIT_STATUS_NOTICE }
        ).joinToString(" · "),
        let, projection.expected, projection.actual, projection.missing,
        unitPaymentState(let, projection.expected, projection.missing, month, current)
    )
}

internal enum class UnitFilter(val label: String) {
    ALL("Alle"), OPEN("Offen"), VACANT("Leer");

    fun matches(row: UnitMonthRow): Boolean = when (this) {
        ALL -> true
        OPEN -> row.state == UnitPaymentState.OPEN
        VACANT -> !row.let
    }
}

internal data class UnitMonthSummary(val due: Int, val complete: Int, val expected: Double, val actual: Double, val missing: Double) {
    val title: String get() = when (due) {
        0 -> "Kein Miet-Soll in diesem Monat"
        1 -> "$complete von 1 Zahlung vollständig"
        else -> "$complete von $due Zahlungen vollständig"
    }
}

internal fun unitMonthSummary(rows: List<UnitMonthRow>): UnitMonthSummary {
    val due = rows.filter { it.expected > CENT }
    return UnitMonthSummary(due.size, due.count { it.missing <= CENT },
        rows.sumOf { it.expected }, rows.sumOf { it.actual }, rows.sumOf { it.missing })
}

internal data class UnitYearTotals(val year: Int, val expected: Double, val actual: Double, val outstanding: Double)

internal fun unitCountLabel(rows: List<UnitMonthRow>): String =
    (if (rows.size == 1) "1 Einheit" else "${rows.size} Einheiten") + ", ${rows.count { it.let }} vermietet"

/** Zusammengestellte Angaben einer Einheit für Vorschau und Detailseite. */
internal data class UnitProfile(
    val unitId: String,
    val title: String,
    val status: String,
    /** Es läuft heute ein Mietverhältnis. */
    val rented: Boolean,
    val tenant: String,
    val coldRent: Double,
    val utilities: Double,
    val other: Double,
    val area: String,
    val coldRentPerSquareMeter: Double?,
    val rental: UnitRentalDetail,
    val start: String,
    val duration: String,
    val term: String,
    val lastRentChange: String,
    /** Laufendes Mietverhältnis, zu dem der Kontakt gespeichert wird; null ohne eigenen Eintrag im Verlauf. */
    val leaseId: Long? = null,
    val phone: String = "",
    val email: String = ""
) {
    val totalRent: Double get() = coldRent + utilities + other
}

/**
 * Maßgeblich ist das heute laufende Mietverhältnis. Nur wenn noch gar keine Historie gespeichert ist,
 * gelten wie in der Mietberechnung die Angaben an der Einheit selbst.
 */
internal fun unitFacts(
    unit: WohneinheitStatus, unitId: String, periods: List<TenantPeriod>, fallbackUtilities: Double, fallbackOther: Double,
    rental: UnitRentalDetail, today: LocalDate = LocalDate.now()
): UnitProfile {
    val active = TenantHistoryStore.currentAt(periods, today)
    val rented = unitIsLet(unit.status) && (active != null || periods.isEmpty())
    val amounts = active?.amountsAt(today) ?: RentAmounts(unit.kaltmiete, fallbackUtilities, fallbackOther)
    val cold = if (rented) amounts.kaltmiete else 0.0
    val start = if (rented) (active?.startDate.orEmpty().ifBlank { unit.mietvertragsstart }) else ""
    val lastChange = active?.rentChanges.orEmpty().filter {
        CalendarInput.parseIsoDate(it.effectiveDate)?.isAfter(today) == false
    }.maxOfOrNull { it.effectiveDate }
    return UnitProfile(
        unitId, unitTitle(unit), unit.status, rented,
        if (rented) active?.tenantName.orEmpty().ifBlank { unit.mieter.ifBlank { "Mieter nicht hinterlegt" } } else "Kein aktueller Mieter",
        cold, if (rented) amounts.nebenkosten else 0.0, if (rented) amounts.sonstige else 0.0,
        unitArea(unit),
        (cold / unit.wohnflaeche).takeIf { rented && cold > 0.0 && unit.wohnflaeche > 0.0 && it.isFinite() },
        rental,
        start.takeIf { it.isNotBlank() }?.let(DateFormatUtils::safeFormat).orEmpty(),
        CalendarInput.parseIsoDate(start)?.let { leaseDuration(it, today) }.orEmpty(),
        when {
            !rented -> ""
            active?.endDate.isNullOrBlank() -> "unbefristet"
            else -> "bis ${DateFormatUtils.safeFormat(active!!.endDate)}"
        },
        lastChange?.let { "ab ${DateFormatUtils.safeFormat(it)}" } ?: "keine erfasst",
        active?.id?.takeIf { rented }, active?.telefon.orEmpty().takeIf { rented }.orEmpty(), active?.email.orEmpty().takeIf { rented }.orEmpty()
    )
}

internal fun unitTitle(unit: WohneinheitStatus): String = unit.label.ifBlank { unit.name }

internal fun unitArea(unit: WohneinheitStatus): String =
    if (unit.wohnflaeche.isFinite() && unit.wohnflaeche >= 0.0) "${GermanNumberInput.formatQuantity(unit.wohnflaeche)} m²"
    else "Gespeicherte Fläche bitte korrigieren"

/** Höchstens zwei Buchstaben; ein Strich, wenn niemand eingetragen ist. */
internal fun tenantInitials(name: String): String =
    name.split(' ', '.', '-').filter { it.firstOrNull()?.isLetter() == true }
        .let { parts -> listOfNotNull(parts.firstOrNull(), parts.drop(1).lastOrNull()) }
        .joinToString("") { it.first().uppercase(Locale.GERMAN) }.ifBlank { "–" }

internal fun leaseDuration(from: LocalDate, to: LocalDate): String {
    if (to.isBefore(from)) return ""
    val period = Period.between(from, to)
    val parts = listOfNotNull(
        when (period.years) { 0 -> null; 1 -> "1 Jahr"; else -> "${period.years} Jahre" },
        when (period.months) { 0 -> null; 1 -> "1 Monat"; else -> "${period.months} Monate" }
    )
    return parts.joinToString(" ").ifBlank { "unter 1 Monat" }
}

internal sealed interface UnitHistoryEntry {
    data class Lease(val period: TenantPeriod) : UnitHistoryEntry
    /** [to] fehlt, solange die Einheit noch leer steht. */
    data class Vacancy(val from: LocalDate, val to: LocalDate?, val length: String) : UnitHistoryEntry
}

/** Mietverhältnisse, neueste zuerst, mit den Lücken dazwischen. Unklare Daten erzeugen keine Lücke. */
internal fun unitHistory(periods: List<TenantPeriod>, today: LocalDate = LocalDate.now()): List<UnitHistoryEntry> {
    val sorted = periods.sortedBy { it.startDate }
    val result = mutableListOf<UnitHistoryEntry>()
    var occupiedUntil: LocalDate? = null
    var complete = true
    sorted.forEach { period ->
        val start = CalendarInput.parseIsoDate(period.startDate)
        val end = CalendarInput.parseIsoDate(period.endDate)
        val previous = occupiedUntil
        if (complete && previous != null && start != null && start.isAfter(previous.plusDays(1)))
            result += vacancy(previous.plusDays(1), start.minusDays(1), open = false)
        result += UnitHistoryEntry.Lease(period)
        if (end == null) complete = false
        else if (previous == null || end.isAfter(previous)) occupiedUntil = end
    }
    val last = occupiedUntil
    if (complete && last != null && last.isBefore(today)) result += vacancy(last.plusDays(1), today, open = true)
    return result.reversed()
}

private fun vacancy(from: LocalDate, to: LocalDate, open: Boolean): UnitHistoryEntry.Vacancy {
    val period = Period.between(from, to.plusDays(1))
    val days = ChronoUnit.DAYS.between(from, to) + 1
    val length = if (period.toTotalMonths() > 0) leaseDuration(from, to.plusDays(1)) else if (days == 1L) "1 Tag" else "$days Tage"
    return UnitHistoryEntry.Vacancy(from, to.takeUnless { open }, length)
}

/** Wichtige Unterlagen; der Energieausweis darf auch am Gebäude hängen. */
internal fun unitDocumentChecks(unitDocuments: List<ManagedDocument>, propertyDocuments: List<ManagedDocument>): List<Pair<String, Boolean>> {
    fun List<ManagedDocument>.has(name: String, type: ManagedDocumentType?) = any { document ->
        type != null && document.documentType == type.name ||
            document.title.contains(name, true) || document.originalFilename.contains(name, true)
    }
    return listOf(
        "Mietvertrag" to unitDocuments.has("Mietvertrag", ManagedDocumentType.MIETVERTRAG),
        "Übergabeprotokoll" to unitDocuments.has("Übergabeprotokoll", ManagedDocumentType.UEBERGABEPROTOKOLL),
        "Wohnungsgeberbestätigung" to unitDocuments.has("Wohnungsgeberbestätigung", null),
        "Energieausweis" to (unitDocuments + propertyDocuments.filter { it.unitId.isNullOrBlank() })
            .has("Energieausweis", ManagedDocumentType.ENERGIEAUSWEIS)
    )
}

internal fun monthLabel(month: YearMonth): String = month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.GERMAN))

internal fun shortMonthLabel(month: YearMonth): String =
    month.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Locale.GERMAN).take(3)

internal fun unitMoney(value: Double): String =
    if (!value.isFinite()) "Gespeicherten Betrag bitte korrigieren"
    else NumberFormatter.format(value).let { if (it.contains("€")) it else "$it €" }
