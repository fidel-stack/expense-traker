package com.xyrospace.expensetracker.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A cross-source confirmation whose primary notification has not arrived yet.
 *
 * SMS delivery is not ordered: a bank can confirm an M-Pesa-to-bank transfer before M-Pesa itself
 * reports it. Creating a second financial record for the confirmation would double-count the
 * movement, so the safely extracted metadata is held here until the primary notice arrives and is
 * then attached to that transaction. Rows are deleted once applied.
 *
 * Only extracted fields are stored: no message body, no sender text, no balances, no account
 * numbers and no phone numbers.
 */
@Entity(
    tableName = "pending_references",
    indices = [Index(value = ["reference_type", "normalized_value"], unique = true)],
)
data class PendingReferenceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Provider that issued the awaiting-for reference, normally [ReferenceTypes.MPESA]. */
    @ColumnInfo(name = "reference_type") val referenceType: String,
    @ColumnInfo(name = "reference_value") val referenceValue: String,
    @ColumnInfo(name = "normalized_value") val normalizedValue: String,
    /** Provider that sent the confirmation, for example [ReferenceTypes.BANK]. */
    @ColumnInfo(name = "counterpart_type") val counterpartType: String,
    /** The confirming provider's own reference, when the message carried one. */
    @ColumnInfo(name = "counterpart_value") val counterpartValue: String? = null,
    @ColumnInfo(name = "event_type") val eventType: String,
    /** Amount the confirmation states, used to detect a conflict when the primary arrives. */
    @ColumnInfo(name = "amount_cents") val amountCents: Long? = null,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "created_timestamp") val createdTimestamp: Long,
) {
    init {
        require(referenceType in ReferenceTypes.all) { "Unknown reference type: $referenceType" }
        require(counterpartType in ReferenceTypes.all) { "Unknown counterpart type: $counterpartType" }
        require(referenceValue.isNotBlank()) { "A pending reference needs a value." }
        require(amountCents == null || amountCents >= 0) {
            "Pending amounts must be non-negative minor units."
        }
    }
}
