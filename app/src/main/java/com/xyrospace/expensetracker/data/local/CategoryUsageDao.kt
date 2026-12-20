package com.xyrospace.expensetracker.data.local

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class CategoryUsage(val category: String, val transactions: Int)

/** Moves everything filed under one category, so the category itself can be renamed or removed. */
@Dao
interface CategoryUsageDao {
    @Query("SELECT category, COUNT(*) AS transactions FROM transactions GROUP BY category COLLATE NOCASE")
    fun observeUsage(): Flow<List<CategoryUsage>>

    /** A transfer left without a category becomes a `Self transfer`, like any other transfer. */
    @Query(
        """UPDATE transactions
           SET category = CASE WHEN :to = 'Uncategorized' AND type = 'transfer'
               THEN 'Self transfer' ELSE :to END
           WHERE category = :from COLLATE NOCASE""",
    )
    suspend fun moveTransactions(from: String, to: String): Int

    @Query(
        """UPDATE recipient_rules
           SET category = CASE WHEN :to = 'Uncategorized' THEN 'Self transfer' ELSE :to END
           WHERE category = :from COLLATE NOCASE""",
    )
    suspend fun moveRules(from: String, to: String): Int

    /** A rule without a category decides nothing, unless it marks one of the user's own accounts. */
    @Query("DELETE FROM recipient_rules WHERE category = :category COLLATE NOCASE AND is_own_account = 0")
    suspend fun deleteSpendingRules(category: String): Int
}
