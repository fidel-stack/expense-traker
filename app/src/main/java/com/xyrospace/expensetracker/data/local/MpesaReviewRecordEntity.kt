package com.xyrospace.expensetracker.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A M-Pesa notification that looked financial but could not be classified with confidence.
 *
 * Storing it here instead of inventing a transaction keeps unknown-direction messages out of every
 * financial total while still letting the user resolve them later. Only safely extracted metadata
 * is persisted: never a message body, a balance, a limit or any other raw text.
 *
 * [identityKey] makes repeated delivery of the same notice idempotent. Messages that carried a
 * transaction code key on that code. Messages without one key on the receipt timestamp *and* the
 * extracted amount, because amount alone is not a safe identity: two legitimate transactions can
 * share a value, but the same broadcast cannot arrive twice with a different receipt time.
 */
@Entity(
    tableName = "mpesa_review_records",
    indices = [Index(value = ["identity_key"], unique = true)],
)
data class MpesaReviewRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "identity_key") val identityKey: String,
    @ColumnInfo(name = "transaction_code") val transactionCode: String? = null,
    /** Only present when exactly one unambiguous amount could be read. */
    @ColumnInfo(name = "amount_cents") val amountCents: Long? = null,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    /** Which provider the unresolved notice came from, so the UI can label it correctly. */
    @ColumnInfo(name = "source", defaultValue = "'mpesa'") val source: String = "mpesa",
    val reason: ReviewReason,
    val status: ReviewStatus = ReviewStatus.OPEN,
    @ColumnInfo(name = "resolved_transaction_id") val resolvedTransactionId: Long? = null,
    @ColumnInfo(name = "created_timestamp") val createdTimestamp: Long,
) {
    init {
        require(identityKey.isNotBlank()) { "A review record needs an identity key." }
        require(amountCents == null || amountCents >= 0) {
            "Review amounts must be non-negative minor units."
        }
        require(status != ReviewStatus.RESOLVED || resolvedTransactionId != null) {
            "A resolved review record must reference the transaction that resolved it."
        }
    }
}

enum class ReviewReason(val storageValue: String) {
    /** A M-Pesa notification that looked financial but whose direction or amount was unclear. */
    UNRECOGNIZED_FINANCIAL("unrecognized_financial"),

    /** A bank notification that looked financial but could not be classified safely. */
    BANK_UNRECOGNIZED_FINANCIAL("bank_unrecognized_financial"),

    /**
     * Two providers referenced the same movement but disagreed on the amount or the direction.
     * The existing transaction is left untouched and the disagreement is surfaced for the user.
     */
    REFERENCE_CONFLICT("reference_conflict"),
}

enum class ReviewStatus(val storageValue: String) {
    OPEN("open"),
    RESOLVED("resolved"),
}

object ReviewRecordIdentity {
    fun forCode(code: String): String = "code:${code.trim().uppercase(java.util.Locale.ROOT)}"

    fun withoutCode(receivedAt: Long, amountCents: Long?, reason: ReviewReason): String =
        "nocode:$receivedAt:${amountCents ?: -1}:${reason.storageValue}"
}
