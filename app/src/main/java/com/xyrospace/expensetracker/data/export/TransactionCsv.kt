package com.xyrospace.expensetracker.data.export

import com.xyrospace.expensetracker.data.model.TransactionEntity
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Writes transactions as RFC 4180 CSV, one row each, for spreadsheet apps. */
object TransactionCsv {
    private val columns = listOf(
        "Date", "Time", "Type", "Amount", "Fee", "Currency", "Category", "Recipient", "Note",
        "Source", "Transaction code", "Status", "Needs review",
    )
    private val dateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

    fun write(
        transactions: List<TransactionEntity>,
        output: Appendable,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ) {
        // Without this mark Excel reads the file with the wrong alphabet.
        output.append('\uFEFF')
        output.appendRow(columns)
        transactions.forEach { transaction ->
            val time = Instant.ofEpochMilli(transaction.date).atZone(zoneId)
            output.appendRow(
                listOf(
                    time.format(dateFormat),
                    time.format(timeFormat),
                    transaction.type.storageValue,
                    decimal(transaction.amount),
                    decimal(transaction.feeAmountCents),
                    transaction.currency,
                    text(transaction.category),
                    text(transaction.recipient.orEmpty()),
                    text(transaction.description),
                    transaction.source.storageValue,
                    text(transaction.transactionCode.orEmpty()),
                    transaction.status.storageValue,
                    if (transaction.needsReview) "yes" else "no",
                ),
            )
        }
    }

    private fun decimal(minorUnits: Long): String = BigDecimal.valueOf(minorUnits, 2).toPlainString()

    /**
     * Names come from messages other people can influence. A spreadsheet runs a cell that starts
     * with one of these characters as a formula, so such text is marked as plain text.
     */
    private fun text(value: String): String =
        if (value.firstOrNull() in FORMULA_STARTS) "'$value" else value

    private fun Appendable.appendRow(values: List<String>) {
        values.forEachIndexed { index, value ->
            if (index > 0) append(',')
            if (value.any { it in NEEDS_QUOTES }) {
                append('"').append(value.replace("\"", "\"\"")).append('"')
            } else {
                append(value)
            }
        }
        append("\r\n")
    }

    private val FORMULA_STARTS = setOf('=', '+', '-', '@', '\t', '\r', '\n')
    private val NEEDS_QUOTES = setOf(',', '"', '\r', '\n')
}
