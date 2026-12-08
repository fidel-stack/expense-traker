package com.xyrospace.expensetracker.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingReversalDao {
    /**
     * Repeated delivery of the same reversal notice collapses onto one row because
     * `referenced_code` is unique, which makes duplicate notices idempotent.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(reversal: PendingReversalEntity): Long

    @Query("SELECT * FROM pending_reversals WHERE referenced_code = :code LIMIT 1")
    suspend fun findByCode(code: String): PendingReversalEntity?

    @Query("SELECT * FROM pending_reversals ORDER BY received_at ASC, id ASC")
    suspend fun getAll(): List<PendingReversalEntity>

    @Query("SELECT * FROM pending_reversals ORDER BY received_at ASC, id ASC")
    fun observeAll(): Flow<List<PendingReversalEntity>>

    @Query("DELETE FROM pending_reversals WHERE referenced_code = :code")
    suspend fun deleteByCode(code: String): Int

    @Query("SELECT COUNT(*) FROM pending_reversals")
    suspend fun count(): Int
}
