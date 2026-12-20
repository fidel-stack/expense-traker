package com.xyrospace.expensetracker.data

import com.xyrospace.expensetracker.data.local.DefaultCategories
import com.xyrospace.expensetracker.data.local.RecipientNameNormalizer
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class Stage2ModelTest {
    @Test
    fun transactionRejectsNegativeAmountAndSupportsExplicitTransfer() {
        assertThrows(IllegalArgumentException::class.java) {
            transaction(amount = -1L)
        }
        assertEquals(TransactionType.TRANSFER, transaction(type = TransactionType.TRANSFER).type)
        assertEquals(123L, transaction(amount = 123L).amount)
    }

    @Test
    fun vocabularyHasOnlySupportedTransactionTypesAndSources() {
        assertEquals(setOf("expense", "income", "transfer"), TransactionType.entries.map { it.storageValue }.toSet())
        assertEquals(
            setOf("mpesa", "bank", "manual", "ziidi"),
            TransactionSource.entries.map { it.storageValue }.toSet(),
        )
    }

    @Test
    fun recipientNormalizationTrimsAndUsesLocaleIndependentLowercase() {
        assertEquals("naivas limited", RecipientNameNormalizer.normalize("  NAIVAS LIMITED \t"))
    }

    @Test
    fun defaultCategoriesContainTheStageTwoSetPlusStageSixAndSevenAdditionsWithValidMetadata() {
        // Each later stage appends its categories so existing rows keep their original ids.
        assertEquals(19, DefaultCategories.all.size)
        assertEquals(
            setOf(
                "Food", "Transport", "Shopping", "Bills and utilities", "Airtime and data",
                "Health", "Entertainment", "Education", "Rent", "Cash", "Family and people",
                "Other", "Uncategorized", "Fees and charges", "Fuliza repayment",
                "Bank transfer", "Ziidi investment", "Subscriptions", "Self transfer",
            ),
            DefaultCategories.all.map { it.name }.toSet(),
        )
        assertEquals(
            listOf("Bank transfer", "Ziidi investment", "Subscriptions", "Self transfer"),
            DefaultCategories.all.takeLast(4).map { it.name },
        )
        // The Stage 6 additions keep their original positions, so their ids are unchanged.
        assertEquals(
            listOf("Fees and charges", "Fuliza repayment"),
            DefaultCategories.all.slice(13..14).map { it.name },
        )
        assertTrue(DefaultCategories.all.all { it.icon.isNotBlank() && Regex("^#[0-9A-Fa-f]{6}$").matches(it.color) })
    }

    private fun transaction(amount: Long = 123L, type: TransactionType = TransactionType.EXPENSE) =
        TransactionEntity(
            amount = amount,
            type = type,
            category = "Food",
            date = 1L,
            source = TransactionSource.MANUAL,
            createdTimestamp = 1L,
        )
}
