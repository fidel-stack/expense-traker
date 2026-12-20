package com.xyrospace.expensetracker.notifications

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryQuestionTest {
    private fun question(type: TransactionType, recipient: String?, currency: String = "KES") =
        categoryQuestion(
            TransactionEntity(
                amount = 123_400L,
                type = type,
                category = "Uncategorized",
                recipient = recipient,
                date = 0L,
                source = TransactionSource.MPESA,
                createdTimestamp = 0L,
                currency = currency,
            ),
        ).replace('\u00A0', ' ')

    @Test
    fun saysHowMuchAndWho() {
        assertEquals(
            "KES 1,234.00 to JOHN DOE. Tap to choose a category.",
            question(TransactionType.EXPENSE, "JOHN DOE"),
        )
        assertEquals(
            "KES 1,234.00 from JANE DOE. Tap to choose a category.",
            question(TransactionType.INCOME, "JANE DOE"),
        )
        assertEquals(
            "USD 1,234.00. Tap to choose a category.",
            question(TransactionType.EXPENSE, null, currency = "USD"),
        )
    }

    @Test
    fun moneyFromTheUsersBankIsReceivedAndAFeeShowsItsOwnAmount() {
        val fromBank = TransactionEntity(
            amount = 1_000_000L,
            type = TransactionType.TRANSFER,
            category = "Uncategorized",
            recipient = "EQUITY BANK",
            date = 0L,
            source = TransactionSource.MPESA,
            createdTimestamp = 0L,
            messageType = MessageTypes.MONEY_RECEIVED,
        )
        assertEquals(
            "KES 10,000.00 from EQUITY BANK. Tap to choose a category.",
            categoryQuestion(fromBank).replace('\u00A0', ' '),
        )
        val fee = fromBank.copy(
            amount = 0L,
            feeAmountCents = 500L,
            recipient = null,
            messageType = MessageTypes.FULIZA_FEE,
        )
        assertEquals(
            "KES 5.00. Tap to choose a category.",
            categoryQuestion(fee).replace('\u00A0', ' '),
        )
    }
}
