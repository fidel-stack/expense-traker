package com.xyrospace.expensetracker.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Stage6DatabaseTest {

    private lateinit var context: Context
    private lateinit var database: ExpenseTrackerDatabase

    @Before
    fun createInMemoryDatabase() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, ExpenseTrackerDatabase::class.java)
            .addCallback(CategorySeedCallback())
            .build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    @Test
    fun migrationFromVersionTwoPreservesRecordsAndAddsStage6Defaults() {
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            ExpenseTrackerDatabase::class.java,
        )
        val versionTwo = helper.createDatabase(MIGRATION_TEST_NAME, 2)
        versionTwo.execSQL(
            """INSERT INTO transactions (amount, type, category, recipient, date, source,
                transaction_code, needs_review, description, created_timestamp, legacy_id) VALUES
                (12345, 'expense', 'Food', 'Naivas', 1000, 'manual', 'QGH4XYZ12A', 0, 'kept', 1500, NULL)""",
        )
        versionTwo.close()

        val migrated = helper.runMigrationsAndValidate(
            MIGRATION_TEST_NAME,
            3,
            true,
            ExpenseTrackerDatabase.MIGRATION_2_3,
        )
        migrated.query(
            "SELECT amount, type, category, recipient, source, transaction_code, fee_amount_cents, " +
                "message_type, status, reversed_at, reversal_reference, description FROM transactions",
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            assertEquals(12345L, cursor.getLong(0))
            assertEquals("expense", cursor.getString(1))
            assertEquals("Food", cursor.getString(2))
            assertEquals("Naivas", cursor.getString(3))
            assertEquals("manual", cursor.getString(4))
            // The legacy code survives and is backfilled with an empty message type, which is
            // what the import path uses to recognise the row as already imported.
            assertEquals("QGH4XYZ12A", cursor.getString(5))
            assertEquals(0L, cursor.getLong(6))
            assertEquals("", cursor.getString(7))
            assertEquals("active", cursor.getString(8))
            assertTrue(cursor.isNull(9))
            assertTrue(cursor.isNull(10))
            assertEquals("kept", cursor.getString(11))
        }

        // The two Stage 6 tables exist and start empty.
        migrated.query("SELECT COUNT(*) FROM pending_reversals").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        migrated.query("SELECT COUNT(*) FROM mpesa_review_records").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        // Stage 6 categories are seeded idempotently alongside the Stage 2 set.
        migrated.query(
            "SELECT COUNT(*) FROM categories WHERE name IN ('Fees and charges', 'Fuliza repayment')",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
        }
        migrated.close()
    }

    @Test
    fun compositeIdentityAllowsSeveralEventsPerCodeButRejectsExactDuplicates() = runBlocking {
        val dao = database.transactionDao()
        val base = transaction(code = "QGH4XYZ12A", messageType = "person_send")

        val personSendId = dao.insert(base)
        assertThrows(Exception::class.java) {
            runBlocking { dao.insert(base) }
        }
        // The same code may carry a separately charged Fuliza fee.
        dao.insert(base.copy(amount = 0L, feeAmountCents = 500L, messageType = "fuliza_fee"))

        val events = dao.findAllByCode("QGH4XYZ12A")
        assertEquals(2, events.size)
        assertEquals(personSendId, events.first().id)
        assertEquals(listOf("person_send", "fuliza_fee"), events.map { it.messageType })
    }

    @Test
    fun manualTransactionCodesRemainUniqueAndReversalOnlyAppliesOnce() = runBlocking {
        val dao = database.transactionDao()
        val manual = transaction(code = "MANUAL-1", messageType = "")
        val id = dao.insert(manual)

        assertThrows(Exception::class.java) {
            runBlocking { dao.insert(manual.copy(id = 0, date = 5_000L)) }
        }

        assertEquals(1, dao.markReversed(id, 9_000L, "XYZ9REV01B"))
        assertEquals(0, dao.markReversed(id, 9_500L, null))
        val reversed = dao.getById(id)!!
        assertEquals(9_000L, reversed.reversedAt)
        assertEquals("XYZ9REV01B", reversed.reversalReference)
    }

    @Test
    fun monthlyAggregationExcludesTransfersAndReversedPrincipalButKeepsFees() = runBlocking {
        val dao = database.transactionDao()
        dao.insert(transaction(code = "EXP1", amount = 50_000L, fee = 1_300L, messageType = "person_send"))
        dao.insert(
            transaction(code = "TRF1", amount = 150_000L, fee = 2_700L, messageType = "cash_deposit")
                .copy(type = TransactionType.TRANSFER),
        )
        val reversedId = dao.insert(
            transaction(code = "REV1", amount = 20_000L, fee = 300L, messageType = "person_send")
                .copy(date = 2_000L),
        )
        dao.markReversed(reversedId, 3_000L, null)

        val rows = dao.observeMonthlyAmountsByTypeAndCategory(0L, 10_000L).first()
        val expenseTotal = rows.filter { it.type == "expense" }.sumOf { it.amount }

        // Principal: 50,000 only — the transfer and the reversed principal are excluded.
        // Fees: 1,300 + 2,700 from active rows. The reversed fee is unconfirmed, so it is neither
        // charged nor refunded in the totals.
        assertEquals(50_000L + 1_300L + 2_700L, expenseTotal)
        assertEquals(50_000L, rows.filter { it.category == "Food" }.sumOf { it.amount })
        assertEquals(4_000L, rows.filter { it.category == "Fees and charges" }.sumOf { it.amount })
    }

    @Test
    fun migratedLegacyCodeIsFindableSoImportCannotDuplicateIt() = runBlocking {
        val dao = database.transactionDao()
        // A row as migrated from schema v2: code preserved, message_type backfilled to ''.
        val legacyId = dao.insert(transaction(code = "QGH4XYZ12A", messageType = MessageTypes.NONE))

        val legacy = dao.findLegacyByCode("QGH4XYZ12A")
        assertEquals(legacyId, legacy!!.id)
        assertEquals(MessageTypes.NONE, legacy.messageType)
        // The composite identity alone does not treat this as a duplicate, which is exactly why
        // the processor checks the legacy code before inserting.
        assertNull(dao.findByExternalIdentity("QGH4XYZ12A", MessageTypes.PERSON_SEND))
    }

    private fun transaction(
        code: String,
        amount: Long = 50_000L,
        fee: Long = 0L,
        messageType: String = "person_send",
        date: Long = 1_000L,
    ) = TransactionEntity(
        amount = amount,
        type = TransactionType.EXPENSE,
        category = "Food",
        recipient = "Test recipient",
        date = date,
        source = TransactionSource.MPESA,
        transactionCode = code,
        description = "",
        createdTimestamp = 1_000L,
        feeAmountCents = fee,
        messageType = messageType,
    )

    @Test
    fun monthlyAggregationCountsFeeOnlyAndPrincipalFeesExactlyOnce() = runBlocking {
        val dao = database.transactionDao()
        // Principal plus a separately charged fee: the fee must appear only under
        // "Fees and charges", never again inside the principal.
        dao.insert(transaction(code = "MIXED", amount = 50_000L, fee = 1_300L))
        // A fee-only Fuliza record: its whole expense contribution is the fee.
        dao.insert(transaction(code = "FEE", amount = 0L, fee = 500L, messageType = "fuliza_fee"))

        val rows = dao.observeMonthlyAmountsByTypeAndCategory(0L, 10_000L).first()
        val expenseTotal = rows.filter { it.type == "expense" }.sumOf { it.amount }

        assertEquals(50_000L + 1_300L + 500L, expenseTotal)
        assertEquals(1_800L, rows.filter { it.category == "Fees and charges" }.sumOf { it.amount })
        assertEquals(50_000L, rows.filter { it.category == "Food" }.sumOf { it.amount })
    }

    companion object {
        private const val MIGRATION_TEST_NAME = "stage6-migration"
    }
}
