package com.xyrospace.expensetracker.parser.mpesa

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.parser.bank.BankTransferServices
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure, Android-free M-Pesa notice parser.
 *
 * Each supported format has its own pattern and its own function so formats stay independently
 * testable. Specialised formats are always tried before generic ones, which is what stops a
 * Fuliza fee from being read as a person-to-person payment or a paybill from being read as a
 * plain `sent to` transfer.
 *
 * The parser never sees a message that failed the sender allowlist: [com.xyrospace.expensetracker
 * .sms.SmsMonitoringCoordinator] only reads the body after the sender check passes.
 */
@Singleton
class MpesaParser @Inject constructor() {

    /**
     * @param body the reconstructed message, already allowed through the sender allowlist
     * @param receivedAtMillis the SMS receipt time, used only for notices that carry no date
     * @param zoneId the zone M-Pesa wall-clock times are read in. It defaults to
     * [MPESA_ZONE] rather than the device zone: a notice always quotes Kenyan time, so the same
     * SMS must book the same instant on a device that is travelling or has its zone misconfigured.
     */
    fun parse(
        body: String,
        receivedAtMillis: Long,
        zoneId: ZoneId = MPESA_ZONE,
    ): MpesaParseResult {
        val text = body.trim()
        if (text.isEmpty()) return MpesaParseResult.Invalid(InvalidReason.EMPTY_BODY)

        // 1. Reversals have no `Confirmed.` header, so they are matched first.
        MpesaPatterns.REVERSAL.find(text)?.let { match ->
            return parseReversal(match, text, receivedAtMillis, zoneId)
        }

        val prefix = MpesaPatterns.CODE_PREFIX.find(text)
        if (prefix == null) {
            // No transaction header: decide between noise and an unstructured money notice.
            if (MpesaPatterns.isClearlyNonFinancial(text)) return MpesaParseResult.NonFinancial
            if (MpesaPatterns.looksFinancial(text)) {
                return unrecognized(code = null, text = text, receivedAtMillis = receivedAtMillis, zoneId = zoneId)
            }
            return MpesaParseResult.NonFinancial
        }

        val code = prefix.groupValues[1].uppercase(Locale.ROOT)
        val remainder = text.substring(prefix.range.last + 1)
        if (remainder.isBlank()) return MpesaParseResult.Invalid(InvalidReason.UNREADABLE_CODE)

        // 2-10: specialised formats before generic ones.
        parseFulizaFee(remainder, code, receivedAtMillis)?.let { return it }
        parseFulizaRepayment(remainder, code, receivedAtMillis)?.let { return it }
        parseWithdrawal(remainder, code, zoneId)?.let { return it }
        parseCashDeposit(remainder, code, zoneId)?.let { return it }
        parseAirtime(remainder, code, zoneId)?.let { return it }
        parseMerchant(remainder, code, zoneId)?.let { return it }
        // A bank transfer shares the `sent to … for account …` shape with a PayBill, so the
        // service name is what decides between them and it has to be checked first.
        parseBankTransfer(remainder, code, zoneId)?.let { return it }
        parsePaybill(remainder, code, zoneId)?.let { return it }
        // Likewise `sent to ZIIDI` would otherwise look like an ordinary person-to-person payment.
        parseZiidiInvestment(remainder, code, zoneId)?.let { return it }
        parsePersonSend(remainder, code, zoneId)?.let { return it }
        // Money coming back from Ziidi is worded like a payment from a person.
        parseZiidiWithdrawal(remainder, code, zoneId)?.let { return it }
        parseMoneyReceived(remainder, code, zoneId)?.let { return it }

        // 11. Financial but unsupported: keep what is safe, invent nothing.
        return unrecognized(code = code, text = remainder, receivedAtMillis = receivedAtMillis, zoneId = zoneId)
    }

    // ---------------------------------------------------------------------------------------------
    // 1. Reversal
    // ---------------------------------------------------------------------------------------------

    private fun parseReversal(
        match: MatchResult,
        text: String,
        receivedAtMillis: Long,
        zoneId: ZoneId,
    ): MpesaParseResult {
        val referencedCode = match.groupValues[1].uppercase(Locale.ROOT)
        val amount = MpesaAmountParser.findFirstAmount(text)
        val timestamp = MpesaDateParser.findFirstTimestamp(text, zoneId) ?: receivedAtMillis
        // Some templates also quote the reversing transaction's own code; keep it when present.
        val reversalCode = MpesaPatterns.ANY_CODE.findAll(text)
            .map { it.groupValues[1].uppercase(Locale.ROOT) }
            .firstOrNull { it != referencedCode && it.any(Char::isDigit) }
        return MpesaParseResult.Reversal(
            referencedCode = referencedCode,
            amountCents = amount,
            timestampMillis = timestamp,
            reversalCode = reversalCode,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 2. Fuliza fee
    // ---------------------------------------------------------------------------------------------

    private fun parseFulizaFee(
        remainder: String,
        code: String,
        receivedAtMillis: Long,
    ): MpesaParseResult? {
        val match = MpesaPatterns.FULIZA_FEE.find(remainder) ?: return null
        val fee = MpesaAmountParser.fromGroup(match.groupValues[2]) ?: return null
        // Only the fee is booked. The borrowed amount and the outstanding total are balances and
        // must never become an expense.
        return transaction(
            messageType = MessageTypes.FULIZA_FEE,
            type = TransactionType.EXPENSE,
            amountCents = 0L,
            feeCents = fee,
            recipient = null,
            code = code,
            // This notice carries no date of its own, so the receipt time is the correct stamp.
            timestampMillis = receivedAtMillis,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 3. Fuliza repayment
    // ---------------------------------------------------------------------------------------------

    private fun parseFulizaRepayment(
        remainder: String,
        code: String,
        receivedAtMillis: Long,
    ): MpesaParseResult? {
        val match = MpesaPatterns.FULIZA_REPAYMENT.find(remainder) ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        val fee = MpesaPatterns.FEE_CHARGED.find(remainder)
            ?.let { MpesaAmountParser.fromGroup(it.groupValues[1]) } ?: 0L
        return transaction(
            messageType = MessageTypes.FULIZA_REPAYMENT,
            // Money moving out of the M-Pesa balance to clear a loan: neither income nor expense.
            type = TransactionType.TRANSFER,
            amountCents = amount,
            feeCents = fee,
            recipient = FULIZA_REPAYMENT_RECIPIENT,
            code = code,
            timestampMillis = receivedAtMillis,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 4. Cash withdrawal
    // ---------------------------------------------------------------------------------------------

    private fun parseWithdrawal(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val head = MpesaPatterns.WITHDRAWAL_HEAD.find(remainder) ?: return null
        val timestamp = MpesaDateParser.parse(head.groupValues[1], head.groupValues[2], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(head.groupValues[3]) ?: return null
        val tail = remainder.substring(head.range.last + 1)
        val agent = agentName(tail) ?: return null
        val fee = transactionFee(tail)
        return transaction(
            messageType = MessageTypes.WITHDRAWAL,
            type = TransactionType.EXPENSE,
            amountCents = amount,
            feeCents = fee,
            recipient = agent,
            code = code,
            timestampMillis = timestamp,
        )
    }

    /**
     * `2004986 - AGENT NAME. Transaction cost, Ksh27.00.` The agent number is dropped so the
     * recipient stays readable. The name ends at the first sentence boundary, so a fee sentence or
     * a `New M-PESA balance` sentence can never be absorbed into it.
     */
    private fun agentName(tail: String): String? {
        val name = cleanLabel(tail.substringBefore(SENTENCE_END))
        return name.ifBlank { null }
    }

    // ---------------------------------------------------------------------------------------------
    // 5. Cash deposit
    // ---------------------------------------------------------------------------------------------

    private fun parseCashDeposit(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.CASH_DEPOSIT.find(remainder) ?: return null
        val timestamp = MpesaDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        val recipient = cleanLabel(match.groupValues[2]).ifBlank { return null }
        return transaction(
            messageType = MessageTypes.CASH_DEPOSIT,
            // Cash handed to an agent moves money into M-Pesa: it changes where the money sits,
            // so it is a transfer and must not move income or expense totals.
            type = TransactionType.TRANSFER,
            amountCents = amount,
            feeCents = transactionFee(remainder),
            recipient = recipient,
            code = code,
            timestampMillis = timestamp,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 6. Airtime
    // ---------------------------------------------------------------------------------------------

    private fun parseAirtime(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.AIRTIME.find(remainder) ?: return null
        val timestamp = MpesaDateParser.parse(match.groupValues[2], match.groupValues[3], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        return transaction(
            messageType = MessageTypes.AIRTIME,
            type = TransactionType.EXPENSE,
            amountCents = amount,
            // M-Pesa charges no fee for airtime, so a stray `Transaction cost` elsewhere in the
            // notice is never attached to this purchase.
            feeCents = 0L,
            recipient = AIRTIME_RECIPIENT,
            code = code,
            timestampMillis = timestamp,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 7. Merchant / till payment
    // ---------------------------------------------------------------------------------------------

    private fun parseMerchant(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.MERCHANT.find(remainder) ?: return null
        val timestamp = MpesaDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        // The period before ` on 5/10/26` belongs to the sentence, not to the merchant.
        val merchant = cleanLabel(match.groupValues[2]).ifBlank { return null }
        return transaction(
            messageType = MessageTypes.MERCHANT_PAYMENT,
            type = TransactionType.EXPENSE,
            amountCents = amount,
            feeCents = transactionFee(remainder),
            recipient = merchant,
            code = code,
            timestampMillis = timestamp,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 8. Paybill / service payment
    // ---------------------------------------------------------------------------------------------

    private fun parsePaybill(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.PAYBILL.find(remainder) ?: return null
        val timestamp = MpesaDateParser.parse(match.groupValues[4], match.groupValues[5], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        val service = cleanLabel(match.groupValues[2]).ifBlank { return null }
        val account = cleanLabel(match.groupValues[3]).ifBlank { return null }
        return transaction(
            messageType = MessageTypes.PAYBILL_PAYMENT,
            type = TransactionType.EXPENSE,
            amountCents = amount,
            feeCents = transactionFee(remainder),
            // Both halves are kept: `Safaricom Offers` alone would lose the bill reference.
            recipient = "$service$ACCOUNT_SEPARATOR$account",
            code = code,
            timestampMillis = timestamp,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 8b. M-Pesa to the user's own bank account
    // ---------------------------------------------------------------------------------------------

    /**
     * `Ksh50.00 sent to Co-operative Bank Money Transfer for account 0110***001 on …`.
     *
     * Money leaving M-Pesa for the user's own bank account changes where it is held, so it is a
     * transfer: it stays visible in History but never moves income or expense totals. Only a
     * recognised bank-transfer service qualifies, so a merchant whose name merely contains
     * `Bank` still falls through to the PayBill or person parser. The account number is never
     * captured — the recipient is the bank itself.
     */
    private fun parseBankTransfer(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.PAYBILL.find(remainder) ?: return null
        val bank = BankTransferServices.canonicalRecipient(match.groupValues[2]) ?: return null
        val timestamp = MpesaDateParser.parse(match.groupValues[4], match.groupValues[5], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        return transaction(
            messageType = MessageTypes.BANK_TRANSFER,
            type = TransactionType.TRANSFER,
            amountCents = amount,
            feeCents = transactionFee(remainder),
            recipient = bank,
            code = code,
            timestampMillis = timestamp,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 8c. Ziidi automatic investment
    // ---------------------------------------------------------------------------------------------

    /**
     * `Ksh18.00 sent to ZIIDI on 8/12/26 at 1:16 PM` — the Auto Invest confirmation.
     *
     * It is a transfer into an investment, never an expense, and it is a separate financial event
     * from the bill payment that triggered it: the two are never combined or reclassified.
     */
    private fun parseZiidiInvestment(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.PERSON_SEND.find(remainder) ?: return null
        if (!cleanLabel(match.groupValues[2]).equals(ZIIDI_RECIPIENT, ignoreCase = true)) return null
        val timestamp = MpesaDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        return transaction(
            messageType = MessageTypes.ZIIDI_INVESTMENT,
            type = TransactionType.TRANSFER,
            amountCents = amount,
            feeCents = transactionFee(remainder),
            recipient = ZIIDI_RECIPIENT,
            code = code,
            timestampMillis = timestamp,
        )
    }

    /**
     * `You have received Ksh100.00 from ZIIDI on 24/12/26 8:45 AM`: the user's own money coming
     * back, so it is a transfer and never income. It shares its message type and code with the
     * `ZIIDI` sender's confirmation, which makes whichever arrives second a duplicate.
     */
    private fun parseZiidiWithdrawal(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.MONEY_RECEIVED.find(remainder) ?: return null
        if (!cleanLabel(match.groupValues[2]).equals(ZIIDI_RECIPIENT, ignoreCase = true)) return null
        val timestamp = MpesaDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        return transaction(
            messageType = MessageTypes.ZIIDI_WITHDRAWAL,
            type = TransactionType.TRANSFER,
            amountCents = amount,
            feeCents = transactionFee(remainder),
            recipient = ZIIDI_RECIPIENT,
            code = code,
            timestampMillis = timestamp,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 9. Person-to-person payment
    // ---------------------------------------------------------------------------------------------

    private fun parsePersonSend(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.PERSON_SEND.find(remainder) ?: return null
        val timestamp = MpesaDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        val label = resolveRecipientLabel(match.groupValues[2]) ?: return null
        return transaction(
            messageType = MessageTypes.PERSON_SEND,
            type = TransactionType.EXPENSE,
            amountCents = amount,
            feeCents = transactionFee(remainder),
            recipient = label.value,
            code = code,
            timestampMillis = timestamp,
            needsReview = label.needsReview,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 10. Money received
    // ---------------------------------------------------------------------------------------------

    private fun parseMoneyReceived(
        remainder: String,
        code: String,
        zoneId: ZoneId,
    ): MpesaParseResult? {
        val match = MpesaPatterns.MONEY_RECEIVED.find(remainder) ?: return null
        val timestamp = MpesaDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        val label = resolveRecipientLabel(match.groupValues[2]) ?: return null
        val fromBank = isBankOriginated(label.value)
        return transaction(
            messageType = MessageTypes.MONEY_RECEIVED,
            // Money arriving from one of your own accounts is a transfer between holdings, not
            // new income. The user can correct that from the transaction details screen.
            type = if (fromBank) TransactionType.TRANSFER else TransactionType.INCOME,
            amountCents = amount,
            feeCents = transactionFee(remainder),
            recipient = label.value,
            code = code,
            timestampMillis = timestamp,
            needsReview = label.needsReview,
            bankOriginated = fromBank,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 11. Unrecognized financial fallback
    // ---------------------------------------------------------------------------------------------

    /**
     * Keeps only what the notice states unambiguously. A balance or limit figure is never used as
     * an amount, and more than one distinct amount in the same notice means none of them can be
     * attributed with confidence.
     */
    private fun unrecognized(code: String?, text: String, receivedAtMillis: Long, zoneId: ZoneId): MpesaParseResult {
        val amount = if (MpesaPatterns.mentionsBalanceOrLimit(text)) {
            null
        } else {
            MpesaAmountParser.findAllAmounts(text).distinct().singleOrNull()
        }
        return MpesaParseResult.UnrecognizedFinancial(
            transactionCode = code,
            amountCents = amount,
            type = guessDirection(text),
            timestampMillis = MpesaDateParser.findFirstTimestamp(text, zoneId) ?: receivedAtMillis,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private fun transaction(
        messageType: String,
        type: TransactionType,
        amountCents: Long,
        feeCents: Long,
        recipient: String?,
        code: String,
        timestampMillis: Long,
        needsReview: Boolean = false,
        bankOriginated: Boolean = false,
    ): MpesaParseResult = MpesaParseResult.Transaction(
        MpesaTransactionDraft(
            messageType = messageType,
            type = type,
            amountCents = amountCents,
            feeCents = feeCents,
            recipient = recipient,
            transactionCode = code,
            timestampMillis = timestampMillis,
            needsReview = needsReview,
            bankOriginated = bankOriginated,
        ),
    )

    private fun transactionFee(text: String): Long =
        MpesaPatterns.TRANSACTION_FEE.find(text)
            ?.let { MpesaAmountParser.fromGroup(it.groupValues[1]) }
            ?: 0L

    /** Drops sentence punctuation while leaving punctuation inside a real name untouched. */
    private fun cleanLabel(raw: String): String =
        raw.trim().trimEnd('.', ',', ';', ':').trim()

    private data class RecipientLabel(val value: String, val needsReview: Boolean)

    /**
     * `JOHN DOE 070*****55` keeps both halves: the name is readable and the masked number is part
     * of the label. A mask inside the *name* means the identity cannot be reconstructed, so the
     * label becomes `Unknown recipient` and the record is flagged for review.
     */
    private fun resolveRecipientLabel(raw: String): RecipientLabel? {
        val cleaned = cleanLabel(raw)
        if (cleaned.isEmpty()) return null
        val nameMasked = cleaned.split(WHITESPACE).any { token ->
            token.contains(MASKING_CHARACTER) && !PHONE_LIKE.matches(token)
        }
        return if (nameMasked) {
            RecipientLabel(value = UNKNOWN_RECIPIENT, needsReview = true)
        } else {
            RecipientLabel(value = cleaned, needsReview = false)
        }
    }

    /**
     * Bank senders are matched on whole words with an optional `BANK` suffix so `KCB` matches
     * `KCB BANK` and `COOPBANK`, while a personal name that merely contains one of these strings
     * (`COOPERATIVE`, `ABSALUTE`) never matches. `Family` is required to be followed by `Bank`,
     * because on its own it is far more likely to be part of a person's name.
     */
    private fun isBankOriginated(sender: String): Boolean = BANK_SENDER.containsMatchIn(sender)

    /**
     * Direction for an unstructured notice. When both directions appear the notice is ambiguous
     * and the caller must leave it unresolved rather than guess.
     */
    private fun guessDirection(text: String): TransactionType? {
        val expense = DIRECTION_EXPENSE.containsMatchIn(text)
        val income = DIRECTION_INCOME.containsMatchIn(text)
        return when {
            expense && income -> null
            expense -> TransactionType.EXPENSE
            income -> TransactionType.INCOME
            else -> null
        }
    }

    companion object {
        /**
         * M-Pesa always writes Kenyan wall-clock time, so this is a fact about the sender, not a
         * device setting. Tests parse the same notice under several device zones to prove it.
         */
        val MPESA_ZONE: ZoneId = ZoneId.of("Africa/Nairobi")

        const val UNKNOWN_RECIPIENT = "Unknown recipient"
        const val AIRTIME_RECIPIENT = "Airtime"
        const val FULIZA_REPAYMENT_RECIPIENT = "Fuliza repayment"
        const val ACCOUNT_SEPARATOR = " \u2014 "

        /** The `ZIIDI` investment product, as M-Pesa prints its name. */
        const val ZIIDI_RECIPIENT = "ZIIDI"

        private const val MASKING_CHARACTER = '*'
        private val WHITESPACE = Regex("""\s+""")

        /** A masked token that still looks like a Kenyan number is a number, not a hidden name. */
        private val PHONE_LIKE = Regex("""^\+?(?:254|0)\d[\d*]*$""")

        private val BANK_SENDER = Regex(
            """\b(?:I&M BANK|IM BANK|STANCHART|STANBIC|EQUITY|CO-OP|COOP|ABSA|NCBA|KCB|DTB)""" +
                """(?:[\s-]*BANK)?\b|\bFAMILY\s+BANK\b""",
            RegexOption.IGNORE_CASE,
        )

        private const val SENTENCE_END = "."

        private val DIRECTION_EXPENSE = Regex(
            """\b(?:sent|paid|payment|bought|withdraw|withdrawal|debited)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val DIRECTION_INCOME = Regex(
            """\b(?:received|credited)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
