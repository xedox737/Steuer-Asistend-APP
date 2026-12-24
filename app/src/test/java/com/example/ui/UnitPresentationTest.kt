package com.example.ui

import com.example.data.ManagedDocument
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class UnitPresentationTest {
    private val now = YearMonth.of(2026, 11)
    private val today = LocalDate.of(2026, 11, 20)
    private fun unit(status: String = "Vermietet", tenant: String = "A. Muster", area: Double = 62.0) =
        WohneinheitStatus("WE01", "", status, tenant, 500.0, area, "2021-04-01", "u-1")
    private fun lease(id: Long, name: String, start: String, end: String, changes: List<RentAmountChange> = emptyList()) =
        TenantPeriod(id, "WE01", name, start, end, 500.0, 100.0, 0.0, changes)
    private fun row(unit: WohneinheitStatus, expected: Double, actual: Double, month: YearMonth = now) =
        unitMonthRow(unit, "u-1", "2", RentMonthProjection(unit, expected, actual, "Früherer Mieter", false), month, now)

    @Test fun paymentStateFollowsRentAndMonth() {
        assertEquals(UnitPaymentState.PAID, unitPaymentState(true, 600.0, 0.0, now, now))
        assertEquals(UnitPaymentState.OPEN, unitPaymentState(true, 600.0, 100.0, now, now))
        assertEquals(UnitPaymentState.UPCOMING, unitPaymentState(true, 600.0, 600.0, now.plusMonths(1), now))
        assertEquals(UnitPaymentState.NO_RENT, unitPaymentState(true, 0.0, 0.0, now, now))
        assertEquals(UnitPaymentState.VACANT, unitPaymentState(false, 0.0, 0.0, now, now))
        // Nach einem Auszug im laufenden Monat bleibt der Rückstand sichtbar, frühere Monate bleiben bezahlt.
        assertEquals(UnitPaymentState.OPEN, unitPaymentState(false, 300.0, 300.0, now, now))
        assertEquals(UnitPaymentState.PAID, unitPaymentState(false, 600.0, 0.0, now.minusMonths(3), now))
    }

    @Test fun rowNamesTenantOfTheChosenMonth() {
        assertEquals("A. Muster", row(unit(), 600.0, 600.0).tenant)
        assertEquals("62 m² · 2 Zi.", row(unit(), 600.0, 600.0).details)
        assertEquals("Früherer Mieter", row(unit(), 600.0, 600.0, now.minusYears(6)).tenant)
        assertEquals("Kein Mietverhältnis", row(unit(), 0.0, 0.0, now.minusYears(9)).tenant)
        assertEquals("Leerstand", row(unit("Leerstand", ""), 0.0, 0.0).tenant)
        val leaving = row(unit(UNIT_STATUS_NOTICE), 600.0, 0.0)
        assertTrue(leaving.let); assertEquals("A. Muster", leaving.tenant)
        assertEquals("62 m² · 2 Zi. · Auszug geplant", leaving.details)
        assertEquals("2 Zi.", row(unit(area = Double.NaN), 0.0, 0.0).details)
    }

    @Test fun summaryAndFiltersNeverOffsetOneUnitAgainstAnother() {
        val rows = listOf(row(unit(), 600.0, 700.0), row(unit(), 600.0, 500.0), row(unit("Leerstand", ""), 0.0, 0.0))
        val summary = unitMonthSummary(rows)
        assertEquals("1 von 2 Zahlungen vollständig", summary.title)
        assertEquals(100.0, summary.missing, .001)
        assertEquals(listOf(3, 1, 1), UnitFilter.entries.map { rows.count(it::matches) })
        assertEquals("3 Einheiten, 2 vermietet", unitCountLabel(rows))
        assertEquals("Kein Miet-Soll in diesem Monat", unitMonthSummary(emptyList()).title)
    }

    @Test fun profileUsesTheRunningLeaseAndItsLatestRentChange() {
        val profile = unitFacts(unit(), "u-1", listOf(
            lease(1, "J. Vorher", "2017-05-01", "2021-02-28"),
            lease(2, "A. Muster", "2021-04-01", "", listOf(
                RentAmountChange("2024-01-01", 620.0, 110.0, 40.0), RentAmountChange("2027-01-01", 900.0, 200.0, 0.0)))
        ), 1.0, 1.0, UnitRentalDetail(deposit = "1.500,00 €"), today)
        assertEquals("A. Muster", profile.tenant)
        assertEquals(770.0, profile.totalRent, .001)
        assertEquals(10.0, profile.coldRentPerSquareMeter!!, .001)
        assertEquals(listOf("01.04.2021", "5 Jahre 7 Monate", "unbefristet", "ab 01.01.2024"),
            listOf(profile.start, profile.duration, profile.term, profile.lastRentChange))
    }

    @Test fun profileWithoutHistoryFallsBackToTheUnitAndVacantUnitsShowNoRent() {
        val stored = unitFacts(unit(), "u-1", emptyList(), 100.0, 20.0, UnitRentalDetail(), today)
        assertTrue(stored.rented); assertEquals(620.0, stored.totalRent, .001); assertEquals("01.04.2021", stored.start)
        val vacant = unitFacts(unit("Leerstand", ""), "u-1", listOf(lease(1, "J. Vorher", "2017-05-01", "2021-02-28")), 100.0, 20.0,
            UnitRentalDetail(), today)
        assertFalse(vacant.rented); assertEquals("Kein aktueller Mieter", vacant.tenant); assertEquals(0.0, vacant.totalRent, .001)
        assertNull(unitFacts(unit(area = 0.0), "u-1", emptyList(), 0.0, 0.0, UnitRentalDetail(), today).coldRentPerSquareMeter)
    }

    @Test fun historyShowsGapsButNeverGuessesAtUnclearDates() {
        val first = lease(1, "J. Vorher", "2017-05-01", "2021-02-28")
        val second = lease(2, "A. Muster", "2021-04-01", "")
        assertEquals(listOf(UnitHistoryEntry.Lease(second),
            UnitHistoryEntry.Vacancy(LocalDate.of(2021, 3, 1), LocalDate.of(2021, 3, 31), "1 Monat"),
            UnitHistoryEntry.Lease(first)), unitHistory(listOf(second, first), today))
        val ended = unitHistory(listOf(first.copy(endDate = "2026-11-10")), today).first() as UnitHistoryEntry.Vacancy
        assertNull(ended.to); assertEquals("10 Tage", ended.length)
        assertEquals(2, unitHistory(listOf(first.copy(endDate = "unklar"), second), today).size)
        assertEquals(2, unitHistory(listOf(first.copy(endDate = "2021-03-31"), second), today).size)
        assertTrue(unitHistory(emptyList(), today).isEmpty())
    }

    @Test fun documentChecksUseTypeOrNameAndKeepUnitsApart() {
        val contract = ManagedDocument(documentId = "d1", propertyId = "p", unitId = "u-1", documentType = "MIETVERTRAG")
        val named = ManagedDocument(documentId = "d2", propertyId = "p", unitId = "u-1", originalFilename = "Wohnungsgeberbestätigung.pdf")
        val building = ManagedDocument(documentId = "d3", propertyId = "p", documentType = "ENERGIEAUSWEIS")
        val foreign = ManagedDocument(documentId = "d4", propertyId = "p", unitId = "u-2", documentType = "UEBERGABEPROTOKOLL")
        assertEquals(listOf(true, false, true, true),
            unitDocumentChecks(listOf(contract, named), listOf(contract, named, building, foreign)).map { it.second })
    }

    @Test fun initialsAndDurationsStayShort() {
        assertEquals("AM", tenantInitials("A. Muster")); assertEquals("MS", tenantInitials("Maria von der Straße"))
        assertEquals("Ö", tenantInitials("öztürk")); assertEquals("–", tenantInitials("")); assertEquals("–", tenantInitials("123"))
        assertEquals("unter 1 Monat", leaseDuration(today, today)); assertEquals("", leaseDuration(today, today.minusDays(1)))
        assertEquals("1 Jahr 1 Monat", leaseDuration(LocalDate.of(2025, 10, 1), today))
        assertEquals("Mär", shortMonthLabel(YearMonth.of(2026, 3)))
    }
}
