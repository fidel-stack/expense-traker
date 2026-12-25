package com.xyrospace.expensetracker.parser.ziidi

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.parser.bank.BankTransactionDraft
import com.xyrospace.expensetracker.parser.mpesa.MpesaAmountParser
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Parser for confirmation messages sent by the `ZIIDI` sender.
 *
 * Both supported formats name a M-Pesa transaction code, which is what lets a Ziidi confirmation
 * and the M-Pesa `sent to ZIIDI` notice collapse onto one transaction instead of two. Investment
 * and withdrawal share the same shape but are distinguished by their own message types, so a
 * withdrawal can never be merged into an investment.
 *
 * Investments and withdrawals both move money between the user's own holdings: neither is income
 * and neither is an expense, and the Ziidi balance is never read.
 */
@Singleton
class ZiidiSmsParser @Inject constructor() {

    fun parse(body: String, receivedAtMillis: Long): ZiidiParseResult {
        val text = body.trim()
        if (text.isEmpty()) return ZiidiParseResult.NonFinancial

        parseConfirmation(text, INVESTED, MessageTypes.ZIIDI_INVESTMENT, receivedAtMillis)?.let { return it }
        parseConfirmation(text, WITHDRAWN, MessageTypes.ZIIDI_WITHDRAWAL, receivedAtMillis)?.let { return it }
        return ZiidiParseResult.NonFinancial
    }

    private fun parseConfirmation(
        text: String,
        actionPattern: Regex,
        messageType: String,
        receivedAtMillis: Long,
    ): ZiidiParseResult? {
        val action = actionPattern.find(text) ?: return null
        // The amount is anchored directly after the verb, so the trailing `Your ZIIDI balance is
        // Ksh. ***.63` can never be read as the invested or withdrawn amount.
        val amountText = AMOUNT.find(text, action.range.last + 1) ?: return null
        if (text.substring(action.range.last + 1, amountText.range.first).isNotBlank()) return null
        val amount = MpesaAmountParser.toCents(amountText.value) ?: return null
        val code = TRANSACTION_CODE.find(text, amountText.range.last + 1)
            ?.groupValues?.get(1)
            ?.uppercase(Locale.ROOT)
            ?: return null
        return ZiidiParseResult.Transaction(
            BankTransactionDraft(
                messageType = messageType,
                // Money moving between the user's own M-Pesa and Ziidi holdings.
                type = TransactionType.TRANSFER,
                amountCents = amount,
                recipient = ZIIDI_RECIPIENT,
                merchantKey = "",
                transactionCode = code,
                // The confirmation carries no timestamp of its own, so the SMS receipt time is the
                // only correct stamp.
                timestampMillis = receivedAtMillis,
                needsReview = false,
            ),
        )
    }

    companion object {
        const val ZIIDI_SENDER_ID = "ZIIDI"
        const val ZIIDI_RECIPIENT = "Ziidi"

        private val AMOUNT = Regex("""[0-9][0-9,]*(?:\.[0-9]{1,2})?""")

        private val INVESTED = Regex("""You\s+have\s+successfully\s+invested\s+Ksh\.?\s*""", RegexOption.IGNORE_CASE)
        private val WITHDRAWN = Regex("""You\s+have\s+successfully\s+withdrawn\s+Ksh\.?\s*""", RegexOption.IGNORE_CASE)

        private val TRANSACTION_CODE = Regex("""of\s+transaction\s+code\s+([A-Za-z0-9]{10})\b""", RegexOption.IGNORE_CASE)
    }
}

sealed interface ZiidiParseResult {
    data class Transaction(val draft: BankTransactionDraft) : ZiidiParseResult
    data object NonFinancial : ZiidiParseResult
}
