package com.xyrospace.expensetracker.parser

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.parser.bank.BankParseResult
import com.xyrospace.expensetracker.parser.bank.BankSmsParser
import com.xyrospace.expensetracker.parser.bank.BankTransactionDraft
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Card notices. The wording is the bank's; every name, number and amount is made up. */
class CardSmsParsingTest {
    private val nairobi: ZoneId = ZoneId.of("Africa/Nairobi")
    private val receivedAt = at(2026, 12, 20, 9, 0, 0)

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute, second)
            .atZone(nairobi).toInstant().toEpochMilli()

    private fun parse(body: String) = BankSmsParser().parse(body, receivedAt, nairobi)

    private fun payment(body: String): BankTransactionDraft =
        (parse(body) as BankParseResult.Transaction).draft

    private fun successful(merchant: String, amount: String = "USD 45.45") =
        "Never Share your Card details with anyone. \nDear **, Card PAYMENT transaction dated " +
            "26-OCT-2026 11:25:56 of $amount  $merchant Was Successful.Enquiries +254700000000."

    @Test
    fun aSuccessfulPaymentKeepsItsCurrencyAmountAndTime() {
        val draft = payment(successful("SHOP#1000000001>480-0000000 US"))

        assertEquals(MessageTypes.CARD_PAYMENT, draft.messageType)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals("USD", draft.currency)
        assertEquals(4_545L, draft.amountCents)
        assertEquals(at(2026, 10, 26, 11, 25, 56), draft.timestampMillis)
        assertNull(draft.transactionCode)
        assertNull(draft.bankReference)
        assertFalse(draft.needsReview)
    }

    @Test
    fun orderNumbersAndLocationsAreNotPartOfTheMerchant() {
        val first = payment(successful("SHOP#1000000001>480-0000000 US"))
        val second = payment(successful("SHOP#1000000002>480-0000000 US"))

        assertEquals("SHOP", first.recipient)
        assertEquals(first.merchantKey, second.merchantKey)

        val starred = payment(successful("EXAMPLE* CLOUD SUB>+10000000000 US"))
        assertEquals("EXAMPLE* CLOUD SUB", starred.recipient)
        assertEquals("EXAMPLE CLOUD SUB", starred.merchantKey)
    }

    @Test
    fun oneDecimalGroupedAndKesAmountsAreExact() {
        assertEquals(2_320L, payment(successful("SHOP>X US", "USD 23.2")).amountCents)
        assertEquals(123_456L, payment(successful("SHOP>X US", "USD 1,234.56")).amountCents)
        val kes = payment(successful("SHOP>X KE", "KES 560.00"))
        assertEquals("KES", kes.currency)
        assertEquals(56_000L, kes.amountCents)
    }

    @Test
    fun aPaymentWithNoReadableMerchantNeedsReview() {
        val draft = payment(successful("#1000000001>480-0000000 US"))

        assertNull(draft.recipient)
        assertEquals("", draft.merchantKey)
        assertTrue(draft.needsReview)
    }

    @Test
    fun failedPaymentsAreNeverFinancial() {
        listOf(
            "Purchase of KES 560.00 from Example Video KE>City of Exam  at 13-Dec-2026 13:02:03 was " +
                "unsuccessful. Your available balance is KES 100.00. For queries call +254700000000",
            "Purchase of USD 4.30 from EXM* EXAMPLE VIDEO>PANAMX  at 19-Dec-2026 13:02:18 was " +
                "unsuccessful. Your available balance is KES 100.00. For queries call +254700000000",
            "Purchase of KES 3881.24 from Example Pay Learn>650-0000000 POS at 19-Dec-2026 22:34:43 " +
                "was unsuccessful. Your available balance is KES 100.00.",
            "Dear Customer, your transaction of USD 23.20 on your card ending with 0000 on " +
                "08-DEC-2026, 11:54:01 AM was declined. Please try a lower amount or call 0700000000.",
            successful("SHOP>X US").replace("Was Successful", "Was Unsuccessful"),
            successful("SHOP>X US").replace("Was Successful", "was not successful"),
        ).forEach { body ->
            assertEquals(body, BankParseResult.NonFinancial, parse(body))
        }
    }

    @Test
    fun unsupportedCardEventsGoToReviewWithoutAnAmount() {
        listOf(
            successful("SHOP>X US").replace("PAYMENT", "REFUND"),
            successful("SHOP>X US").replace("26-OCT", "31-FEB"),
            "Purchase of USD 4.30 from SHOP>X at 19-Dec-2026 13:02:18 was successful.",
        ).forEach { body ->
            val result = parse(body)
            assertTrue(body, result is BankParseResult.UnrecognizedFinancial)
            assertNull(body, (result as BankParseResult.UnrecognizedFinancial).amountCents)
        }
    }

    @Test
    fun aOneTimeCodeForACardPurchaseIsNotAPayment() {
        listOf(
            "123456 is your OTP for the transaction of KES 500.00 at SHOP.",
            "Use one-time password 123456 to approve your purchase of USD 45.45 at SHOP.",
        ).forEach { body ->
            assertEquals(body, BankParseResult.NonFinancial, parse(body))
        }
    }
}
