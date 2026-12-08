package com.xyrospace.expensetracker.parser.mpesa

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionType

/** Everything the parser can conclude about one M-Pesa notification. */
sealed interface MpesaParseResult {
    /** A supported format matched and can be booked as a financial record. */
    data class Transaction(val draft: MpesaTransactionDraft) : MpesaParseResult

    /** A reversal notice referring to an earlier transaction by code. */
    data class Reversal(
        val referencedCode: String,
        /** Quoted by the notice. Never booked as an expense of its own. */
        val amountCents: Long?,
        val timestampMillis: Long,
        /** The reversal notice's own code when it carries one; null for the common template. */
        val reversalCode: String? = null,
    ) : MpesaParseResult

    /**
     * Looked financial but could not be classified. [type] and [amountCents] are null whenever the
     * notice does not state them unambiguously, and callers must never guess them.
     */
    data class UnrecognizedFinancial(
        val transactionCode: String?,
        val amountCents: Long?,
        val type: TransactionType?,
        val timestampMillis: Long,
    ) : MpesaParseResult

    /** Advertising, balances, limits and general service notices. */
    data object NonFinancial : MpesaParseResult

    /** Structurally unusable, for example a confirmation header with no message body. */
    data class Invalid(val reason: InvalidReason) : MpesaParseResult
}

enum class InvalidReason {
    EMPTY_BODY,
    UNREADABLE_CODE,
}

/**
 * A parsed transaction before categorisation and persistence.
 *
 * [transactionCode] is always present: the parser refuses to invent an identity, so any notice
 * without a real ten-character code is reported as [MpesaParseResult.UnrecognizedFinancial]
 * instead. Categorisation is deliberately absent here — recipient rules belong to the data layer.
 */
data class MpesaTransactionDraft(
    val messageType: String,
    val type: TransactionType,
    val amountCents: Long,
    val feeCents: Long,
    val recipient: String?,
    val transactionCode: String,
    val timestampMillis: Long,
    val needsReview: Boolean = false,
    /** The notice came from a bank rather than a person, which makes it an account transfer. */
    val bankOriginated: Boolean = false,
) {
    init {
        require(messageType in MessageTypes.all) { "Unknown M-Pesa message type: $messageType" }
        require(amountCents >= 0) { "Amounts must be non-negative minor units." }
        require(feeCents >= 0) { "Fees must be non-negative minor units." }
        require(transactionCode.length == CODE_LENGTH) {
            "A M-Pesa transaction code must be exactly $CODE_LENGTH characters."
        }
    }

    companion object {
        const val CODE_LENGTH = 10
    }
}
