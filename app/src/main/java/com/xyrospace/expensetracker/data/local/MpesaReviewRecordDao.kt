package com.xyrospace.expensetracker.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MpesaReviewRecordDao {
    /** Repeated delivery of the same notice collapses onto one row via `identity_key`. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(record: MpesaReviewRecordEntity): Long

    @Query("SELECT * FROM mpesa_review_records WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MpesaReviewRecordEntity?

    @Query(
        """SELECT * FROM mpesa_review_records
           WHERE status = 'open'
           ORDER BY received_at DESC, id DESC""",
    )
    fun observeOpen(): Flow<List<MpesaReviewRecordEntity>>

    @Query(
        """SELECT * FROM mpesa_review_records
           WHERE status = 'open'
           ORDER BY received_at DESC, id DESC""",
    )
    suspend fun getOpen(): List<MpesaReviewRecordEntity>

    @Query(
        """UPDATE mpesa_review_records
           SET status = 'resolved', resolved_transaction_id = :transactionId
           WHERE id = :id AND status = 'open'""",
    )
    suspend fun markResolved(id: Long, transactionId: Long): Int

    /**
     * Closes every open record for a code once a real transaction carrying that code exists, so
     * an ambiguous first delivery does not linger after the notice is understood.
     */
    @Query(
        """UPDATE mpesa_review_records
           SET status = 'resolved', resolved_transaction_id = :transactionId
           WHERE transaction_code = :code AND status = 'open'""",
    )
    suspend fun resolveByCode(code: String, transactionId: Long): Int

    @Query("SELECT COUNT(*) FROM mpesa_review_records WHERE status = 'open'")
    suspend fun countOpen(): Int
}
