package com.xyrospace.expensetracker.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.xyrospace.expensetracker.data.model.TransactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity): Long

    @Update(onConflict = OnConflictStrategy.ABORT)
    suspend fun update(transaction: TransactionEntity): Int

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteById(id: Long): Int

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    fun observeById(id: Long): Flow<TransactionEntity?>

    /**
     * Reactive search and filter query. All bounds are half-open (`>= start`, `< end`).
     * A null argument disables that predicate, so filters combine without string SQL building.
     * LIKE/INSTR matching is case-insensitive for ASCII text and uses parameter binding only.
     */
    @Query(
        """SELECT * FROM transactions
           WHERE (:startInclusive IS NULL OR date >= :startInclusive)
             AND (:endExclusive IS NULL OR date < :endExclusive)
             AND (:category IS NULL OR category = :category COLLATE NOCASE)
             AND (:type IS NULL OR type = :type)
             AND (:search IS NULL
                  OR INSTR(LOWER(IFNULL(recipient, '')), LOWER(:search)) > 0
                  OR INSTR(LOWER(description), LOWER(:search)) > 0
                  OR INSTR(LOWER(category), LOWER(:search)) > 0
                  OR INSTR(LOWER(IFNULL(transaction_code, '')), LOWER(:search)) > 0)
           ORDER BY date DESC, id DESC""",
    )
    fun observeFiltered(
        startInclusive: Long?,
        endExclusive: Long?,
        category: String?,
        type: String?,
        search: String?,
    ): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE transaction_code = :code LIMIT 1")
    suspend fun getByCode(code: String): TransactionEntity?

    /**
     * The composite external identity. One M-Pesa code can legitimately carry several events
     * (`person_send`, `fuliza_fee`, `fuliza_repayment`), so code alone is no longer unique.
     */
    @Query(
        """SELECT * FROM transactions
           WHERE transaction_code = :code AND message_type = :messageType
           LIMIT 1""",
    )
    suspend fun findByExternalIdentity(code: String, messageType: String): TransactionEntity?

    /**
     * A record that predates message types, migrated from schema v1/v2 and backfilled with an
     * empty `message_type`. Such a row owns its code outright, so an imported notice carrying the
     * same code but a specific message type must be treated as the same transaction.
     */
    @Query(
        """SELECT * FROM transactions
           WHERE transaction_code = :code AND message_type = ''
           LIMIT 1""",
    )
    suspend fun findLegacyByCode(code: String): TransactionEntity?

    /** Every record sharing a code, newest first. Used to resolve a reversal to its original. */
    @Query(
        """SELECT * FROM transactions
           WHERE transaction_code = :code
           ORDER BY date ASC, id ASC""",
    )
    suspend fun findAllByCode(code: String): List<TransactionEntity>

    /**
     * Reverses a record only while it is still active, so a repeated reversal notice cannot
     * overwrite the first one or change an already-reversed record.
     */
    @Query(
        """UPDATE transactions
           SET status = 'reversed', reversed_at = :reversedAt, reversal_reference = :reversalReference
           WHERE id = :id AND status = 'active'""",
    )
    suspend fun markReversed(id: Long, reversedAt: Long, reversalReference: String?): Int

    /**
     * Finds a payment whose notice carries no provider reference, so that a redelivered notice is
     * recognised. The amount is left out on purpose: a user's correction must not let the same
     * notice be booked twice.
     */
    @Query(
        """SELECT * FROM transactions
           WHERE message_type = :messageType AND merchant_key = :merchantKey
             AND currency = :currency AND date = :date
           LIMIT 1""",
    )
    suspend fun findByOccurrence(
        messageType: String,
        merchantKey: String,
        currency: String,
        date: Long,
    ): TransactionEntity?

    /**
     * Payments of one kind to the same normalized merchant, used by recurrence detection, so a
     * card payment is only ever compared with earlier card payments.
     * Only active expenses count: a reversed payment is not evidence of a subscription.
     */
    @Query(
        """SELECT * FROM transactions
           WHERE merchant_key = :merchantKey AND message_type = :messageType
             AND type = 'expense' AND status = 'active'
           ORDER BY date DESC""",
    )
    suspend fun getActiveExpenseHistoryByMerchant(
        merchantKey: String,
        messageType: String,
    ): List<TransactionEntity>

    @Query("SELECT * FROM transactions ORDER BY date DESC, id DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY date DESC, id DESC")
    suspend fun getAll(): List<TransactionEntity>

    /**
     * Monthly dashboard aggregation.
     *
     * Expense principal is reported against its own category while every separately charged fee
     * is reported against `Fees and charges`, so the category breakdown reconciles exactly with
     * the expense total without counting a fee twice. Transfers contribute no principal at all,
     * and reversed records contribute no principal. Income keeps its own principal.
     *
     * Fees are summed for active records only. A reversal notice never states whether the fee was
     * refunded, so a reversed record's fee is treated as unconfirmed: it stays stored on its row
     * and is surfaced for review, but it is counted as neither a charge nor a refund here.
     *
     * Every sum is per currency, because minor units of two currencies can never be added.
     */
    @Query(
        """SELECT 'expense' AS type, category, currency, SUM(amount) AS amount
           FROM transactions
           WHERE type = 'expense' AND status = 'active'
             AND date >= :startInclusive AND date < :endExclusive
           GROUP BY category, currency
           UNION ALL
           SELECT 'expense' AS type, 'Fees and charges' AS category, currency,
             SUM(fee_amount_cents) AS amount
           FROM transactions
           WHERE status = 'active' AND fee_amount_cents > 0
             AND date >= :startInclusive AND date < :endExclusive
           GROUP BY currency
           UNION ALL
           SELECT 'income' AS type, category, currency, SUM(amount) AS amount
           FROM transactions
           WHERE type = 'income' AND status = 'active'
             AND date >= :startInclusive AND date < :endExclusive
           GROUP BY category, currency""",
    )
    fun observeMonthlyAmountsByTypeAndCategory(
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<List<MonthlyAmountRow>>

    @Query(
        """SELECT * FROM transactions WHERE date >= :startInclusive AND date < :endExclusive
           ORDER BY date DESC, id DESC LIMIT 5""",
    )
    fun observeRecentTransactions(startInclusive: Long, endExclusive: Long): Flow<List<TransactionEntity>>

    @Query(
        """SELECT COUNT(*) FROM transactions
           WHERE type = 'expense' AND status = 'active'
             AND (needs_review = 1 OR category = 'Uncategorized')
             AND date >= :startInclusive AND date < :endExclusive""",
    )
    fun observeMonthlyUncategorizedReviewCount(startInclusive: Long, endExclusive: Long): Flow<Int>
}
