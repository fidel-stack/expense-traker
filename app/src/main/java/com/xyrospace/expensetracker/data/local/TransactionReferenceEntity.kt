package com.xyrospace.expensetracker.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.xyrospace.expensetracker.data.model.TransactionEntity
import java.util.Locale

/**
 * A provider reference that supports an existing transaction.
 *
 * One economic event can be reported by several systems: an M-Pesa code, a bank reference and a
 * Ziidi confirmation can all describe the same KES 50 movement. The transaction itself keeps its
 * numeric primary key, its own `transaction_code` and its primary source; the additional provider
 * references live here as supporting evidence so nothing is duplicated into a second row.
 *
 * `(reference_type, normalized_value)` is unique: the same provider reference can only ever point
 * at one transaction, which is what makes a repeated or concurrent notification idempotent.
 */
@Entity(
    tableName = "transaction_references",
    foreignKeys = [
        ForeignKey(
            entity = TransactionEntity::class,
            parentColumns = ["id"],
            childColumns = ["transaction_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["transaction_id"]),
        Index(value = ["reference_type", "normalized_value"], unique = true),
    ],
)
data class TransactionReferenceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "transaction_id") val transactionId: Long,
    /** [ReferenceTypes] value: which provider issued this reference. */
    @ColumnInfo(name = "reference_type") val referenceType: String,
    /** The reference exactly as the provider printed it. */
    @ColumnInfo(name = "reference_value") val referenceValue: String,
    /** Case-folded, punctuation-free form used for matching. */
    @ColumnInfo(name = "normalized_value") val normalizedValue: String,
    /** What the reference evidences, for example [ReferenceEventTypes.BANK_TRANSFER_CONFIRMATION]. */
    @ColumnInfo(name = "event_type") val eventType: String,
    @ColumnInfo(name = "created_timestamp") val createdTimestamp: Long,
) {
    init {
        require(transactionId > 0) { "A reference must belong to a stored transaction." }
        require(referenceType in ReferenceTypes.all) { "Unknown reference type: $referenceType" }
        require(referenceValue.isNotBlank()) { "A reference value cannot be blank." }
        require(normalizedValue.isNotBlank()) { "A normalized reference cannot be blank." }
    }
}

object ReferenceTypes {
    const val MPESA = "mpesa"
    const val BANK = "bank"
    const val ZIIDI = "ziidi"

    val all: Set<String> = setOf(MPESA, BANK, ZIIDI)
}

/** What a stored reference proves, so a reference is never interpreted as a bare string. */
object ReferenceEventTypes {
    const val BANK_TRANSFER_CONFIRMATION = "bank_transfer_confirmation"
    const val BANK_OUTGOING_MPESA_PAYMENT = "bank_outgoing_mpesa_payment"
    const val BANK_BILL_PAYMENT = "bank_bill_payment"
    const val ZIIDI_CONFIRMATION = "ziidi_confirmation"
}

/**
 * Provider references differ in shape: M-Pesa and Ziidi codes are ten alphanumeric characters,
 * bank references are often longer or punctuated. Normalization therefore only folds case and
 * strips separators, and never imposes M-Pesa's ten-character rule on a bank reference.
 */
fun formatReference(value: String): String =
    value.trim().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }
