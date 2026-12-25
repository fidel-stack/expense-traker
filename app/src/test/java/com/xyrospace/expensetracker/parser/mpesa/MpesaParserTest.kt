package com.xyrospace.expensetracker.parser.mpesa

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionType
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MpesaParserTest {

    private val nairobi: ZoneId = ZoneId.of("Africa/Nairobi")
    private val parser = MpesaParser()

    /** The SMS receipt time. Used only by formats that carry no date of their own. */
    private val receivedAt: Long = LocalDateTime.of(2026, 10, 20, 9, 0)
        .atZone(nairobi)
        .toInstant()
        .toEpochMilli()

    private fun timestamp(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .atZone(nairobi)
        .toInstant()
        .toEpochMilli()

    private fun parse(body: String): MpesaParseResult = parser.parse(body, receivedAt, nairobi)

    private fun draftOf(body: String): MpesaTransactionDraft =
        (parse(body) as MpesaParseResult.Transaction).draft

    // ---------------------------------------------------------------------------------------------
    // 1. Person-to-person send
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parsesPersonSendWithSeparateFeeAndCode() {
        val draft = draftOf(
            "QGH4XYZ12A Confirmed. Ksh500.00 sent to JOHN DOE 0712345678 on 5/10/26 at " +
                "1:12 PM. New M-PESA balance is Ksh1,234.00. Transaction cost, Ksh13.00.",
        )

        assertEquals(MessageTypes.PERSON_SEND, draft.messageType)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(50_000L, draft.amountCents)
        assertEquals(1_300L, draft.feeCents)
        assertEquals("JOHN DOE 0712345678", draft.recipient)
        assertEquals("QGH4XYZ12A", draft.transactionCode)
        assertEquals(timestamp(2026, 10, 5, 13, 12), draft.timestampMillis)
        assertFalse(draft.needsReview)
        assertFalse(draft.bankOriginated)
    }

    @Test
    fun maskedRecipientNameIsFlaggedForReviewInsteadOfUsedLiterally() {
        val draft = draftOf(
            "QGH4XYZ12A Confirmed. Ksh500.00 sent to JO** D*E on 5/10/26 at 1:12 PM.",
        )

        assertEquals(MpesaParser.UNKNOWN_RECIPIENT, draft.recipient)
        assertTrue(draft.needsReview)
    }

    @Test
    fun maskedPhoneNumberKeepsItsLabelWithoutFlaggingReview() {
        val draft = draftOf(
            "QGH4XYZ12A Confirmed. Ksh500.00 sent to JOHN DOE 071*****55 on 5/10/26 at " +
                "1:12 PM.",
        )

        assertEquals("JOHN DOE 071*****55", draft.recipient)
        assertFalse(draft.needsReview)
    }

    // ---------------------------------------------------------------------------------------------
    // 2. Merchant (till) payment
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parsesMerchantPaymentAndStripsTheSentencePeriodFromTheName() {
        val draft = draftOf(
            "TGH5ABC34B Confirmed. Ksh1,250.00 paid to NAIVAS SUPERMARKET. On 5/10/26 at " +
                "2:05 PM. New M-PESA balance is Ksh500.00.",
        )

        assertEquals(MessageTypes.MERCHANT_PAYMENT, draft.messageType)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(125_000L, draft.amountCents)
        assertEquals(0L, draft.feeCents)
        assertEquals("NAIVAS SUPERMARKET", draft.recipient)
        assertEquals(timestamp(2026, 10, 5, 14, 5), draft.timestampMillis)
    }

    // ---------------------------------------------------------------------------------------------
    // 3. Paybill payment
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parsesPaybillKeepingServiceAndAccountReference() {
        val draft = draftOf(
            "RKT8LMN90C Confirmed. Ksh2,000.00 sent to Safaricom Offers for account " +
                "123456. On 6/10/26 at 9:30 AM. Transaction cost, Ksh0.00.",
        )

        assertEquals(MessageTypes.PAYBILL_PAYMENT, draft.messageType)
        assertEquals(200_000L, draft.amountCents)
        assertEquals("Safaricom Offers — 123456", draft.recipient)
        assertEquals(timestamp(2026, 10, 6, 9, 30), draft.timestampMillis)
    }

    // ---------------------------------------------------------------------------------------------
    // 4. Money received
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parsersMoneyReceivedFromAPersonAsIncome() {
        val draft = draftOf(
            "MPE7QRS56D Confirmed. You have received Ksh3,500.00 from JANE WANJIKU " +
                "0722000111 on 7/10/26 at 10:15 AM. New M-PESA balance is Ksh4,000.00.",
        )

        assertEquals(MessageTypes.MONEY_RECEIVED, draft.messageType)
        assertEquals(TransactionType.INCOME, draft.type)
        assertEquals(350_000L, draft.amountCents)
        assertEquals("JANE WANJIKU 0722000111", draft.recipient)
        assertFalse(draft.bankOriginated)
        assertEquals(timestamp(2026, 10, 7, 10, 15), draft.timestampMillis)
    }

    @Test
    fun bankOriginatedMoneyReceivedIsATransferThatCanBeCorrected() {
        val draft = draftOf(
            "BNK1REV23K Confirmed. You have received Ksh10,000.00 from EQUITY BANK on " +
                "7/10/26 at 10:15 AM.",
        )

        assertEquals(TransactionType.TRANSFER, draft.type)
        assertTrue(draft.bankOriginated)
    }

    @Test
    fun aZiidiWithdrawalIsATransferEvenThoughItsTimeHasNoAt() {
        val draft = draftOf(
            "ZII5BACK33 Confirmed.You have received Ksh100.00 from ZIIDI on 24/12/26 8:45 AM. " +
                "New M-PESA balance is Ksh**.05.  See all your balances now https://example.com/a.",
        )

        assertEquals(MessageTypes.ZIIDI_WITHDRAWAL, draft.messageType)
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(10_000L, draft.amountCents)
        assertEquals("ZIIDI", draft.recipient)
        assertFalse(draft.needsReview)
        assertEquals(timestamp(2026, 12, 24, 8, 45), draft.timestampMillis)
    }

    @Test
    fun aPersonWhoseNameContainsZiidiIsStillIncome() {
        val draft = draftOf(
            "MPE7QRS56D Confirmed. You have received Ksh500.00 from ZIIDI TRADERS on " +
                "7/10/26 10:15 AM.",
        )

        assertEquals(MessageTypes.MONEY_RECEIVED, draft.messageType)
        assertEquals(TransactionType.INCOME, draft.type)
    }

    @Test
    fun aPersonWhoseNameContainsABankWordIsStillIncome() {
        // `COOPERATIVE` must not match `COOP`, and `FAMILY` alone is not a bank.
        val cooperative = draftOf(
            "MPE7QRS56D Confirmed. You have received Ksh500.00 from COOPERATIVE SOCIETY on " +
                "7/10/26 at 10:15 AM.",
        )
        val family = draftOf(
            "MPE8QRS56E Confirmed. You have received Ksh500.00 from MARY FAMILY on " +
                "7/10/26 at 10:15 AM.",
        )

        assertEquals(TransactionType.INCOME, cooperative.type)
        assertEquals(TransactionType.INCOME, family.type)
    }

    // ---------------------------------------------------------------------------------------------
    // 5. Airtime
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parsesAirtimeAndNeverAttachesAFee() {
        val draft = draftOf(
            "AIR2TME78E Confirmed. You bought Ksh100.00 of airtime on 8/10/26 at 7:45 AM. " +
                "New M-PESA balance is Ksh900.00. Transaction cost, Ksh5.00.",
        )

        assertEquals(MessageTypes.AIRTIME, draft.messageType)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(10_000L, draft.amountCents)
        // M-Pesa charges no fee for airtime, so the stray cost line is ignored.
        assertEquals(0L, draft.feeCents)
        assertEquals(MpesaParser.AIRTIME_RECIPIENT, draft.recipient)
        assertEquals(timestamp(2026, 10, 8, 7, 45), draft.timestampMillis)
    }

    // ---------------------------------------------------------------------------------------------
    // 6. Cash withdrawal
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parsesWithdrawalWithAgentNameAndFee() {
        val draft = draftOf(
            "WDR3CSH45F Confirmed. On 9/10/26 at 3:20 PM Withdraw Ksh2,000.00 from " +
                "2004986 - AGENT KILIMANI. Transaction cost, Ksh27.00. New M-PESA balance " +
                "is Ksh300.00.",
        )

        assertEquals(MessageTypes.WITHDRAWAL, draft.messageType)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(200_000L, draft.amountCents)
        assertEquals(2_700L, draft.feeCents)
        assertEquals("AGENT KILIMANI", draft.recipient)
        assertEquals(timestamp(2026, 10, 9, 15, 20), draft.timestampMillis)
    }

    @Test
    fun withdrawalWithoutAFeeSentenceKeepsOnlyTheAgentName() {
        val draft = draftOf(
            "WDR3CSH45F Confirmed. On 9/10/26 at 3:20 PM Withdraw Ksh2,000.00 from " +
                "2004986 - AGENT KILIMANI. New M-PESA balance is Ksh300.00.",
        )

        assertEquals(0L, draft.feeCents)
        // The balance sentence must never leak into the recipient label.
        assertEquals("AGENT KILIMANI", draft.recipient)
    }

    // ---------------------------------------------------------------------------------------------
    // 7. Cash deposit
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parsesCashDepositAsATransfer() {
        val draft = draftOf(
            "DEP4CSH67G Confirmed. Give Ksh1,500.00 cash to AGENT WESTLANDS on 10/10/26 " +
                "at 11:00 AM. New M-PESA balance is Ksh1,800.00.",
        )

        assertEquals(MessageTypes.CASH_DEPOSIT, draft.messageType)
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(150_000L, draft.amountCents)
        assertEquals("AGENT WESTLANDS", draft.recipient)
        assertEquals(timestamp(2026, 10, 10, 11, 0), draft.timestampMillis)
    }

    // ---------------------------------------------------------------------------------------------
    // 8. Fuliza fee
    // ---------------------------------------------------------------------------------------------

    @Test
    fun fulizaFeeBooksOnlyTheFeeAndNeverTheBorrowedAmountOrLimit() {
        val draft = draftOf(
            "FLZ9FEE01H Confirmed. Fuliza M-PESA amount is Ksh300.00. Fee charged Ksh5.00. " +
                "New M-PESA balance is Ksh1,000.00. New Fuliza M-PESA limit is Ksh1,200.00.",
        )

        assertEquals(MessageTypes.FULIZA_FEE, draft.messageType)
        assertEquals(TransactionType.EXPENSE, draft.type)
        assertEquals(0L, draft.amountCents)
        assertEquals(500L, draft.feeCents)
        assertNull(draft.recipient)
        // No date in this template, so the receipt time is the only honest timestamp.
        assertEquals(receivedAt, draft.timestampMillis)
    }

    // ---------------------------------------------------------------------------------------------
    // 9. Fuliza repayment
    // ---------------------------------------------------------------------------------------------

    @Test
    fun fulizaRepaymentIsATransferWithItsOwnCategoryLabel() {
        val draft = draftOf(
            "FLZ2PAY34J Confirmed. Ksh200.00 from your M-PESA has been used to partially pay " +
                "your outstanding Fuliza M-PESA. New M-PESA balance is Ksh800.00.",
        )

        assertEquals(MessageTypes.FULIZA_REPAYMENT, draft.messageType)
        assertEquals(TransactionType.TRANSFER, draft.type)
        assertEquals(20_000L, draft.amountCents)
        assertEquals(0L, draft.feeCents)
        assertEquals(MpesaParser.FULIZA_REPAYMENT_RECIPIENT, draft.recipient)
        assertEquals(receivedAt, draft.timestampMillis)
    }

    // ---------------------------------------------------------------------------------------------
    // Kenyan timestamps
    // ---------------------------------------------------------------------------------------------

    @Test
    fun timestampsUseNairobiRegardlessOfTheDeviceTimeZone() {
        assertEquals("Africa/Nairobi", MpesaParser.MPESA_ZONE.id)
        val body = "QGH4XYZ12A Confirmed. Ksh500.00 sent to JOHN DOE on 5/10/26 at 1:12 PM."
        val expected = timestamp(2026, 10, 5, 13, 12)
        val original = TimeZone.getDefault()
        try {
            // The production call path passes no zone, so each simulated device zone must still
            // produce the same instant for the same notice.
            for (deviceZone in listOf("UTC", "America/Los_Angeles", "Europe/London", "Pacific/Kiritimati")) {
                TimeZone.setDefault(TimeZone.getTimeZone(deviceZone))
                val draft = (parser.parse(body, receivedAt) as MpesaParseResult.Transaction).draft
                assertEquals("device zone $deviceZone", expected, draft.timestampMillis)
            }
        } finally {
            TimeZone.setDefault(original)
        }
    }

    @Test
    fun receiptFallbackIsIndependentOfTheDeviceTimeZone() {
        val body = "FLZ2PAY34J Confirmed. Ksh200.00 from your M-PESA has been used to fully " +
            "pay your outstanding Fuliza M-PESA."
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
            val draft = (parser.parse(body, receivedAt) as MpesaParseResult.Transaction).draft
            assertEquals(receivedAt, draft.timestampMillis)
        } finally {
            TimeZone.setDefault(original)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 10. Reversal
    // ---------------------------------------------------------------------------------------------

    @Test
    fun parsesReversalAsAReferenceAndNeverAsAnExpense() {
        val result = parse(
            "Reversal of transaction QGH4XYZ12A has been successfully reversed. Ksh500.00 " +
                "has been reversed back to your M-PESA account.",
        ) as MpesaParseResult.Reversal

        assertEquals("QGH4XYZ12A", result.referencedCode)
        assertEquals(50_000L, result.amountCents)
        assertEquals(receivedAt, result.timestampMillis)
        assertNull(result.reversalCode)
    }

    @Test
    fun reversalPrefersItsOwnCodeWhenTheTemplateCarriesOne() {
        val result = parse(
            "XYZ9REV01B Confirmed. Reversal of transaction QGH4XYZ12A has been " +
                "successfully reversed.",
        ) as MpesaParseResult.Reversal

        assertEquals("QGH4XYZ12A", result.referencedCode)
        assertEquals("XYZ9REV01B", result.reversalCode)
    }

    // ---------------------------------------------------------------------------------------------
    // Transaction code extraction
    // ---------------------------------------------------------------------------------------------

    @Test
    fun codeIsUppercasedAndConfirmedIsNeverPartOfIt() {
        val draft = draftOf(
            "qgh4xyz12a Confirmed.Ksh500.00 sent to JOHN DOE on 5/10/26 at 1:12 PM.",
        )
        assertEquals("QGH4XYZ12A", draft.transactionCode)
        assertEquals(50_000L, draft.amountCents)
    }

    @Test
    fun transactionCodeMustBeExactlyTenAlphanumericCharacters() {
        // The original M-Pesa requirement is ten alphanumeric characters.
        val exactlyTen = draftOf(
            "ABCD1234EF Confirmed. Ksh500.00 sent to JOHN DOE on 5/10/26 at 1:12 PM.",
        )
        assertEquals(10, exactlyTen.transactionCode.length)
        assertTrue(exactlyTen.transactionCode.all { it.isLetterOrDigit() })

        // A shorter code must not be treated as a valid confirmation header.
        val tooShort = parse(
            "ABCD1234E Confirmed. Ksh500.00 sent to JOHN DOE on 5/10/26 at 1:12 PM.",
        )
        assertTrue(
            "A nine-character code must not parse as a transaction, was $tooShort",
            tooShort is MpesaParseResult.NonFinancial ||
                tooShort is MpesaParseResult.UnrecognizedFinancial,
        )
        assertNull((tooShort as? MpesaParseResult.UnrecognizedFinancial)?.transactionCode)

        // A longer run of characters must not be truncated into a ten-character code.
        val tooLong = parse(
            "ABCD1234EFG Confirmed. Ksh500.00 sent to JOHN DOE on 5/10/26 at 1:12 PM.",
        )
        assertFalse(
            "An eleven-character run must not be accepted as a code",
            tooLong is MpesaParseResult.Transaction &&
                tooLong.draft.transactionCode.length == 10,
        )
    }

    @Test
    fun confirmationHeaderWithoutABodyIsInvalid() {
        val result = parse("QGH4XYZ12A Confirmed.")
        assertEquals(MpesaParseResult.Invalid(InvalidReason.UNREADABLE_CODE), result)
        assertEquals(
            MpesaParseResult.Invalid(InvalidReason.EMPTY_BODY),
            parse("   "),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Noise, balances and unstructured financial notices
    // ---------------------------------------------------------------------------------------------

    @Test
    fun balancesLimitsPromotionsAndServiceNoticesAreNotFinancial() {
        assertEquals(
            MpesaParseResult.NonFinancial,
            parse("Your M-PESA balance is Ksh1,234.00. New Fuliza M-PESA limit is Ksh0.00."),
        )
        assertEquals(
            MpesaParseResult.NonFinancial,
            parse("Congratulations! You have won Ksh1,000.00 in the M-PESA promotion."),
        )
        assertEquals(
            MpesaParseResult.NonFinancial,
            parse("Your M-PESA one-time PIN is 123456. Do not share it."),
        )
        assertEquals(MpesaParseResult.NonFinancial, parse("Lunch at 1pm?"))
    }

    @Test
    fun unstructuredFinancialNoticeKeepsOnlyAnUnambiguousAmount() {
        val result = parse(
            "Ksh50.00 was sent from your M-PESA account and could not be matched.",
        ) as MpesaParseResult.UnrecognizedFinancial

        assertNull(result.transactionCode)
        assertEquals(5_000L, result.amountCents)
        assertEquals(TransactionType.EXPENSE, result.type)
        assertEquals(receivedAt, result.timestampMillis)
    }

    @Test
    fun ambiguousNoticeNeverGuessesAmountOrDirection() {
        val result = parse(
            "Ksh50.00 was sent. Ksh20.00 was credited. New M-PESA balance is Ksh10.00.",
        ) as MpesaParseResult.UnrecognizedFinancial

        assertNull(result.amountCents)
        assertNull(result.type)
    }

    @Test
    fun noticeWithACodeButNoSupportedTemplateIsReportedWithItsCode() {
        val result = parse(
            "ABC1234567 Confirmed. Ksh75.00 was debited from your M-PESA for a service fee.",
        ) as MpesaParseResult.UnrecognizedFinancial

        assertEquals("ABC1234567", result.transactionCode)
        assertEquals(7_500L, result.amountCents)
        assertEquals(TransactionType.EXPENSE, result.type)
    }
}
