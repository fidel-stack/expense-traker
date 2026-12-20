package com.xyrospace.expensetracker.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.xyrospace.expensetracker.data.local.CategoryEntity

/** The currency totals are reported in until another is chosen. Nothing is ever converted. */
const val DEFAULT_CURRENCY = "KES"

/**
 * [messageType] is the canonical Stage 6 M-Pesa message identity. Manual records and legacy rows
 * use [MessageTypes.NONE], so the composite unique index on `(transaction_code, message_type)`
 * keeps manual codes unique while allowing one M-Pesa code to carry several distinct events
 * (for example `ABC1234567` + `person_send` and `ABC1234567` + `fuliza_fee`).
 */
@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["name"],
            childColumns = ["category"],
            onUpdate = ForeignKey.CASCADE,
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["date"]),
        Index(value = ["category"]),
        Index(value = ["transaction_code", "message_type"], unique = true),
        Index(value = ["legacy_id"], unique = true),
        Index(value = ["merchant_key"]),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val amount: Long,
    val type: TransactionType,
    val category: String,
    val recipient: String? = null,
    val date: Long,
    val source: TransactionSource,
    @ColumnInfo(name = "transaction_code") val transactionCode: String? = null,
    @ColumnInfo(name = "needs_review", defaultValue = "0") val needsReview: Boolean = false,
    val description: String = "",
    @ColumnInfo(name = "created_timestamp") val createdTimestamp: Long,
    @ColumnInfo(name = "legacy_id") val legacyId: String? = null,
    /** Separately charged transaction fee in integer cents. Never folded into [amount]. */
    @ColumnInfo(name = "fee_amount_cents", defaultValue = "0") val feeAmountCents: Long = 0L,
    /** Canonical M-Pesa message type, or [MessageTypes.NONE] for manual and legacy records. */
    @ColumnInfo(name = "message_type", defaultValue = "''") val messageType: String = MessageTypes.NONE,
    @ColumnInfo(name = "status", defaultValue = "'active'") val status: TransactionStatus = TransactionStatus.ACTIVE,
    /** When a reversal notice marked this record reversed; null while active. */
    @ColumnInfo(name = "reversed_at") val reversedAt: Long? = null,
    /** Transaction code carried by the reversal notice that reversed this record. */
    @ColumnInfo(name = "reversal_reference") val reversalReference: String? = null,
    /**
     * Currency the amount is denominated in, as an ISO 4217 code. Amounts are minor units of this
     * currency, so a recurring-payment comparison can refuse to compare two different currencies.
     */
    @ColumnInfo(name = "currency", defaultValue = "'KES'") val currency: String = "KES",
    /**
     * Normalized merchant identity, kept apart from the display [recipient] so recurrence detection
     * compares exact identities instead of fuzzy display text. Empty when not a merchant payment.
     */
    @ColumnInfo(name = "merchant_key", defaultValue = "''") val merchantKey: String = "",
) {
    init {
        require(amount >= 0) { "Transaction amounts must be non-negative minor units." }
        require(feeAmountCents >= 0) { "Transaction fees must be non-negative minor units." }
        require(category.isNotBlank()) { "A transaction must reference a category." }
        require(transactionCode == null || transactionCode.isNotBlank()) {
            "A transaction code must be null or non-blank."
        }
        require(messageType == MessageTypes.NONE || messageType in MessageTypes.all) {
            "Unknown M-Pesa message type: $messageType"
        }
        require(reversedAt == null || status == TransactionStatus.REVERSED) {
            "Only a reversed transaction can carry a reversal timestamp."
        }
        require(currency.length == 3) { "Currency must be an ISO 4217 code." }
    }

    val isReversed: Boolean get() = status == TransactionStatus.REVERSED

    /**
     * A fee charged before a reversal whose fate M-Pesa never stated. The amount is preserved on
     * the row, but its treatment is ambiguous: no notice says it was kept or refunded. It is
     * excluded from totals and flagged for review instead of being assumed either way.
     */
    val hasAmbiguousReversalFee: Boolean get() = isReversed && feeAmountCents > 0L

    /**
     * Expense contribution used by the dashboard: expense principal plus every separately charged
     * fee. Transfers and income never contribute principal here; their fees are still reported
     * against `Fees and charges`.
     *
     * A reversed record contributes nothing at all: its principal is void and its fee is
     * unconfirmed ([hasAmbiguousReversalFee]). The fee remains stored so the user can still see
     * what was charged and settle it, but the totals do not silently assume a charge or a refund.
     */
    fun expenseContributionCents(): Long =
        if (isReversed) {
            0L
        } else {
            (if (type == TransactionType.EXPENSE) amount else 0L) + feeAmountCents
        }
}

enum class TransactionType(val storageValue: String) {
    EXPENSE("expense"),
    INCOME("income"),
    TRANSFER("transfer"),
}

enum class TransactionSource(val storageValue: String) {
    MPESA("mpesa"),
    BANK("bank"),
    MANUAL("manual"),

    /** A Ziidi investment confirmation sent by the `ZIDII` sender. */
    ZIIDI("ziidi"),
}

/**
 * Financial lifecycle of a record. Review state stays in [TransactionEntity.needsReview] so a
 * record can be both active and awaiting user attention.
 */
enum class TransactionStatus(val storageValue: String) {
    ACTIVE("active"),
    REVERSED("reversed"),
}

/** Canonical external message identities. `""` means "not imported from an SMS". */
object MessageTypes {
    const val NONE = ""
    const val PERSON_SEND = "person_send"
    const val MERCHANT_PAYMENT = "merchant_payment"
    const val PAYBILL_PAYMENT = "paybill_payment"
    const val MONEY_RECEIVED = "money_received"
    const val AIRTIME = "airtime"
    const val WITHDRAWAL = "withdrawal"
    const val CASH_DEPOSIT = "cash_deposit"
    const val FULIZA_FEE = "fuliza_fee"
    const val FULIZA_REPAYMENT = "fuliza_repayment"
    const val REVERSAL = "reversal"
    const val UNRECOGNIZED = "unrecognized"

    /** M-Pesa to one of the user's own bank accounts. */
    const val BANK_TRANSFER = "bank_transfer"

    /** Bank to another person's M-Pesa wallet. */
    const val BANK_MPESA_PAYMENT = "bank_mpesa_payment"

    /** Bank bill or merchant payment made through the bank. */
    const val BANK_BILL_PAYMENT = "bank_bill_payment"

    /** A successful debit or credit card payment reported by the bank. */
    const val CARD_PAYMENT = "card_payment"

    /**
     * A Ziidi investment. The M-Pesa `sent to ZIIDI` notice and the `ZIDII` confirmation describe
     * the same event, so they deliberately share one message type: the composite external identity
     * on `(transaction_code, message_type)` then makes the second notification a duplicate.
     */
    const val ZIIDI_INVESTMENT = "ziidi_investment"

    /** A Ziidi withdrawal reported by the `ZIDII` sender. */
    const val ZIIDI_WITHDRAWAL = "ziidi_withdrawal"

    /** Kinds that always get their own category, so a recipient rule never applies to them. */
    val withFixedCategory: Set<String> = setOf(
        AIRTIME,
        FULIZA_FEE,
        FULIZA_REPAYMENT,
        WITHDRAWAL,
        BANK_TRANSFER,
        ZIIDI_INVESTMENT,
        ZIIDI_WITHDRAWAL,
    )

    val all: Set<String> = setOf(
        PERSON_SEND,
        MERCHANT_PAYMENT,
        PAYBILL_PAYMENT,
        MONEY_RECEIVED,
        AIRTIME,
        WITHDRAWAL,
        CASH_DEPOSIT,
        FULIZA_FEE,
        FULIZA_REPAYMENT,
        REVERSAL,
        UNRECOGNIZED,
        BANK_TRANSFER,
        BANK_MPESA_PAYMENT,
        BANK_BILL_PAYMENT,
        CARD_PAYMENT,
        ZIIDI_INVESTMENT,
        ZIIDI_WITHDRAWAL,
    )
}
