package com.example.ui

import org.junit.Assert.*
import org.junit.Test

class PrimaryNavigationTest {
    @Test fun everyRouteHasExactlyOnePrimaryDestination() {
        AppScreen.entries.forEach { assertTrue(primaryNavigationDestination(it) in PRIMARY_NAVIGATION_SCREENS) }
        PRIMARY_NAVIGATION_SCREENS.forEach { assertEquals(it, primaryNavigationDestination(it)) }
        assertEquals(AppScreen.RECEIPTS_LIST, primaryNavigationDestination(AppScreen.RECEIPT_DETAIL))
        listOf(AppScreen.BANK, AppScreen.DATEV_EXPORT, AppScreen.LOGBOOK, AppScreen.LEDGER,
            AppScreen.RENT_OVERVIEW, AppScreen.TAX_CALCULATOR, AppScreen.DOCUMENTS).forEach {
            assertEquals(AppScreen.MORE, primaryNavigationDestination(it))
        }
    }

    @Test fun primaryNavigationHasFiveStableTabs() {
        assertEquals(5, PRIMARY_NAVIGATION_SCREENS.size)
        assertEquals(listOf(AppScreen.DASHBOARD, AppScreen.RECEIPTS_LIST, AppScreen.ADD_RECEIPT,
            AppScreen.PROPERTIES, AppScreen.MORE), PRIMARY_NAVIGATION_SCREENS)
    }
}
