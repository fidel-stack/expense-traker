package com.xyrospace.expensetracker.parser.bank

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionType

/** Everything the bank parser can conclude about one notification. */
sealed interface BankParseResult {
    /** A supported outgoing payment: a real new financial record. */
    data class Transaction(val draft: BankTransactionDraft) : BankParseResult

    /**
     * The bank confirming a movement that M-Pesa reports itself.
     *
     * This is evidence, not a second financial movement: the caller attaches it to the existing
     * M-Pesa transaction, or holds it until that transaction arrives.
     */
    data class MpesaTransferConfirmation(
        /** The ten-character M-Pesa code this confirmation refers to. */
        val mpesaReference: String,
        val amountCents: Long,
        val timestampMillis: Long,
        /** The bank's own reference, when the message carried one. Never the M-Pesa code. */
        val bankReference: String? = null,
    ) : BankParseResult

    /**
     * Clearly financial but not a supported template. Nothing is fabricated: [amountCents] and
     * [type] stay null when the notice does not state them unambiguously.
     */
    data class UnrecognizedFinancial(
        val amountCents: Long?,
        val type: TransactionType?,
        val timestampMillis: Long,
    ) : BankParseResult

    /** Marketing, OTPs, balances, limits and service notices. */
    data object NonFinancial : BankParseResult
}

/**
 * A parsed bank transaction before categorisation and persistence.
 *
 * [transactionCode] is the M-Pesa reference when the message carries one; a bank message with only
 * its own reference leaves it null, because inventing a code would create a false identity. Bank
 * and M-Pesa references are kept in separate fields so neither is forced through the other's
 * format.
 */
data class BankTransactionDraft(
    val messageType: String,
    val type: TransactionType,
    val amountCents: Long,
    val recipient: String?,
    val merchantKey: String,
    val transactionCode: String?,
    val timestampMillis: Long,
    val needsReview: Boolean,
    val bankReference: String? = null,
    val mpesaReference: String? = null,
    val feeCents: Long = 0L,
    val currency: String = "KES",
) {
    init {
        require(messageType in MessageTypes.all) { "Unknown bank message type: $messageType" }
        require(amountCents >= 0) { "Amounts must be non-negative minor units." }
        require(feeCents >= 0) { "Fees must be non-negative minor units." }
        require(transactionCode == null || transactionCode.length == 10) {
            "An M-Pesa reference must be exactly 10 characters."
        }
    }
}
