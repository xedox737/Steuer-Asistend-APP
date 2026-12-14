package com.example.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class OfflineBackupRetentionTest {
    @Test fun dailyWeeklyAndMonthlyBucketsShareArchivesAcrossYearBoundary() {
        val today = LocalDate.of(2027, 1, 7)
        val entries = (100 downTo 0).map { age ->
            OfflineBackupRetention.Entry("target", "document-$age", "archive-$age", today.minusDays(age.toLong()), 10, "hash")
        }
        val dates = OfflineBackupRetention.retained(entries).map { it.date }.toSet()
        val expected = (0..6).map { today.minusDays(it.toLong()) }.toSet() + listOf(
            LocalDate.of(2026, 12, 27), LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 31), LocalDate.of(2026, 11, 30))
        assertEquals(expected, dates)
        assertEquals(setOf(entries.last()), OfflineBackupRetention.retained(listOf(entries.last())))
    }

    @Test fun latestOfMultipleVerifiedArchivesOnOneDateIsRetained() {
        val first = OfflineBackupRetention.Entry("target", "first", "id1", LocalDate.of(2027, 1, 7), 12, "first")
        val later = first.copy(uri = "later", archiveId = "id2")
        assertEquals(setOf(later), OfflineBackupRetention.retained(listOf(first, later)))
    }
}
