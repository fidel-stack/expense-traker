package com.xyrospace.expensetracker.data

import com.xyrospace.expensetracker.data.categorization.MerchantKeywords
import com.xyrospace.expensetracker.data.local.DefaultCategories
import com.xyrospace.expensetracker.data.model.MessageTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MerchantKeywordsTest {
    private fun shop(name: String) = MerchantKeywords.categoryFor(MessageTypes.MERCHANT_PAYMENT, name)

    @Test
    fun wellKnownMerchantsGetTheirCategory() {
        val expected = mapOf(
            "UBER *TRIP" to "Transport",
            "Bolt" to "Transport",
            "NAIVAS SUPERMARKET" to "Food",
            "QUICK MART LTD" to "Food",
            "KPLC PREPAID" to "Bills and utilities",
            "Safaricom Limited" to "Airtime and data",
            "JUMIA.COM" to "Shopping",
        )
        assertEquals(expected, expected.mapValues { shop(it.key) })
        val seeded = DefaultCategories.all.map { it.name }
        assertTrue(expected.values.all { it in seeded })
    }

    @Test
    fun foodDeliveryIsNotTransport() {
        assertEquals("Food", shop("UBER *EATS"))
        assertEquals("Food", shop("BOLT FOOD"))
    }

    @Test
    fun onlyWholeWordsMatch() {
        listOf("UBERTI STORES", "SHELLY SALON", "THUNDERBOLT GYM", "Airtel Money", "").forEach {
            assertNull(it, shop(it))
        }
    }

    @Test
    fun peopleAndIncomingMoneyAreNeverMatched() {
        listOf(
            MessageTypes.PERSON_SEND,
            MessageTypes.MONEY_RECEIVED,
            MessageTypes.BANK_MPESA_PAYMENT,
        ).forEach { assertNull(it, MerchantKeywords.categoryFor(it, "UBER")) }
    }
}
