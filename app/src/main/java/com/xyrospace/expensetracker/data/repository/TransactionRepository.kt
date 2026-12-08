package com.xyrospace.expensetracker.data.repository

import com.xyrospace.expensetracker.data.local.CategoryExpenseRow
import com.xyrospace.expensetracker.data.local.MonthlyAmountRow
import com.xyrospace.expensetracker.data.local.TransactionDao
import com.xyrospace.expensetracker.data.model.TransactionEntity
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TransactionRepository @Inject constructor(
    private val transactionDao: TransactionDao,
) {
    fun observeAll(): Flow<List<TransactionEntity>> = transactionDao.observeAll()

    suspend fun getAll(): List<TransactionEntity> = transactionDao.getAll()

    suspend fun getById(id: Long): TransactionEntity? = transactionDao.getById(id)

    fun observeById(id: Long): Flow<TransactionEntity?> = transactionDao.observeById(id)

    fun observeFiltered(
        startInclusive: Long?,
        endExclusive: Long?,
        category: String?,
        type: String?,
        search: String?,
    ): Flow<List<TransactionEntity>> = transactionDao.observeFiltered(
        startInclusive = startInclusive,
        endExclusive = endExclusive,
        category = category,
        type = type,
        search = search,
    )

    suspend fun getByCode(code: String): TransactionEntity? = transactionDao.getByCode(code)

    suspend fun findByExternalIdentity(code: String, messageType: String): TransactionEntity? =
        transactionDao.findByExternalIdentity(code, messageType)

    suspend fun findAllByCode(code: String): List<TransactionEntity> = transactionDao.findAllByCode(code)

    suspend fun insert(transaction: TransactionEntity): Long = transactionDao.insert(transaction)

    suspend fun update(transaction: TransactionEntity): Int = transactionDao.update(transaction)

    /** Returns 1 only when the record was still active, which makes repeated reversals idempotent. */
    suspend fun markReversed(id: Long, reversedAt: Long, reversalReference: String?): Int =
        transactionDao.markReversed(id, reversedAt, reversalReference)

    suspend fun delete(id: Long): Int = transactionDao.deleteById(id)

    fun observeMonthlyAmountsByTypeAndCategory(
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<List<MonthlyAmountRow>> =
        transactionDao.observeMonthlyAmountsByTypeAndCategory(startInclusive, endExclusive)

    fun observeRecentTransactions(startInclusive: Long, endExclusive: Long): Flow<List<TransactionEntity>> =
        transactionDao.observeRecentTransactions(startInclusive, endExclusive)

    fun observeMonthlyUncategorizedReviewCount(startInclusive: Long, endExclusive: Long): Flow<Int> =
        transactionDao.observeMonthlyUncategorizedReviewCount(startInclusive, endExclusive)
}
