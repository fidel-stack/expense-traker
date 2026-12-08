package com.xyrospace.expensetracker.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A reversal notice whose original transaction has not been seen yet.
 *
 * Live SMS delivery is out of order, so a reversal can arrive before the payment it refers to.
 * Keeping the reference here makes reconciliation durable across restarts instead of assuming the
 * original always arrives first. Rows are removed once they have been applied.
 *
 * Only the referenced code, the amount quoted by the notice and its receipt time are stored: no
 * message body, no sender text, no balances.
 */
@Entity(
    tableName = "pending_reversals",
    indices = [Index(value = ["referenced_code"], unique = true)],
)
data class PendingReversalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "referenced_code") val referencedCode: String,
    /** Amount quoted by the reversal notice. Never booked as an expense on its own. */
    @ColumnInfo(name = "amount_cents") val amountCents: Long? = null,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    @ColumnInfo(name = "created_timestamp") val createdTimestamp: Long,
) {
    init {
        require(referencedCode.isNotBlank()) { "A pending reversal must reference a code." }
        require(amountCents == null || amountCents >= 0) {
            "Reversal amounts must be non-negative minor units."
        }
    }
}
