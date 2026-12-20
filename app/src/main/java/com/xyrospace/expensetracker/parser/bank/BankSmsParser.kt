package com.xyrospace.expensetracker.parser.bank

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.parser.mpesa.MpesaAmountParser
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure, Android-free parser for bank notifications.
 *
 * Only formats backed by a real template and covered by tests are recognised here; everything else
 * that is clearly financial is reported as [BankParseResult.UnrecognizedFinancial] so it reaches the
 * review workflow instead of being guessed at. Nothing in this class reads or retains an SMS body
 * beyond the single call that produced the result.
 *
 * Two bank-side events are deliberately distinct:
 *
 *  * A *confirmation* of an M-Pesa-to-bank transfer is evidence about a movement M-Pesa reports
 *    itself. It becomes [BankParseResult.MpesaTransferConfirmation] and never a transaction of its
 *    own, because the money left the M-Pesa wallet exactly once.
 *  * An *outgoing* payment (bank to someone's M-Pesa, or a bill) is a real new expense and becomes
 *    a [BankParseResult.Transaction].
 */
@Singleton
class BankSmsParser @Inject constructor() {

    fun parse(
        body: String,
        receivedAtMillis: Long,
        zoneId: ZoneId = MPESA_ZONE,
    ): BankParseResult {
        val text = body.trim()
        if (text.isEmpty()) return BankParseResult.NonFinancial

        // Supported templates are tried before the noise filter on purpose: a genuine payment
        // message can carry a `never share your PIN` banner or a `pay bills on our app` line, and
        // those must not suppress a real transaction.

        // 0. A payment that did not go through moved no money, whatever amount it quotes.
        if (FAILED_PAYMENT.containsMatchIn(text)) return BankParseResult.NonFinancial

        // 1. Co-operative Bank confirmation of an M-Pesa-to-bank transfer.
        parseTransferConfirmation(text, receivedAtMillis, zoneId)?.let { return it }

        // 2. Co-operative Bank outgoing payment to another person's M-Pesa.
        parseOutgoingMpesaPayment(text, zoneId)?.let { return it }

        // 3. Co-operative Bank bill or merchant payment.
        parseBillPayment(text, zoneId)?.let { return it }

        // 4. Successful card payment.
        parseCardPayment(text, zoneId)?.let { return it }

        // 5. Clearly financial but not a supported template: keep only what is unambiguous.
        if (isUnsupportedCardEvent(text)) return unrecognized(text, receivedAtMillis, zoneId)
        if (isNoise(text)) return BankParseResult.NonFinancial
        if (looksFinancial(text)) return unrecognized(text, receivedAtMillis, zoneId)
        return BankParseResult.NonFinancial
    }

    // ---------------------------------------------------------------------------------------------
    // 1. Confirmation of an M-Pesa-to-bank transfer
    // ---------------------------------------------------------------------------------------------

    /**
     * `you have sent Ksh. 50.0 to ***** 01101******001 on 12/08/2026 at 12:45:57. MPESA Ref. UL8AE5MTP5.`
     *
     * The masked account is discarded: it is not the recipient name and must never be stored. The
     * trailing `Pay bills on MCoopCash App or Dial *667#` is promotional text and is ignored, so
     * the message is never mistaken for a PayBill payment.
     */
    private fun parseTransferConfirmation(
        text: String,
        receivedAtMillis: Long,
        zoneId: ZoneId,
    ): BankParseResult? {
        val match = CONFIRMATION.find(text) ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        val timestamp = BankDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: receivedAtMillis
        val mpesaReference = MPESA_REFERENCE.find(text)
            ?.groupValues?.get(1)
            ?.uppercase(Locale.ROOT)
            ?: return null
        return BankParseResult.MpesaTransferConfirmation(
            mpesaReference = mpesaReference,
            amountCents = amount,
            timestampMillis = timestamp,
            bankReference = findBankReference(text),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 2. Bank to another person's M-Pesa
    // ---------------------------------------------------------------------------------------------

    /**
     * `MPESA transfer of KES 50 to ******-254*****798 at 08-12-2026 12:27 PM was successful.
     * MPESA Ref:UL8AE5MTP5.` with a separate `Ref:AC64A76BC526:` bank reference.
     *
     * This is money leaving the bank for someone else, so it is an expense. The two references are
     * different identifiers and are kept apart. A masked recipient is stored as a safe label and
     * flagged for review rather than persisting any part of a phone number.
     */
    private fun parseOutgoingMpesaPayment(text: String, zoneId: ZoneId): BankParseResult? {
        val match = OUTGOING_MPESA.find(text) ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        val timestamp = BankDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: return null
        val recipient = safeRecipientLabel(match.groupValues[2])
        val mpesaReference = MPESA_REFERENCE.find(text)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
        val bankReference = findBankReference(text)
        return BankParseResult.Transaction(
            BankTransactionDraft(
                messageType = MessageTypes.BANK_MPESA_PAYMENT,
                type = TransactionType.EXPENSE,
                amountCents = amount,
                recipient = recipient.value,
                merchantKey = "",
                transactionCode = mpesaReference,
                timestampMillis = timestamp,
                // A masked recipient cannot be categorised with confidence, so the record is
                // saved (amount and direction are certain) and handed to the review workflow.
                needsReview = recipient.needsReview,
                bankReference = bankReference,
                mpesaReference = mpesaReference,
            ),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 3. Bank bill payment
    // ---------------------------------------------------------------------------------------------

    /**
     * `Ksh. 1,234.00 paid to KPLC PREPAID on 12/08/2026 at 10:15:00. Ref:…`.
     *
     * The amount must sit directly before `paid to … on <date> at <time>`, which is what keeps a
     * sentence telling the customer *how* to pay a bill from becoming a transaction.
     */
    private fun parseBillPayment(text: String, zoneId: ZoneId): BankParseResult? {
        val match = BILL_PAYMENT.find(text) ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[1]) ?: return null
        val biller = cleanLabel(match.groupValues[2]).ifBlank { return null }
        val timestamp = BankDateParser.parse(match.groupValues[3], match.groupValues[4], zoneId)
            ?: return null
        return BankParseResult.Transaction(
            BankTransactionDraft(
                messageType = MessageTypes.BANK_BILL_PAYMENT,
                type = TransactionType.EXPENSE,
                amountCents = amount,
                recipient = biller,
                merchantKey = MerchantIdentity.normalize(biller),
                transactionCode = null,
                timestampMillis = timestamp,
                needsReview = false,
                bankReference = findBankReference(text),
                mpesaReference = null,
            ),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // 4. Card payment
    // ---------------------------------------------------------------------------------------------

    /**
     * `Card PAYMENT transaction dated 26-OCT-2026 11:25:56 of USD 45.45  SHOP#123>480-555 US Was Successful.`
     *
     * The amount keeps its original currency and is never converted. The notice carries no
     * reference, so none is invented: the caller recognises a redelivery by merchant and time.
     */
    private fun parseCardPayment(text: String, zoneId: ZoneId): BankParseResult? {
        val match = CARD_PAYMENT.find(text) ?: return null
        val timestamp = BankDateParser.parse(match.groupValues[1], match.groupValues[2], zoneId)
            ?: return null
        val amount = MpesaAmountParser.fromGroup(match.groupValues[4]) ?: return null
        val merchant = cardMerchant(match.groupValues[5])
        return BankParseResult.Transaction(
            BankTransactionDraft(
                messageType = MessageTypes.CARD_PAYMENT,
                type = TransactionType.EXPENSE,
                amountCents = amount,
                recipient = merchant,
                merchantKey = MerchantIdentity.normalize(merchant.orEmpty()),
                transactionCode = null,
                timestampMillis = timestamp,
                needsReview = merchant == null,
                currency = match.groupValues[3],
            ),
        )
    }

    /**
     * The merchant name without its location (everything after `>`) or order numbers. An order
     * number changes on every payment, so keeping it would give one merchant many identities.
     */
    private fun cardMerchant(raw: String): String? = cleanLabel(
        raw.substringBefore('>')
            .replace(ORDER_NUMBER, " ")
            .replace(DIGIT_RUN, " ")
            .replace(Regex("""\s+"""), " "),
    ).takeIf { label -> label.any { it.isLetterOrDigit() } }

    /** A priced card event in wording that is not supported. One-time codes are not events. */
    private fun isUnsupportedCardEvent(text: String): Boolean =
        CARD_EVENT.containsMatchIn(text) &&
            !OTP_WORDING.containsMatchIn(text) &&
            !PROMOTIONAL.containsMatchIn(text)

    // ---------------------------------------------------------------------------------------------
    // 5. Financial but unsupported
    // ---------------------------------------------------------------------------------------------

    /**
     * Keeps an unambiguous amount and an unambiguous direction, and nothing else. A balance figure
     * is never treated as the payment amount, and two different amounts mean neither can be
     * attributed, so the review record carries no amount at all.
     */
    private fun unrecognized(text: String, receivedAtMillis: Long, zoneId: ZoneId): BankParseResult {
        val amount = if (MENTIONS_BALANCE.containsMatchIn(text)) {
            null
        } else {
            MpesaAmountParser.findAllAmounts(text).distinct().singleOrNull()
        }
        return BankParseResult.UnrecognizedFinancial(
            amountCents = amount,
            type = direction(text),
            timestampMillis = BankDateParser.findFirstTimestamp(text, zoneId) ?: receivedAtMillis,
        )
    }

    /** Both directions present means the notice is ambiguous, so no direction is claimed. */
    private fun direction(text: String): TransactionType? {
        val expense = EXPENSE_WORDING.containsMatchIn(text)
        val income = INCOME_WORDING.containsMatchIn(text)
        return when {
            expense && income -> null
            expense -> TransactionType.EXPENSE
            income -> TransactionType.INCOME
            else -> null
        }
    }

    private fun looksFinancial(text: String): Boolean =
        HAS_MONEY.containsMatchIn(text) &&
            (TRANSACTION_VERB.containsMatchIn(text) || ACCOUNT_WORDING.containsMatchIn(text))

    /**
     * OTPs, PIN warnings, balances and marketing never become financial records. The Co-operative
     * Bank safety banner (`Please NEVER share your PIN…`) is part of a real payment message, so it
     * is only treated as noise when nothing else in the message priced a transaction.
     */
    private fun isNoise(text: String): Boolean {
        if (SERVICE_ANNOUNCEMENT.containsMatchIn(text)) return true
        if (PROMOTIONAL.containsMatchIn(text) && !HAS_MONEY.containsMatchIn(text)) return true
        if (otpOnly(text)) return true
        return MENTIONS_BALANCE.containsMatchIn(text) && !TRANSACTION_VERB.containsMatchIn(text)
    }

    private fun otpOnly(text: String): Boolean =
        OTP_WORDING.containsMatchIn(text) && !HAS_MONEY.containsMatchIn(text)

    private data class SafeLabel(val value: String, val needsReview: Boolean)

    /**
     * A recipient containing any masking character or a phone-like digit run cannot be identified,
     * and no part of it may be stored. It becomes `M-Pesa recipient` and requires review.
     */
    private fun safeRecipientLabel(raw: String): SafeLabel {
        val cleaned = cleanLabel(raw)
        val hasMasking = cleaned.contains('*')
        val phoneLike = PHONE_LIKE.containsMatchIn(cleaned)
        val digitRun = DIGIT_RUN.containsMatchIn(cleaned)
        return if (hasMasking || phoneLike || digitRun) {
            SafeLabel(value = MASKED_RECIPIENT, needsReview = true)
        } else {
            SafeLabel(value = cleaned, needsReview = false)
        }
    }

    private fun cleanLabel(raw: String): String = raw.trim().trimEnd('.', ',', ';', ':').trim()

    /**
     * The bank's own reference. `MPESA Ref:…` must never be read as a bank reference, so any
     * match immediately preceded by `MPESA` is skipped rather than being mistaken for it.
     */
    private fun findBankReference(text: String): String? = BANK_REFERENCE.findAll(text)
        .firstOrNull { match ->
            !text.substring(0, match.range.first).trimEnd().endsWith("MPESA", ignoreCase = true)
        }
        ?.groupValues
        ?.get(1)

    companion object {
        val MPESA_ZONE: ZoneId = ZoneId.of("Africa/Nairobi")

        const val MASKED_RECIPIENT = "M-Pesa recipient"

        /** `Ksh. 50.0`, `KES 1,234.00` and the bare `50` of the M-Pesa-transfer template. */
        private const val AMOUNT = """[0-9][0-9,]*(?:\.[0-9]{1,2})?"""

        private val CONFIRMATION = Regex(
            """you\s+have\s+sent\s+Ksh\.?\s*($AMOUNT)\s+to\s+(.+?)\s+on\s+""" +
                """(\d{1,2}/\d{1,2}/\d{4})\s+at\s+(\d{1,2}:\d{2}(?::\d{2})?)""",
            RegexOption.IGNORE_CASE,
        )

        private val OUTGOING_MPESA = Regex(
            """MPESA\s+transfer\s+of\s+(?:KES|Ksh)\.?\s*($AMOUNT)\s+to\s+(.+?)\s+at\s+""" +
                """(\d{1,2}-\d{1,2}-\d{4})\s+(\d{1,2}:\d{2}\s*(?:AM|PM))\s+was\s+successful""",
            RegexOption.IGNORE_CASE,
        )

        private val BILL_PAYMENT = Regex(
            """Ksh\.?\s*($AMOUNT)\s+paid\s+to\s+(.+?)\s+on\s+""" +
                """(\d{1,2}/\d{1,2}/\d{4})\s+at\s+(\d{1,2}:\d{2}(?::\d{2})?)""",
            RegexOption.IGNORE_CASE,
        )

        private val CARD_PAYMENT = Regex(
            """Card\s+PAYMENT\s+transaction\s+dated\s+(\d{1,2}-[A-Z]{3}-\d{4})\s+""" +
                """(\d{1,2}:\d{2}:\d{2})\s+of\s+((?-i:[A-Z]{3}))\s*($AMOUNT)\s+(.+?)\s+""" +
                """Was\s+Successful\b""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

        /** `Purchase of … was unsuccessful` and `your transaction of … was declined`. */
        private val FAILED_PAYMENT = Regex(
            """\b(?:purchase|transaction)\b.{0,300}?\bwas\s+""" +
                """(?:unsuccessful|not\s+successful|declined)\b""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

        private val CARD_EVENT = Regex(
            """\b(?:(?:purchase|transaction)\s+of|card\s+\w+\s+transaction\b.{0,60}?\bof)\s+""" +
                """(?-i:[A-Z]{3})\s*\d""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )

        private val ORDER_NUMBER = Regex("""#\S*\d\S*""")

        /** M-Pesa and Ziidi codes are ten alphanumeric characters. */
        private val MPESA_REFERENCE = Regex(
            """MPESA\s*Ref\.?\s*:?\s*([A-Za-z0-9]{10})\b""",
            RegexOption.IGNORE_CASE,
        )

        /** Bank references are their own format and are never put through the ten-character rule. */
        private val BANK_REFERENCE = Regex("""Ref\s*:\s*([A-Za-z0-9]{6,24})\s*:?""", RegexOption.IGNORE_CASE)

        private val PHONE_LIKE = Regex("""\+?254[\d*]{6,}|\b0\d[\d*]{7,}""")
        private val DIGIT_RUN = Regex("""\d{5,}""")

        // No trailing word boundary: banks write `Ksh.50` and `Ksh50.00` just as M-Pesa does.
        private val HAS_MONEY = Regex("""(?:Ksh|KES)""", RegexOption.IGNORE_CASE)

        private val TRANSACTION_VERB = Regex(
            """\b(?:sent|paid|pay|payment|received|credited|debited|transfer|withdrew|withdrawn)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val ACCOUNT_WORDING = Regex("""\b(?:account|balance)\b""", RegexOption.IGNORE_CASE)

        private val EXPENSE_WORDING = Regex(
            """\b(?:paid|sent|payment|debited|withdrew|withdrawn)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val INCOME_WORDING = Regex("""\b(?:received|credited)\b""", RegexOption.IGNORE_CASE)

        private val MENTIONS_BALANCE = Regex("""\b(?:balance|limit)\b""", RegexOption.IGNORE_CASE)

        private val OTP_WORDING = Regex(
            """\b(?:OTP|one[\s-]?time[\s-]?(?:pin|password|passcode)|verification code|PIN)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val SERVICE_ANNOUNCEMENT = Regex(
            """\b(?:scheduled maintenance|terms and conditions|service disruption|do not share """ +
                """your pin|never share your pin)\b""",
            RegexOption.IGNORE_CASE,
        )

        private val PROMOTIONAL = Regex(
            """\b(?:win|winner|winning|congratulations|promo|promotion|promotional|offer|offers|""" +
                """voucher|discount|download|subscribe|unsubscribe|bundle|bundles)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}

/**
 * Normalized merchant identity, stored next to the display name so recurrence detection compares
 * exact identities instead of display text that a bank may punctuate differently.
 */
object MerchantIdentity {
    fun normalize(name: String): String = name.trim()
        .uppercase(Locale.ROOT)
        .replace(Regex("""[^\p{L}\p{N}&]+"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
}
