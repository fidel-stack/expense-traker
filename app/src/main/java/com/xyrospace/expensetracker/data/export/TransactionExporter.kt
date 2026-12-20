package com.xyrospace.expensetracker.data.export

import android.content.Context
import android.net.Uri
import com.xyrospace.expensetracker.data.repository.TransactionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class TransactionExporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transactionRepository: TransactionRepository,
) {
    /** Writes every transaction to the file the user chose and returns how many there were. */
    suspend fun exportTo(destination: Uri): Int = withContext(Dispatchers.IO) {
        val transactions = transactionRepository.getAll()
        // "wt" also empties a file that is being replaced.
        val stream = context.contentResolver.openOutputStream(destination, "wt")
            ?: throw IOException("The chosen file can't be opened.")
        stream.bufferedWriter().use { TransactionCsv.write(transactions, it) }
        transactions.size
    }
}
