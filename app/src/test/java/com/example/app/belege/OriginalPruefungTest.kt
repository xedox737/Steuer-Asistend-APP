package com.example.app.belege

import com.example.app.belege.OriginalStatus.*
import org.junit.Assert.assertEquals
import org.junit.Test

class OriginalPruefungTest {
    @Test fun localOriginalCountsWithoutDrive() = assertEquals(LOKAL, OriginalPruefung.status(true, null))
    @Test fun localOriginalStaysValidWhenDriveFails() = assertEquals(LOKAL, OriginalPruefung.status(true, "drive-1", nichtAbrufbar = true))
    @Test fun driveOriginalIsReachableUntilItsDownloadFails() {
        assertEquals(DRIVE, OriginalPruefung.status(false, "drive-1"))
        assertEquals(FEHLT, OriginalPruefung.status(false, "drive-1", nichtAbrufbar = true))
    }
    @Test fun missingOrUnreadableFilesNeedAReplacement() {
        assertEquals(FEHLT, OriginalPruefung.status(false, null)); assertEquals(FEHLT, OriginalPruefung.status(false, " "))
        assertEquals(FEHLT, OriginalPruefung.status(true, "drive-1", unlesbar = true))
    }
}
