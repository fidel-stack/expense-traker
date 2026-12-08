package com.xyrospace.expensetracker.data

import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionStatus
import com.xyrospace.expensetracker.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage6AccountingTest {

    private fun transaction(
        type: TransactionType,
        amount: Long,
        fee: Long = 0L,
        status: TransactionStatus = TransactionStatus.ACTIVE,
    ) = TransactionEntity(
        amount = amount,
        type = type,
        category = "Fees and charges",
        date = 1_000L,
        source = TransactionSource.MPESA,
        status = status,
        reversedAt = if (status == TransactionStatus.REVERSED) 2_000L else null,
        feeAmountCents = fee,
        createdTimestamp = 1_000L,
    )

    @Test
    fun expenseContributesPrincipalPlusItsOwnFeeWithoutFoldingTheFeeIntoTheAmount() {
        val expense = transaction(TransactionType.EXPENSE, amount = 50_000L, fee = 1_300L)

        assertEquals(50_000L, expense.amount)
        assertEquals(1_300L, expense.feeAmountCents)
        assertEquals(51_300L, expense.expenseContributionCents())
    }

    @Test
    fun transfersAndIncomeContributeNoPrincipalButTheirFeesStillCount() {
        val transfer = transaction(TransactionType.TRANSFER, amount = 150_000L, fee = 2_700L)
        val income = transaction(TransactionType.INCOME, amount = 350_000L)

        // Principal is excluded from expense totals; the transfer's fee is real money spent.
        assertEquals(2_700L, transfer.expenseContributionCents())
        assertEquals(0L, income.expenseContributionCents())
    }

    @Test
    fun reversalPreservesFeeInformationWithoutAssumingChargeOrRefund() {
        val reversed = transaction(
            TransactionType.EXPENSE,
            amount = 50_000L,
            fee = 1_300L,
            status = TransactionStatus.REVERSED,
        )

        // The fee stays on the record so the user can still see what was charged…
        assertEquals(1_300L, reversed.feeAmountCents)
        assertTrue(reversed.hasAmbiguousReversalFee)
        // …but neither a charge nor a refund is assumed in the totals.
        assertEquals(0L, reversed.expenseContributionCents())
    }

    @Test
    fun onlyAReversedFeeIsAmbiguous() {
        assertFalse(
            transaction(TransactionType.EXPENSE, amount = 5_000L, fee = 100L)
                .hasAmbiguousReversalFee,
        )
        assertFalse(
            transaction(
                TransactionType.EXPENSE,
                amount = 5_000L,
                status = TransactionStatus.REVERSED,
            ).hasAmbiguousReversalFee,
        )
    }

    @Test
    fun feeOnlyFulizaRecordContributesExactlyItsFeeOnce() {
        val fulizaFee = transaction(TransactionType.EXPENSE, amount = 0L, fee = 500L)

        assertEquals(0L, fulizaFee.amount)
        assertEquals(500L, fulizaFee.expenseContributionCents())
    }
}
