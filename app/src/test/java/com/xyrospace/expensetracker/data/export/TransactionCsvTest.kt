package com.xyrospace.expensetracker.data.export

import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionCsvTest {
    private val transaction = TransactionEntity(
        amount = 123_405L,
        type = TransactionType.EXPENSE,
        category = "Food",
        recipient = "EXAMPLE SHOP",
        date = 0L,
        source = TransactionSource.MPESA,
        transactionCode = "ABC1234567",
        createdTimestamp = 0L,
        feeAmountCents = 7L,
        messageType = MessageTypes.MERCHANT_PAYMENT,
    )

    private fun lines(vararg transactions: TransactionEntity): List<String> {
        val text = StringBuilder().also {
            TransactionCsv.write(transactions.toList(), it, ZoneId.of("Africa/Nairobi"))
        }.toString()
        assertTrue(text.startsWith("\uFEFFDate,Time,Type,Amount,Fee,Currency,"))
        assertTrue(text.endsWith("\r\n"))
        return text.removeSuffix("\r\n").split("\r\n").drop(1)
    }

    @Test
    fun writesExactAmountsAndLocalTime() {
        assertEquals(
            listOf("1970-01-01,03:00:00,expense,1234.05,0.07,KES,Food,EXAMPLE SHOP,,mpesa,ABC1234567,active,no"),
            lines(transaction),
        )
        assertEquals(emptyList<String>(), lines())
    }

    @Test
    fun quotesTextThatWouldBreakARow() {
        val line = lines(transaction.copy(recipient = "A \"B\", C", description = "one\ntwo")).single()
        assertTrue(line, line.contains(",\"A \"\"B\"\", C\",\"one\ntwo\",mpesa"))
    }

    @Test
    fun textThatASpreadsheetWouldRunStaysText() {
        listOf("=1+1", "+254", "-1", "@cmd").forEach {
            val line = lines(transaction.copy(recipient = it)).single()
            assertTrue(line, line.contains(",'$it,"))
        }
    }
}
