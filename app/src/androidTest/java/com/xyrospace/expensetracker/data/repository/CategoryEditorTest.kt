package com.xyrospace.expensetracker.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xyrospace.expensetracker.data.export.TransactionExporter
import com.xyrospace.expensetracker.data.local.CategorySeedCallback
import com.xyrospace.expensetracker.data.local.DefaultCategories
import com.xyrospace.expensetracker.data.local.ExpenseTrackerDatabase
import com.xyrospace.expensetracker.data.local.RoomTransactionRunner
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionStatus
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.ui.home.epochMillisRange
import com.xyrospace.expensetracker.ui.reports.buildReport
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Category changes, reports and the export against a real database. */
@RunWith(AndroidJUnit4::class)
class CategoryEditorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: ExpenseTrackerDatabase
    private lateinit var editor: CategoryEditor
    private lateinit var rules: RecipientRuleRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, ExpenseTrackerDatabase::class.java)
            .addCallback(CategorySeedCallback())
            .build()
        editor = CategoryEditor(
            database.categoryDao(),
            database.categoryUsageDao(),
            RoomTransactionRunner(database),
        )
        rules = RecipientRuleRepository(database.recipientRuleDao())
    }

    @After
    fun tearDown() = database.close()

    private suspend fun add(
        category: String,
        type: TransactionType = TransactionType.EXPENSE,
        change: (TransactionEntity) -> TransactionEntity = { it },
    ): Long = database.transactionDao().insert(
        change(
            TransactionEntity(
                amount = 1_000L,
                type = type,
                category = category,
                date = 1_000L,
                source = TransactionSource.MANUAL,
                createdTimestamp = 1_000L,
            ),
        ),
    )

    private suspend fun categoryOf(id: Long) = database.transactionDao().getById(id)!!.category

    private suspend fun idOf(name: String) = database.categoryDao().getByName(name)!!.id

    private suspend fun ruleCategories() =
        database.recipientRuleDao().getAll().associate { it.recipientName to it.category }

    @Test
    fun renamingFollowsEveryTransactionAndRule() = runBlocking {
        val id = add("Rent")
        rules.save(null, "Landlord", "Rent")

        assertEquals(CategoryResult.DONE, editor.save(idOf("Rent"), "  House   rent ", "home", "#112233"))
        assertEquals("House rent", categoryOf(id))
        assertEquals(mapOf("Landlord" to "House rent"), ruleCategories())

        // A change of case only is not followed by the foreign key itself.
        assertEquals(CategoryResult.DONE, editor.save(idOf("House rent"), "HOUSE RENT", "home", "#112233"))
        assertEquals("HOUSE RENT", categoryOf(id))
        assertEquals(mapOf("Landlord" to "HOUSE RENT"), ruleCategories())
    }

    @Test
    fun namesStayUniqueAndAutomaticCategoriesKeepTheirs() = runBlocking {
        assertEquals(CategoryResult.DUPLICATE, editor.save(null, "food", "star", "#112233"))
        assertEquals(CategoryResult.DUPLICATE, editor.save(idOf("Rent"), "Food", "star", "#112233"))
        assertEquals(CategoryResult.INVALID_NAME, editor.save(null, "  ", "star", "#112233"))
        assertEquals(CategoryResult.INVALID_NAME, editor.save(null, "x".repeat(41), "star", "#112233"))
        assertEquals(CategoryResult.NOT_ALLOWED, editor.save(idOf("Food"), "Groceries", "star", "#112233"))
        assertEquals(CategoryResult.NOT_ALLOWED, editor.delete(idOf("Food"), "Other"))

        assertEquals(CategoryResult.DONE, editor.save(idOf("Food"), "Food", "star", "#112233"))
        assertEquals("star", database.categoryDao().getByName("Food")!!.icon)
        assertEquals(CategoryResult.DONE, editor.save(null, "Pets", "pets", "#112233"))
        assertEquals(DefaultCategories.all.size + 1, database.categoryDao().getAll().size)
    }

    @Test
    fun removingMovesEverythingToTheChosenCategory() = runBlocking {
        val id = add("Education")
        rules.save(null, "School", "Education")
        assertEquals(CategoryResult.NOT_ALLOWED, editor.delete(idOf("Education"), "Education"))
        assertEquals(CategoryResult.NOT_ALLOWED, editor.delete(idOf("Education"), "Self transfer"))
        assertEquals(CategoryResult.NOT_ALLOWED, editor.delete(idOf("Education"), "Missing"))

        assertEquals(CategoryResult.DONE, editor.delete(idOf("Education"), "Other"))
        assertNull(database.categoryDao().getByName("Education"))
        assertEquals("Other", categoryOf(id))
        assertEquals(mapOf("School" to "Other"), ruleCategories())
    }

    @Test
    fun removingWithoutAReplacementKeepsTransfersAndOwnAccountsMeaningful() = runBlocking {
        val spent = add("Other")
        val moved = add("Other", TransactionType.TRANSFER)
        rules.save(null, "Shop", "Other")
        rules.save(null, "My savings", "Other", isOwnAccount = true)

        assertEquals(CategoryResult.DONE, editor.delete(idOf("Other"), "Uncategorized"))
        assertEquals("Uncategorized", categoryOf(spent))
        assertEquals("Self transfer", categoryOf(moved))
        assertEquals(mapOf("My savings" to "Self transfer"), ruleCategories())
    }

    @Test
    fun reportsAgreeWithTheDashboard() = runBlocking {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.of(2026, 3, 31)
        val at = today.atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        add("Food") { it.copy(date = at, feeAmountCents = 30L) }
        add("Self transfer", TransactionType.TRANSFER) { it.copy(date = at, feeAmountCents = 7L) }
        add("Other", TransactionType.INCOME) { it.copy(date = at, feeAmountCents = 2L) }
        add("Food") { it.copy(date = at, status = TransactionStatus.REVERSED, reversedAt = at, feeAmountCents = 9L) }
        add("Food") { it.copy(date = at, currency = "USD") }
        val range = YearMonth.from(today).epochMillisRange(zone)

        val dashboard = database.transactionDao()
            .observeMonthlyAmountsByTypeAndCategory(range.startInclusive, range.endExclusive).first()
            .filter { it.currency == "KES" }
        val report = buildReport(
            database.reportDao().observeRows(range.startInclusive, range.endExclusive).first(),
            database.categoryDao().getAll(), "KES", 3, null, today, zone,
        )

        assertEquals(dashboard.filter { it.type == "income" }.sumOf { it.amount }, report.selected.incomeMinor)
        assertEquals(dashboard.filter { it.type == "expense" }.sumOf { it.amount }, report.selected.expensesMinor)
        assertEquals(1_039L, report.selected.expensesMinor)
        assertEquals(
            dashboard.filter { it.type == "expense" }.associate { it.category to it.amount },
            report.categories.associate { it.category.name to it.currentMinor },
        )
    }

    @Test
    fun exportingReplacesTheChosenFileWithEveryTransaction() = runBlocking {
        add("Food")
        add("Rent")
        val file = File.createTempFile("export", ".csv", context.cacheDir)
        try {
            file.writeText("old ".repeat(1_000))
            val exporter = TransactionExporter(context, TransactionRepository(database.transactionDao()))
            assertEquals(2, exporter.exportTo(Uri.fromFile(file)))
            assertEquals(3, file.readLines().size)
            assertEquals(false, file.readText().contains("old"))
        } finally {
            file.delete()
        }
    }
}
