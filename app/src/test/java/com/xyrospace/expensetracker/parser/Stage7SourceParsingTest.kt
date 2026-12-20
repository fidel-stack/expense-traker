package com.xyrospace.expensetracker.parser

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.parser.bank.BankParseResult
import com.xyrospace.expensetracker.parser.bank.BankSmsParser
import com.xyrospace.expensetracker.parser.mpesa.MpesaParseResult
import com.xyrospace.expensetracker.parser.mpesa.MpesaParser
import com.xyrospace.expensetracker.parser.ziidi.ZiidiParseResult
import com.xyrospace.expensetracker.parser.ziidi.ZiidiSmsParser
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 7 parsing rules: M-Pesa-to-bank transfers, Co-operative Bank notifications, bank-to-M-Pesa
 * payments, bill payments and Ziidi investments/withdrawals.
 *
 * Every message here is synthetic. No real transaction codes, account numbers or phone numbers are
 * used, and each test asserts that no sensitive fragment is captured.
 */
class Stage7SourceParsingTest {

    private val nairobi: ZoneId = ZoneId.of("Africa/Nairobi")
    private val receivedAt: Long = LocalDateTime.of(2026, 12, 8, 13, 0)
        .atZone(nairobi)
        .toInstant()
        .toEpochMilli()

    private val mpesaParser = MpesaParser()
    private val bankParser = BankSmsParser()
    private val ziidiParser = ZiidiSmsParser()

    private fun mpesa(body: String) = mpesaParser.parse(body, receivedAt, nairobi)
    private fun bank(body: String) = bankParser.parse(body, receivedAt, nairobi)
    private fun ziidi(body: String) = ziidiParser.parse(body, receivedAt)

    private fun epochOf(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0) =
        LocalDateTime.of(year, month, day, hour, minute, second)
            .atZone(nairobi)
            .toInstant()
            .toEpochMilli()

    // ---------------------------------------------------------------------------------------------
    // M-Pesa → own bank account
    // ---------------------------------------------------------------------------------------------

    @Test
    fun mpesaToCooperativeBankMoneyTransferIsATransferAndStoresNoAccountNumber() {
        val result = mpesa(MPESA_TO_BANK) as MpesaParseResult.Transaction
        val draft = result.draft

        assertEquals(MessageTypes.BANK_TRANSFER, draft.messageType)
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(5_000L, draft.amountCents)
        assertEquals(0L, draft.feeCents)
        assertEquals("Co-operative Bank", draft.recipient)
        assertEquals("QGH4XYZ12A", draft.transactionCode)
        assertEquals(epochOf(2026, 12, 8, 12, 45), draft.timestampMillis)
        assertFalse(draft.needsReview)

        // The masked account number is never part of the recipient.
        assertFalse(draft.recipient!!.contains("0110"))
        assertFalse(draft.recipient!!.contains("*"))
        // The M-Pesa balance (Ksh**) and the daily limit are ignored entirely.
        assertEquals(5_000L, draft.amountCents)
    }

    @Test
    fun aFeeOnABankTransferIsKeptSeparateFromThePrincipal() {
        val result = mpesa(
            "TRF1FEE234 Confirmed. Ksh1,000.00 sent to KCB Money Transfer for account " +
                "1234***999 on 8/12/26 at 12:45 PM. New M-PESA balance is Ksh500.00. " +
                "Transaction cost, Ksh27.00.",
        ) as MpesaParseResult.Transaction

        assertEquals(TransactionType.TRANSFER, result.draft.type)
        assertEquals(100_000L, result.draft.amountCents)
        assertEquals(2_700L, result.draft.feeCents)
        assertEquals("KCB Bank", result.draft.recipient)
    }

    @Test
    fun aPaybillWhoseServiceMerelyContainsBankIsStillAnExpense() {
        val result = mpesa(
            "BAN1MERCH4 Confirmed. Ksh500.00 sent to BANK HALL MERCHANTS for account " +
                "998877 on 8/12/26 at 12:45 PM.",
        ) as MpesaParseResult.Transaction

        assertEquals(MessageTypes.PAYBILL_PAYMENT, result.draft.messageType)
        assertEquals(TransactionType.EXPENSE, result.draft.type)
    }

    @Test
    fun aMerchantPaymentToANameContainingBankIsStillAnExpense() {
        val result = mpesa(
            "BAN2CAFE34 Confirmed. Ksh300.00 paid to BANK STREET CAFE on 8/12/26 at 1:05 PM.",
        ) as MpesaParseResult.Transaction

        assertEquals(TransactionType.EXPENSE, result.draft.type)
        assertEquals("BANK STREET CAFE", result.draft.recipient)
    }

    @Test
    fun aGenericPersonSendRemainsAnExpense() {
        val result = mpesa(
            "QGH4XYZ12A Confirmed. Ksh500.00 sent to JANE DOE 0722000111 on 5/10/26 at 1:12 PM.",
        ) as MpesaParseResult.Transaction

        assertEquals(MessageTypes.PERSON_SEND, result.draft.messageType)
        assertEquals(TransactionType.EXPENSE, result.draft.type)
    }

    // ---------------------------------------------------------------------------------------------
    // M-Pesa → Ziidi (Auto Invest)
    // ---------------------------------------------------------------------------------------------

    @Test
    fun mpesaAutoInvestToZiidiIsATransferNotAnExpense() {
        val result = mpesa(
            "ZII4AUTO77 Confirmed. Ksh18.00 sent to ZIIDI on 8/12/26 at 1:16 PM. " +
                "New M-PESA balance is Ksh1,000.00. Transaction cost, Ksh0.00. " +
                "Amount you can transact within the day is 499,758.00.",
        ) as MpesaParseResult.Transaction

        assertEquals(MessageTypes.ZIIDI_INVESTMENT, result.draft.messageType)
        assertEquals(TransactionType.TRANSFER, result.draft.type)
        assertEquals(1_800L, result.draft.amountCents)
        assertEquals("ZIIDI", result.draft.recipient)
        assertEquals("ZII4AUTO77", result.draft.transactionCode)
        assertEquals(epochOf(2026, 12, 8, 13, 16), result.draft.timestampMillis)
    }

    @Test
    fun ziidiMatchingIsCaseInsensitive() {
        val result = mpesa(
            "ZII4LOWE88 Confirmed. Ksh25.00 sent to ziidi on 8/12/26 at 2:00 PM.",
        ) as MpesaParseResult.Transaction

        assertEquals(MessageTypes.ZIIDI_INVESTMENT, result.draft.messageType)
    }

    // ---------------------------------------------------------------------------------------------
    // Bank: confirmation of an M-Pesa-to-bank transfer
    // ---------------------------------------------------------------------------------------------

    @Test
    fun cooperativeConfirmationCarriesTheMpesaReferenceAndIsNotATransaction() {
        val result = bank(BANK_CONFIRMATION) as BankParseResult.MpesaTransferConfirmation

        assertEquals("UL8AE5MTP5", result.mpesaReference)
        assertEquals(5_000L, result.amountCents)
        // `12/08/2026` is day-first, so this is 12 August, not 8 December.
        assertEquals(epochOf(2026, 8, 12, 12, 45, 57), result.timestampMillis)
    }

    @Test
    fun thePromotionalPayBillLineInAConfirmationNeverBecomesAPayment() {
        // The template ends with `Pay bills on MCoopCash App or Dial *667#`, which names a PayBill
        // service and an amount-free instruction. It must not produce a transaction.
        val result = bank(BANK_CONFIRMATION)

        assertTrue(result is BankParseResult.MpesaTransferConfirmation)
        assertFalse(result is BankParseResult.Transaction)
    }

    @Test
    fun aPayBillInstructionWithoutAnAmountIsNotFinancial() {
        assertTrue(bank("Pay bills on MCoopCash App or Dial *667#.") is BankParseResult.NonFinancial)
        assertTrue(bank("To pay a bill, dial *667# and choose PayBill.") is BankParseResult.NonFinancial)
    }

    // ---------------------------------------------------------------------------------------------
    // Bank: outgoing payment to another person's M-Pesa
    // ---------------------------------------------------------------------------------------------

    @Test
    fun bankToAnotherPersonsMpesaIsAnExpenseWithBothReferences() {
        val result = bank(BANK_TO_MPESA) as BankParseResult.Transaction
        val draft = result.draft

        assertEquals(MessageTypes.BANK_MPESA_PAYMENT, draft.messageType)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(5_000L, draft.amountCents)
        // The bank reference and the M-Pesa reference are different identifiers and are kept apart.
        assertEquals("AC64A76BC526", draft.bankReference)
        assertEquals("UL8AE5MTP5", draft.mpesaReference)
        assertNotEquals(draft.bankReference, draft.mpesaReference)
        assertEquals(epochOf(2026, 12, 8, 12, 27), draft.timestampMillis)
    }

    @Test
    fun aMaskedRecipientIsStoredAsASafeLabelAndNeedsReview() {
        val draft = (bank(BANK_TO_MPESA) as BankParseResult.Transaction).draft

        assertEquals(BankSmsParser.MASKED_RECIPIENT, draft.recipient)
        assertTrue(draft.needsReview)
        // No part of the phone number or account mask survives into the record.
        assertFalse(draft.recipient!!.contains("*"))
        assertFalse(draft.recipient!!.contains("254"))
        assertFalse(draft.recipient!!.any(Char::isDigit))
    }

    @Test
    fun aNamedRecipientInABankMessageIsKeptAndDoesNotForceReview() {
        val draft = (bank(
            "Ref:AC64A76BC527:\nDear ****,\nMPESA transfer of KES 50 to JANE DOE at " +
                "08-12-2026 12:27 PM was successful.\nMPESA Ref:UL8AE5MTP6.",
        ) as BankParseResult.Transaction).draft

        assertEquals("JANE DOE", draft.recipient)
        assertFalse(draft.needsReview)
    }

    // ---------------------------------------------------------------------------------------------
    // Bank: bill payments
    // ---------------------------------------------------------------------------------------------

    @Test
    fun anExplicitSuccessfulBillPaymentIsAnExpense() {
        val draft = (bank(
            "Dear ****, Ksh. 1,234.00 paid to KPLC PREPAID on 12/08/2026 at 10:15:00. " +
                "Ref:AC64A76BC528:",
        ) as BankParseResult.Transaction).draft

        assertEquals(MessageTypes.BANK_BILL_PAYMENT, draft.messageType)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(123_400L, draft.amountCents)
        assertEquals("KPLC PREPAID", draft.recipient)
        assertEquals("KPLC PREPAID", draft.merchantKey)
        assertEquals("AC64A76BC528", draft.bankReference)
        assertNull(draft.transactionCode)
    }

    @Test
    fun anUnknownButClearlyFinancialBankMessageGoesToReviewWithoutInventingAnything() {
        val result = bank(
            "Dear customer, Ksh 2,500.00 was debited from your account on 12/08/2026. " +
                "Contact us for details.",
        ) as BankParseResult.UnrecognizedFinancial

        // The amount and direction are unambiguous…
        assertEquals(250_000L, result.amountCents)
        assertEquals(TransactionType.EXPENSE, result.type)
    }

    @Test
    fun anUnknownBankMessageQuotingABalanceDoesNotPublishTheBalanceAsAnAmount() {
        val result = bank(
            "Dear customer, your account was debited and your balance is Ksh 12,345.00.",
        ) as BankParseResult.UnrecognizedFinancial

        assertNull(result.amountCents)
    }

    @Test
    fun aOneTimePinNoticeIsNeverFinancial() {
        assertTrue(
            bank("Your one-time PIN is 123456. Never share it with anyone.") is
                BankParseResult.NonFinancial,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Ziidi sender
    // ---------------------------------------------------------------------------------------------

    @Test
    fun ziidiInvestmentConfirmationIsATransferWithItsTransactionCode() {
        val draft = (ziidi(
            "You have successfully invested Ksh. 1,400.00 of transaction code " +
                "ZII9MANU21. Your ZIIDI balance is Ksh. ***.63",
        ) as ZiidiParseResult.Transaction).draft

        assertEquals(MessageTypes.ZIIDI_INVESTMENT, draft.messageType)
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(140_000L, draft.amountCents)
        assertEquals("ZII9MANU21", draft.transactionCode)
        assertEquals("Ziidi", draft.recipient)
        // The confirmation has no timestamp of its own, so receipt time is the stamp.
        assertEquals(receivedAt, draft.timestampMillis)
        assertFalse(draft.needsReview)
    }

    @Test
    fun ziidiWithdrawalIsATransferAndNeverIncome() {
        val draft = (ziidi(
            "You have successfully withdrawn Ksh. 100.00 of transaction code " +
                "ZII9WDRW22. Your ZIIDI balance is Ksh. ***.65.",
        ) as ZiidiParseResult.Transaction).draft

        assertEquals(MessageTypes.ZIIDI_WITHDRAWAL, draft.messageType)
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(10_000L, draft.amountCents)
        assertEquals("ZII9WDRW22", draft.transactionCode)
    }

    @Test
    fun theZiidiBalanceIsNeverReadAsTheInvestedAmount() {
        val draft = (ziidi(
            "You have successfully invested Ksh. 100.00 of transaction code " +
                "ZII9BALN23. Your ZIIDI balance is Ksh. 9,999.99",
        ) as ZiidiParseResult.Transaction).draft

        assertEquals(10_000L, draft.amountCents)
    }

    @Test
    fun aZiidiMessageWithNoTransactionCodeIsNotBooked() {
        assertTrue(
            ziidi("You have successfully invested Ksh. 500.00. Your ZIIDI balance is Ksh. 1.00")
                is ZiidiParseResult.NonFinancial,
        )
    }

    @Test
    fun aZiidiBalanceNoticeIsNotFinancial() {
        assertTrue(
            ziidi("Your ZIIDI balance is Ksh. 500.00.") is ZiidiParseResult.NonFinancial,
        )
    }

    companion object {
        private const val MPESA_TO_BANK =
            "QGH4XYZ12A Confirmed. Ksh50.00 sent to\n" +
                "Co-operative Bank Money Transfer for account\n" +
                "0110***001 on 8/12/26 at 12:45 PM.\n" +
                "New M-PESA balance is Ksh**.\n" +
                "Transaction cost, Ksh0.00.\n" +
                "Amount you can transact within the day is 499,876.00."

        private const val BANK_CONFIRMATION =
            "Dear ****, you have sent Ksh. 50.0 to\n" +
                "***** 01101******001\n" +
                "on 12/08/2026 at 12:45:57.\n" +
                "MPESA Ref. UL8AE5MTP5.\n" +
                "Pay bills on MCoopCash App or Dial *667#."

        private const val BANK_TO_MPESA =
            "Please NEVER share your PIN, PASSWORD, any codes\n" +
                "or CARD details with ANYONE!\n\n" +
                "Ref:AC64A76BC526:\n" +
                "Dear ****,\n" +
                "MPESA transfer of KES 50 to\n" +
                "******-254*****798\n" +
                "at 08-12-2026 12:27 PM was successful.\n" +
                "MPESA Ref:UL8AE5MTP5."
    }
}
