package com.xyrospace.expensetracker.data.local

import androidx.room.withTransaction

/**
 * Runs a unit of work atomically.
 *
 * Every ingestion of one SMS is a single unit: the transaction row, its provider references and
 * the resolution of any pending confirmation must all land together, or none of them should. The
 * indirection keeps the processor free of a direct database dependency.
 */
interface TransactionRunner {
    suspend fun <T> run(block: suspend () -> T): T
}

/** Room-backed runner used in the app. */
class RoomTransactionRunner(private val database: ExpenseTrackerDatabase) : TransactionRunner {
    override suspend fun <T> run(block: suspend () -> T): T = database.withTransaction { block() }
}
