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
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Stage 7 storage rules: the 3 → 4 migration preserves every existing record, the new
 * cross-source tables behave correctly, and `ziidi` is a valid source.
 */
@RunWith(AndroidJUnit4::class)
class Stage7DatabaseTest {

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
    fun migrationFromVersionThreePreservesEveryRecordAndAddsStage7Schema() {
        val helper = MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            ExpenseTrackerDatabase::class.java,
        )
        val versionThree = helper.createDatabase(MIGRATION_TEST_NAME, 3)
        versionThree.execSQL(
            """INSERT INTO transactions (id, amount, type, category, recipient, date, source,
                transaction_code, needs_review, description, created_timestamp, legacy_id,
                fee_amount_cents, message_type, status, reversed_at, reversal_reference) VALUES
                (42, 50000, 'expense', 'Food', 'Naivas', 1000, 'mpesa', 'QGH4XYZ12A', 1, 'kept',
                 1500, NULL, 1300, 'person_send', 'active', NULL, NULL)""",
        )
        // A review record written with the implicit enum names, as the previous build stored them.
        versionThree.execSQL(
            """INSERT INTO mpesa_review_records (identity_key, transaction_code, amount_cents,
                received_at, reason, status, resolved_transaction_id, created_timestamp) VALUES
                ('code:ABC1234567', 'ABC1234567', 5000, 1000, 'UNRECOGNIZED_FINANCIAL', 'OPEN',
                 NULL, 2000)""",
        )
        versionThree.close()

        val migrated = helper.runMigrationsAndValidate(
            MIGRATION_TEST_NAME,
            4,
            true,
            ExpenseTrackerDatabase.MIGRATION_3_4,
        )

        migrated.query(
            """SELECT id, amount, type, category, recipient, source, transaction_code,
                fee_amount_cents, message_type, status, currency, merchant_key
               FROM transactions""",
        ).use { cursor ->
            assertEquals(1, cursor.count)
            cursor.moveToFirst()
            // The primary key is unchanged, so references and user corrections still point at it.
            assertEquals(42L, cursor.getLong(0))
            assertEquals(50000L, cursor.getLong(1))
            assertEquals("expense", cursor.getString(2))
            assertEquals("Food", cursor.getString(3))
            assertEquals("Naivas", cursor.getString(4))
            assertEquals("mpesa", cursor.getString(5))
            assertEquals("QGH4XYZ12A", cursor.getString(6))
            assertEquals(1300L, cursor.getLong(7))
            assertEquals("person_send", cursor.getString(8))
            assertEquals("active", cursor.getString(9))
            assertEquals("KES", cursor.getString(10))
            assertEquals("", cursor.getString(11))
        }

        // Cross-source tables exist and start empty.
        migrated.query("SELECT COUNT(*) FROM transaction_references").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        migrated.query("SELECT COUNT(*) FROM pending_references").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        // Review records gain `source`, and their enum text is folded to the documented values.
        migrated.query(
            "SELECT reason, status, source FROM mpesa_review_records",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("unrecognized_financial", cursor.getString(0))
            assertEquals("open", cursor.getString(1))
            assertEquals("mpesa", cursor.getString(2))
        }

        // Stage 7 categories are seeded idempotently next to the existing set.
        migrated.query(
            """SELECT COUNT(*) FROM categories
               WHERE name IN ('Bank transfer', 'Ziidi investment', 'Subscriptions')""",
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(3, cursor.getInt(0))
        }
        // …and no existing category was removed.
        migrated.query("SELECT COUNT(*) FROM categories").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.getInt(0) >= 18)
        }
        migrated.close()
    }

    @Test
    fun editedRecipientRulesSurviveADatabaseRestart() = runBlocking {
        fun open() = Room.databaseBuilder(context, ExpenseTrackerDatabase::class.java, RESTART_TEST_NAME)
            .addCallback(CategorySeedCallback())
            .build()

        context.deleteDatabase(RESTART_TEST_NAME)
        try {
            val beforeRestart = open()
            try {
                val dao = beforeRestart.recipientRuleDao()
                dao.insert(RecipientRuleEntity.create(recipientName = "Netflix.com", category = "Food"))
                val saved = dao.findByRecipientName("netflix.com")!!
                assertEquals(1, dao.update(saved.copy(category = "Subscriptions")))
            } finally {
                beforeRestart.close()
            }

            val afterRestart = open()
            try {
                assertEquals(
                    "Subscriptions",
                    afterRestart.recipientRuleDao().findByRecipientName("NETFLIX.COM")?.category,
                )
            } finally {
                afterRestart.close()
            }
        } finally {
            context.deleteDatabase(RESTART_TEST_NAME)
        }
        Unit
    }

    @Test
    fun merchantHistoryHoldsOnlyActiveExpensesOfTheSameMerchant() = runBlocking {
        val dao = database.transactionDao()
        fun payment(date: Long, merchantKey: String = "NETFLIX COM") = TransactionEntity(
            amount = 110_000L,
            type = TransactionType.EXPENSE,
            category = "Uncategorized",
            date = date,
            source = TransactionSource.BANK,
            createdTimestamp = date,
            merchantKey = merchantKey,
            messageType = MessageTypes.CARD_PAYMENT,
        )
        val older = dao.insert(payment(date = 1_000L))
        val newer = dao.insert(payment(date = 2_000L))
        val reversed = dao.insert(payment(date = 3_000L))
        assertEquals(1, dao.markReversed(reversed, reversedAt = 3_500L, reversalReference = null))
        dao.insert(payment(date = 4_000L, merchantKey = "NETFLIX"))
        dao.insert(payment(date = 5_000L).copy(type = TransactionType.TRANSFER))
        dao.insert(payment(date = 6_000L).copy(messageType = MessageTypes.BANK_BILL_PAYMENT))

        assertEquals(
            listOf(newer, older),
            dao.getActiveExpenseHistoryByMerchant("NETFLIX COM", MessageTypes.CARD_PAYMENT)
                .map { it.id },
        )
    }

    @Test
    fun aPaymentWithoutAReferenceIsFoundByMerchantCurrencyAndTime() = runBlocking {
        val dao = database.transactionDao()
        val id = dao.insert(
            TransactionEntity(
                amount = 2_320L,
                type = TransactionType.EXPENSE,
                category = "Uncategorized",
                date = 1_000L,
                source = TransactionSource.BANK,
                createdTimestamp = 1_000L,
                currency = "USD",
                merchantKey = "SHOP",
                messageType = MessageTypes.CARD_PAYMENT,
            ),
        )
        suspend fun find(merchant: String = "SHOP", currency: String = "USD", date: Long = 1_000L) =
            dao.findByOccurrence(MessageTypes.CARD_PAYMENT, merchant, currency, date)?.id

        assertEquals(id, find())
        assertEquals(null, find(merchant = "OTHER"))
        assertEquals(null, find(currency = "EUR"))
        assertEquals(null, find(date = 2_000L))
    }

    @Test
    fun ziidiIsAValidSourceOnTheRebuiltTable() = runBlocking {
        val id = database.transactionDao().insert(
            transaction(
                code = "ZII4AUTO77",
                messageType = MessageTypes.ZIIDI_INVESTMENT,
                source = TransactionSource.ZIIDI,
                type = TransactionType.TRANSFER,
                category = "Ziidi investment",
            ),
        )

        val stored = database.transactionDao().getById(id)!!
        assertEquals(TransactionSource.ZIIDI, stored.source)
        assertEquals("KES", stored.currency)
    }

    @Test
    fun twoReferencesOfTheSameTypeAndValueCannotPointAtTwoTransactions() = runBlocking {
        val dao = database.transactionReferenceDao()
        val first = database.transactionDao().insert(transaction(code = "REF1AAAAAA"))
        val second = database.transactionDao().insert(transaction(code = "REF2BBBBBB"))

        val firstId = dao.insertIfAbsent(reference(first, ReferenceTypes.BANK, "AC64A76BC526"))
        val secondId = dao.insertIfAbsent(reference(second, ReferenceTypes.BANK, "AC64A76BC526"))

        assertTrue(firstId > 0)
        // The unique index makes the second link a no-op rather than a duplicate.
        assertEquals(-1L, secondId)
        assertEquals(1, dao.count())
        assertEquals(first, dao.findTransactionId(ReferenceTypes.BANK, "AC64A76BC526"))
    }

    @Test
    fun oneTransactionCanHoldReferencesFromSeveralProviders() = runBlocking {
        val dao = database.transactionReferenceDao()
        val id = database.transactionDao().insert(transaction(code = "MULTIREF01"))

        dao.insertIfAbsent(reference(id, ReferenceTypes.BANK, "AC64A76BC526"))
        dao.insertIfAbsent(reference(id, ReferenceTypes.MPESA, "MULTIREF01"))
        dao.insertIfAbsent(reference(id, ReferenceTypes.ZIIDI, "MULTIREF01"))

        assertEquals(3, dao.getForTransaction(id).size)
        assertEquals(
            setOf(ReferenceTypes.BANK, ReferenceTypes.MPESA, ReferenceTypes.ZIIDI),
            dao.getForTransaction(id).map { it.referenceType }.toSet(),
        )
    }

    @Test
    fun deletingATransactionRemovesItsReferences() = runBlocking {
        val referenceDao = database.transactionReferenceDao()
        val id = database.transactionDao().insert(transaction(code = "CASCADE001"))
        referenceDao.insertIfAbsent(reference(id, ReferenceTypes.BANK, "AC64A76BC527"))
        assertEquals(1, referenceDao.count())

        database.transactionDao().deleteById(id)

        assertEquals(0, referenceDao.count())
    }

    @Test
    fun pendingReferencesCollapseOnRepeatedDeliveryAndCanBeRemoved() = runBlocking {
        val dao = database.pendingReferenceDao()
        val pending = PendingReferenceEntity(
            referenceType = ReferenceTypes.MPESA,
            referenceValue = "QGH4XYZ12A",
            normalizedValue = formatReference("QGH4XYZ12A"),
            counterpartType = ReferenceTypes.BANK,
            counterpartValue = "AC64A76BC526",
            eventType = ReferenceEventTypes.BANK_TRANSFER_CONFIRMATION,
            amountCents = 5_000L,
            occurredAt = 1_000L,
            createdTimestamp = 1_000L,
        )

        assertTrue(dao.insertIfAbsent(pending) > 0)
        assertEquals(-1L, dao.insertIfAbsent(pending))
        assertEquals(1, dao.count())

        assertNotNull(dao.find(ReferenceTypes.MPESA, "QGH4XYZ12A"))
        assertEquals(1, dao.delete(ReferenceTypes.MPESA, "QGH4XYZ12A"))
        assertEquals(0, dao.count())
    }

    @Test
    fun reviewRecordsRoundTripTheirDocumentedStorageValues() = runBlocking {
        val dao = database.mpesaReviewRecordDao()
        dao.insertIfAbsent(
            MpesaReviewRecordEntity(
                identityKey = "code:ABC1234567:reference_conflict",
                transactionCode = "ABC1234567",
                amountCents = 5_000L,
                receivedAt = 1_000L,
                reason = ReviewReason.REFERENCE_CONFLICT,
                source = TransactionSource.BANK.storageValue,
                createdTimestamp = 1_000L,
            ),
        )

        // The open-review query matches the stored value, which is what the History screen uses.
        val open = dao.getOpen().single()
        assertEquals(ReviewReason.REFERENCE_CONFLICT, open.reason)
        assertEquals(ReviewStatus.OPEN, open.status)
        assertEquals("bank", open.source)
    }

    private fun transaction(
        code: String,
        messageType: String = MessageTypes.BANK_TRANSFER,
        source: TransactionSource = TransactionSource.MPESA,
        type: TransactionType = TransactionType.TRANSFER,
        category: String = "Bank transfer",
        date: Long = 1_000L,
    ) = TransactionEntity(
        amount = 5_000L,
        type = type,
        category = category,
        recipient = "Test",
        date = date,
        source = source,
        transactionCode = code,
        description = "",
        createdTimestamp = 1_000L,
        messageType = messageType,
    )

    private fun reference(transactionId: Long, type: String, value: String) =
        TransactionReferenceEntity(
            transactionId = transactionId,
            referenceType = type,
            referenceValue = value,
            normalizedValue = formatReference(value),
            eventType = ReferenceEventTypes.BANK_TRANSFER_CONFIRMATION,
            createdTimestamp = 1_000L,
        )

    companion object {
        private const val MIGRATION_TEST_NAME = "stage7-migration"
        private const val RESTART_TEST_NAME = "stage7-restart"
    }
}
