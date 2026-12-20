package com.xyrospace.expensetracker.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Query
import com.xyrospace.expensetracker.data.model.TransactionType
import kotlinx.coroutines.flow.Flow

/** The parts of an active transaction a report adds up. */
data class ReportRow(
    val date: Long,
    val type: TransactionType,
    val category: String,
    val currency: String,
    val amount: Long,
    @ColumnInfo(name = "fee_amount_cents") val feeAmountCents: Long,
)

@Dao
interface ReportDao {
    /** Reversed records are left out, exactly as on the dashboard. */
    @Query(
        """SELECT date, type, category, currency, amount, fee_amount_cents FROM transactions
           WHERE status = 'active' AND date >= :startInclusive AND date < :endExclusive""",
    )
    fun observeRows(startInclusive: Long, endExclusive: Long): Flow<List<ReportRow>>
}
