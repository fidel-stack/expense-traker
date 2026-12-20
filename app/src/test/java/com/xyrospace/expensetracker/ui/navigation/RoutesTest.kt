package com.xyrospace.expensetracker.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutesTest {
    @Test
    fun `every screen belongs to one tab`() {
        assertEquals(Routes.HISTORY, Routes.tabOf(Routes.TRANSACTION_DETAIL))
        assertEquals(Routes.HISTORY, Routes.tabOf(Routes.TRANSACTION_EDIT))
        listOf(Routes.CATEGORIES, Routes.SENDERS, Routes.RULES, Routes.KEYWORDS).forEach { page ->
            assertEquals(Routes.SETTINGS, Routes.tabOf(page))
        }
        Routes.TABS.forEach { tab -> assertEquals(tab, Routes.tabOf(tab)) }
        assertNull(Routes.tabOf(null))
        assertNull(Routes.tabOf("unknown"))
    }

    @Test
    fun `going back always moves the other way`() {
        val screens = Routes.TABS + listOf(
            Routes.TRANSACTION_DETAIL,
            Routes.TRANSACTION_EDIT,
            Routes.CATEGORIES,
        )
        for (from in screens) {
            for (to in screens) {
                if (from != to) assertTrue("$from -> $to", Routes.isForward(from, to) != Routes.isForward(to, from))
            }
        }
    }

    @Test
    fun `tabs follow the bar and pages open forward`() {
        assertTrue(Routes.isForward(Routes.HOME, Routes.SETTINGS))
        assertFalse(Routes.isForward(Routes.REPORTS, Routes.HISTORY))
        assertTrue(Routes.isForward(Routes.HISTORY, Routes.TRANSACTION_DETAIL))
        assertTrue(Routes.isForward(Routes.TRANSACTION_DETAIL, Routes.TRANSACTION_EDIT))
        assertFalse(Routes.isForward(Routes.SENDERS, Routes.SETTINGS))
        assertTrue(Routes.isForward(Routes.HOME, Routes.TRANSACTION_EDIT))
    }
}
