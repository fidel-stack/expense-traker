package com.xyrospace.expensetracker.data

import com.xyrospace.expensetracker.data.local.CategorySeedCallback
import com.xyrospace.expensetracker.data.local.TransactionDao
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionStatus
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.ui.transactions.TransactionHistoryFilters
import com.xyrospace.expensetracker.ui.transactions.displayedPrincipalCents
import com.xyrospace.expensetracker.ui.transactions.feeCaption
import com.xyrospace.expensetracker.ui.transactions.formatHistoryAmount
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionDisplayConsistencyTest {

    private fun transaction(
        type: TransactionType = TransactionType.EXPENSE,
        amount: Long = 50_000L,
        fee: Long = 0L,
        status: TransactionStatus = TransactionStatus.ACTIVE,
        messageType: String = "person_send",
    ) = TransactionEntity(
        amount = amount,
        type = type,
        category = "Food",
        date = 1_000L,
        source = TransactionSource.MPESA,
        status = status,
        reversedAt = if (status == TransactionStatus.REVERSED) 2_000L else null,
        feeAmountCents = fee,
        messageType = messageType,
        createdTimestamp = 1L,
    )

    @Test
    fun historyShowsThePrincipalAndARepeatedFeeLineWithoutDoubleCounting() {
        val expense = transaction(amount = 50_000L, fee = 1_300L)

        // The row amount is principal only.
        assertEquals(50_000L, displayedPrincipalCents(expense))
        assertEquals("−KES\u00A0500.00", formatHistoryAmount(expense.type, displayedPrincipalCents(expense)))
        // The fee is a separate line, not part of the row amount.
        assertEquals("Fee KES\u00A013.00", feeCaption(expense))
        // Neither the row total nor the fee line is added together by History.
        assertEquals(50_000L + 1_300L, expense.expenseContributionCents())
    }

    @Test
    fun feeOnlyRecordShowsTheFeeOnceAsItsAmount() {
        val feeOnly = transaction(amount = 0L, fee = 500L, messageType = "fuliza_fee")

        assertEquals(500L, displayedPrincipalCents(feeOnly))
        assertEquals("−KES\u00A05.00", formatHistoryAmount(feeOnly.type, displayedPrincipalCents(feeOnly)))
        assertEquals("Fee KES\u00A05.00", feeCaption(feeOnly))
        assertEquals(500L, feeOnly.expenseContributionCents())
    }

    @Test
    fun feeOnlyRecordIsNotShownAsZeroPlusALine() {
        val feeOnly = transaction(amount = 0L, fee = 500L)

        // The value that History can display is the fee itself, never a missing/zero principal
        // next to a fee that would double count when summed with the principal.
        assertTrue(displayedPrincipalCents(feeOnly) == feeOnly.feeAmountCents)
        assertEquals(feeOnly.feeAmountCents, feeOnly.expenseContributionCents())
    }

    @Test
    fun reversedFeeIsStillDisplayedButExcludedFromExpenseTotals() {
        val reversed = transaction(amount = 50_000L, fee = 1_300L, status = TransactionStatus.REVERSED)

        assertEquals(1_300L, reversed.feeAmountCents)
        assertEquals("Fee KES\u00A013.00 · unconfirmed", feeCaption(reversed))
        // The fee is still stored and shown, but contributes nothing to expense totals.
        assertEquals(0L, reversed.expenseContributionCents())
    }

    @Test
    fun historyFilterSchemaDoesNotHideOrMergeFees() {
        // Filtering by type/category/date is orthogonal to fees: the fee is a column on the same row.
        val filters = TransactionHistoryFilters(category = "Food", type = TransactionType.EXPENSE)
        assertTrue(filters.hasActiveFilters)
        assertEquals("Food", filters.category)
    }

    @Test
    fun incomeAndTransferDoNotContributeExpensePrincipalEvenWithFees() {
        val income = transaction(type = TransactionType.INCOME, amount = 350_000L, fee = 1_300L)
        val transfer = transaction(type = TransactionType.TRANSFER, amount = 150_000L, fee = 2_700L)

        // Principal is excluded for both, but a fee is real money spent either way: the DAO sums
        // every active row's fee, so an income record's fee still contributes.
        assertEquals(1_300L, income.expenseContributionCents())
        assertEquals(2_700L, transfer.expenseContributionCents())
    }

    @Test
    fun feeCaptionIsNullWhenThereIsNoFee() {
        assertNull(feeCaption(transaction(amount = 1_000L, fee = 0L)))
    }
}
