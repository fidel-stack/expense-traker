package com.xyrospace.expensetracker.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionReferenceDao {
    /**
     * `IGNORE` on the unique `(reference_type, normalized_value)` index makes a repeated
     * confirmation idempotent instead of adding a second reference to the same transaction.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(reference: TransactionReferenceEntity): Long

    @Query(
        """SELECT * FROM transaction_references
           WHERE reference_type = :type AND normalized_value = :normalizedValue
           LIMIT 1""",
    )
    suspend fun find(type: String, normalizedValue: String): TransactionReferenceEntity?

    /** Provider-reference lookup used by cross-source matching before a row is created. */
    @Query(
        """SELECT transaction_id FROM transaction_references
           WHERE reference_type = :type AND normalized_value = :normalizedValue
           LIMIT 1""",
    )
    suspend fun findTransactionId(type: String, normalizedValue: String): Long?

    @Query("SELECT * FROM transaction_references WHERE transaction_id = :transactionId ORDER BY id ASC")
    suspend fun getForTransaction(transactionId: Long): List<TransactionReferenceEntity>

    @Query("SELECT * FROM transaction_references WHERE transaction_id = :transactionId ORDER BY id ASC")
    fun observeForTransaction(transactionId: Long): Flow<List<TransactionReferenceEntity>>

    @Query("SELECT COUNT(*) FROM transaction_references")
    suspend fun count(): Int
}

@Dao
interface PendingReferenceDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(reference: PendingReferenceEntity): Long

    @Query(
        """SELECT * FROM pending_references
           WHERE reference_type = :type AND normalized_value = :normalizedValue
           LIMIT 1""",
    )
    suspend fun find(type: String, normalizedValue: String): PendingReferenceEntity?

    @Query(
        """DELETE FROM pending_references
           WHERE reference_type = :type AND normalized_value = :normalizedValue""",
    )
    suspend fun delete(type: String, normalizedValue: String): Int

    @Query("SELECT * FROM pending_references ORDER BY occurred_at ASC, id ASC")
    suspend fun getAll(): List<PendingReferenceEntity>

    @Query("SELECT COUNT(*) FROM pending_references")
    suspend fun count(): Int
}
