package com.xyrospace.expensetracker.sms

import com.xyrospace.expensetracker.data.local.CategoryDao
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.MonthlyAmountRow
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordDao
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordEntity
import com.xyrospace.expensetracker.data.local.PendingReversalDao
import com.xyrospace.expensetracker.data.local.PendingReversalEntity
import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.data.local.ReviewReason
import com.xyrospace.expensetracker.data.local.ReviewStatus
import com.xyrospace.expensetracker.data.local.TransactionDao
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionStatus
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.parser.mpesa.MpesaParser
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Drives [MpesaSmsProcessor] end to end against in-memory DAO fakes, so the persistence rules
 * (composite identity, reversal reconciliation, review handling) are covered by JVM tests rather
 * than only by device-only Room tests.
 */
class MpesaSmsProcessorTest {

    private val nairobi: ZoneId = ZoneId.of("Africa/Nairobi")

    private val receivedAt: Long = LocalDateTime.of(2026, 10, 20, 9, 0)
        .atZone(nairobi)
        .toInstant()
        .toEpochMilli()

    private lateinit var transactionDao: FakeTransactionDao
    private lateinit var pendingReversalDao: FakePendingReversalDao
    private lateinit var reviewRecordDao: FakeMpesaReviewRecordDao
    private lateinit var recipientRuleDao: FakeRecipientRuleDao
    private lateinit var categoryDao: FakeCategoryDao

    @Before
    fun setUp() {
        transactionDao = FakeTransactionDao()
        pendingReversalDao = FakePendingReversalDao()
        reviewRecordDao = FakeMpesaReviewRecordDao()
        recipientRuleDao = FakeRecipientRuleDao()
        categoryDao = FakeCategoryDao(SEEDED_CATEGORIES)
    }

    private fun deliver(body: String, sender: String = "MPESA") {
        val normalized = SmsSenderId.normalize(sender)
        val message = EligibleSmsMessage(
            sender = AllowedSender(displayName = normalized, senderId = normalized),
            receivedAtMillis = receivedAt,
            bodyReader = { body },
        )
        runBlocking {
            MpesaSmsProcessor(
                parser = MpesaParser(),
                transactionDao = transactionDao,
                pendingReversalDao = pendingReversalDao,
                reviewRecordDao = reviewRecordDao,
                recipientRuleDao = recipientRuleDao,
                categoryDao = categoryDao,
            ).onEligibleMessage(message)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Recognised transactions
    // ---------------------------------------------------------------------------------------------

    @Test
    fun recordsPersonSendWithItsFeeAndNoMessageText() {
        deliver(PERSON_SEND)

        val stored = transactionDao.rows.single()
        assertEquals(50_000L, stored.amount)
        assertEquals(1_300L, stored.feeAmountCents)
        assertEquals(TransactionType.EXPENSE, stored.type)
        assertEquals(TransactionSource.MPESA, stored.source)
        assertEquals(MessageTypes.PERSON_SEND, stored.messageType)
        assertEquals("QGH4XYZ12A", stored.transactionCode)
        assertEquals("JOHN DOE 0712345678", stored.recipient)
        // Uncategorized expense is exactly what the review indicator exists for.
        assertEquals(MpesaSmsProcessor.UNCATEGORIZED, stored.category)
        assertTrue(stored.needsReview)
        // No part of the message body is persisted.
        assertEquals("", stored.description)
        assertFalse(transactionDao.rows.any { it.description.contains("Confirmed") })
    }

    @Test
    fun recipientRulesCategoriseAnImportedTransaction() {
        runBlocking {
            recipientRuleDao.insert(
                RecipientRuleEntity.create(
                    recipientName = "JOHN DOE 0712345678",
                    category = "Family and people",
                ),
            )
        }

        deliver(PERSON_SEND)

        val stored = transactionDao.rows.single()
        assertEquals("Family and people", stored.category)
        assertFalse(stored.needsReview)
    }

    @Test
    fun typeSpecificCategoriesAreAppliedEvenWhenNoRecipientRuleExists() {
        deliver(AIRTIME)
        deliver(WITHDRAWAL)

        assertEquals("Airtime and data", transactionDao.rows[0].category)
        assertEquals("Cash", transactionDao.rows[1].category)
        assertEquals(2_700L, transactionDao.rows[1].feeAmountCents)
        assertFalse(transactionDao.rows[1].needsReview)
    }

    @Test
    fun paybillToASafaricomServiceIsCategorisedAsAirtime() {
        deliver(PAYBILL_SAFARICOM)

        assertEquals("Airtime and data", transactionDao.rows.single().category)
    }

    @Test
    fun removedCategoryFallsBackToUncategorizedAndNeedsReview() {
        categoryDao = FakeCategoryDao(listOf(MpesaSmsProcessor.UNCATEGORIZED))

        deliver(WITHDRAWAL)

        val stored = transactionDao.rows.single()
        assertEquals(MpesaSmsProcessor.UNCATEGORIZED, stored.category)
        assertTrue(stored.needsReview)
    }

    @Test
    fun fulizaFeeBooksOnlyTheFeeAndFulizaRepaymentIsATransfer() {
        deliver(FULIZA_FEE)
        deliver(FULIZA_REPAYMENT)

        val fee = transactionDao.rows[0]
        assertEquals(0L, fee.amount)
        assertEquals(500L, fee.feeAmountCents)
        assertEquals("Fees and charges", fee.category)

        val repayment = transactionDao.rows[1]
        assertEquals(TransactionType.TRANSFER, repayment.type)
        assertEquals(20_000L, repayment.amount)
        assertEquals("Fuliza repayment", repayment.category)
    }

    // ---------------------------------------------------------------------------------------------
    // Duplicate prevention
    // ---------------------------------------------------------------------------------------------

    @Test
    fun legacyRecordWithTheSameCodeBlocksAReimport() {
        transactionDao.seed(
            TransactionEntity(
                id = 7L,
                amount = 50_000L,
                type = TransactionType.EXPENSE,
                category = "Food",
                recipient = "JOHN DOE 0712345678",
                date = 1_000L,
                source = TransactionSource.MPESA,
                transactionCode = "QGH4XYZ12A",
                needsReview = false,
                description = "",
                createdTimestamp = 1_000L,
            ),
        )

        deliver(PERSON_SEND)

        assertEquals(1, transactionDao.rows.size)
        val stored = transactionDao.rows.single()
        assertEquals(7L, stored.id)
        // The migrated row and the user's earlier categorisation are untouched.
        assertEquals("Food", stored.category)
        assertEquals(MessageTypes.NONE, stored.messageType)
    }

    @Test
    fun repeatedDeliveryDoesNotCreateASecondRow() {
        deliver(PERSON_SEND)
        deliver(PERSON_SEND)

        assertEquals(1, transactionDao.rows.size)
    }

    @Test
    fun repeatedDeliveryNeverOverwritesAUserEdit() {
        deliver(PERSON_SEND)
        val original = transactionDao.rows.single()
        runBlocking {
            transactionDao.update(original.copy(category = "Food", needsReview = false))
        }

        deliver(PERSON_SEND)

        val stored = transactionDao.rows.single()
        assertEquals("Food", stored.category)
        assertFalse(stored.needsReview)
        assertEquals(original.id, stored.id)
    }

    @Test
    fun oneCodeCanHoldDistinctEventsBecauseIdentityIsComposite() {
        deliver(PERSON_SEND)
        deliver(FULIZA_FEE_WITH_SAME_CODE)

        assertEquals(2, transactionDao.rows.size)
        assertEquals(
            setOf(MessageTypes.PERSON_SEND, MessageTypes.FULIZA_FEE),
            transactionDao.rows.map { it.messageType }.toSet(),
        )
        assertTrue(transactionDao.rows.all { it.transactionCode == "QGH4XYZ12A" })
    }

    // ---------------------------------------------------------------------------------------------
    // Reversals
    // ---------------------------------------------------------------------------------------------

    @Test
    fun reversalMarksTheOriginalReversedWithoutTouchingItsAmountOrFee() {
        deliver(PERSON_SEND)
        deliver(REVERSAL)

        val stored = transactionDao.rows.single()
        assertEquals(TransactionStatus.REVERSED, stored.status)
        assertEquals(receivedAt, stored.reversedAt)
        // Principal and fee stay exactly as booked; no refund record is invented.
        assertEquals(50_000L, stored.amount)
        assertEquals(1_300L, stored.feeAmountCents)
        assertEquals(1, transactionDao.rows.size)
        assertTrue(pendingReversalDao.rows.isEmpty())
    }

    @Test
    fun reversalThatArrivesFirstIsReconciledWhenTheOriginalIsImported() {
        deliver(REVERSAL)

        assertEquals(1, pendingReversalDao.rows.size)
        assertTrue(transactionDao.rows.isEmpty())

        deliver(PERSON_SEND)

        val stored = transactionDao.rows.single()
        assertEquals(TransactionStatus.REVERSED, stored.status)
        assertTrue(pendingReversalDao.rows.isEmpty())
    }

    @Test
    fun repeatedReversalNoticeIsIdempotent() {
        deliver(PERSON_SEND)
        deliver(REVERSAL)
        deliver(REVERSAL)

        assertEquals(TransactionStatus.REVERSED, transactionDao.rows.single().status)
        assertEquals(1, transactionDao.rows.size)
        // A settled reversal must not reappear as a pending review item.
        assertTrue(pendingReversalDao.rows.isEmpty())
    }

    // ---------------------------------------------------------------------------------------------
    // Unrecognized notices and privacy
    // ---------------------------------------------------------------------------------------------

    @Test
    fun unstructuredNoticeBecomesAReviewRecordInsteadOfATransaction() {
        deliver("Ksh50.00 was sent from your M-PESA account and could not be matched.")

        assertTrue(transactionDao.rows.isEmpty())
        val review = reviewRecordDao.rows.single()
        assertEquals(5_000L, review.amountCents)
        assertEquals(ReviewReason.UNRECOGNIZED_FINANCIAL, review.reason)
        assertEquals(ReviewStatus.OPEN, review.status)
    }

    @Test
    fun ambiguousNoticeKeepsNoAmountSoNoFinancialTotalCanUseIt() {
        deliver("Ksh50.00 was sent. Ksh20.00 was credited. New M-PESA balance is Ksh10.00.")

        assertTrue(transactionDao.rows.isEmpty())
        assertNull(reviewRecordDao.rows.single().amountCents)
    }

    @Test
    fun codedNoticeWithAnUnreadableAmountWaitsForTheUser() {
        deliver(
            "ABC1234567 Confirmed. Your M-PESA balance is Ksh100.00 and Ksh50.00 was sent.",
        )

        assertTrue(transactionDao.rows.isEmpty())
        val review = reviewRecordDao.rows.single()
        assertEquals("ABC1234567", review.transactionCode)
        assertNull(review.amountCents)
    }

    @Test
    fun repeatedUnrecognizedDeliveryCollapsesOntoOneReviewRecord() {
        deliver("Ksh50.00 was sent from your M-PESA account and could not be matched.")
        deliver("Ksh50.00 was sent from your M-PESA account and could not be matched.")

        assertEquals(1, reviewRecordDao.rows.size)
    }

    @Test
    fun senderOtherThanMpesaIsIgnored() {
        deliver(PERSON_SEND, sender = "BANK")

        assertTrue(transactionDao.rows.isEmpty())
        assertTrue(reviewRecordDao.rows.isEmpty())
        assertTrue(pendingReversalDao.rows.isEmpty())
    }

    @Test
    fun plainConversationFromAnAllowedSenderIsDiscarded() {
        deliver("See you at 6pm.", sender = "MPESA")

        assertTrue(transactionDao.rows.isEmpty())
        assertTrue(reviewRecordDao.rows.isEmpty())
    }

    companion object {
        private val SEEDED_CATEGORIES = listOf(
            "Uncategorized",
            "Food",
            "Family and people",
            "Airtime and data",
            "Cash",
            "Fees and charges",
            "Fuliza repayment",
        )

        private const val PERSON_SEND =
            "QGH4XYZ12A Confirmed. Ksh500.00 sent to JOHN DOE 0712345678 on 5/10/26 at " +
                "1:12 PM. New M-PESA balance is Ksh1,234.00. Transaction cost, Ksh13.00."

        private const val FULIZA_FEE_WITH_SAME_CODE =
            "QGH4XYZ12A Confirmed. Fuliza M-PESA amount is Ksh300.00. Fee charged Ksh5.00."

        private const val AIRTIME =
            "AIR2TME78E Confirmed. You bought Ksh100.00 of airtime on 8/10/26 at 7:45 AM."

        private const val WITHDRAWAL =
            "WDR3CSH45F Confirmed. On 9/10/26 at 3:20 PM Withdraw Ksh2,000.00 from " +
                "2004986 - AGENT KILIMANI. Transaction cost, Ksh27.00."

        private const val PAYBILL_SAFARICOM =
            "RKT8LMN90C Confirmed. Ksh2,000.00 sent to Safaricom Offers for account " +
                "123456. On 6/10/26 at 9:30 AM."

        private const val FULIZA_FEE =
            "FLZ9FEE01H Confirmed. Fuliza M-PESA amount is Ksh300.00. Fee charged Ksh5.00."

        private const val FULIZA_REPAYMENT =
            "FLZ2PAY34J Confirmed. Ksh200.00 from your M-PESA has been used to partially pay " +
                "your outstanding Fuliza M-PESA."

        private const val REVERSAL =
            "Reversal of transaction QGH4XYZ12A has been successfully reversed. Ksh500.00 " +
                "has been reversed back to your M-PESA account."
    }
}

// -------------------------------------------------------------------------------------------------
// In-memory DAO fakes
// -------------------------------------------------------------------------------------------------

private class FakeTransactionDao : TransactionDao {
    val rows = mutableListOf<TransactionEntity>()
    private var nextId = 1L

    /** Pre-loads a row as if it had survived a migration from schema v1/v2. */
    fun seed(vararg transactions: TransactionEntity) {
        rows += transactions
        nextId = (rows.maxOfOrNull { it.id } ?: 0L) + 1L
    }

    override suspend fun insert(transaction: TransactionEntity): Long {
        val duplicate = transaction.transactionCode != null &&
            rows.any {
                it.transactionCode == transaction.transactionCode &&
                    it.messageType == transaction.messageType
            }
        if (duplicate) throw IllegalStateException("UNIQUE constraint failed")
        val id = nextId++
        rows += transaction.copy(id = id)
        return id
    }

    override suspend fun update(transaction: TransactionEntity): Int {
        val index = rows.indexOfFirst { it.id == transaction.id }
        if (index < 0) return 0
        rows[index] = transaction
        return 1
    }

    override suspend fun deleteById(id: Long): Int = if (rows.removeAll { it.id == id }) 1 else 0

    override suspend fun getById(id: Long): TransactionEntity? = rows.firstOrNull { it.id == id }

    override fun observeById(id: Long): Flow<TransactionEntity?> =
        flowOf(rows.firstOrNull { it.id == id })

    override fun observeFiltered(
        startInclusive: Long?,
        endExclusive: Long?,
        category: String?,
        type: String?,
        search: String?,
    ): Flow<List<TransactionEntity>> = flowOf(rows.toList())

    override suspend fun getByCode(code: String): TransactionEntity? =
        rows.firstOrNull { it.transactionCode == code }

    override suspend fun findLegacyByCode(code: String): TransactionEntity? =
        rows.firstOrNull {
            it.transactionCode == code && it.messageType == MessageTypes.NONE
        }

    override suspend fun findByExternalIdentity(
        code: String,
        messageType: String,
    ): TransactionEntity? = rows.firstOrNull {
        it.transactionCode == code && it.messageType == messageType
    }

    override suspend fun findAllByCode(code: String): List<TransactionEntity> =
        rows.filter { it.transactionCode == code }.sortedWith(compareBy({ it.date }, { it.id }))

    override suspend fun markReversed(
        id: Long,
        reversedAt: Long,
        reversalReference: String?,
    ): Int {
        val index = rows.indexOfFirst { it.id == id && it.status == TransactionStatus.ACTIVE }
        if (index < 0) return 0
        rows[index] = rows[index].copy(
            status = TransactionStatus.REVERSED,
            reversedAt = reversedAt,
            reversalReference = reversalReference,
        )
        return 1
    }

    override fun observeAll(): Flow<List<TransactionEntity>> = flowOf(rows.toList())

    override suspend fun getAll(): List<TransactionEntity> = rows.toList()

    override fun observeMonthlyAmountsByTypeAndCategory(
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<List<MonthlyAmountRow>> = flowOf(emptyList())

    override fun observeRecentTransactions(
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<List<TransactionEntity>> = flowOf(emptyList())

    override fun observeMonthlyUncategorizedReviewCount(
        startInclusive: Long,
        endExclusive: Long,
    ): Flow<Int> = flowOf(0)
}

private class FakeCategoryDao(names: List<String>) : CategoryDao {
    private val entities = names.mapIndexed { index, name ->
        CategoryEntity(id = index + 1L, name = name, icon = "category", color = "#546E7A")
    }

    override suspend fun insert(category: CategoryEntity): Long = category.id

    override suspend fun insertIfAbsent(category: CategoryEntity): Long = category.id

    override suspend fun insertIfAbsent(name: String, icon: String, color: String): Long = 0L

    override fun observeAll(): Flow<List<CategoryEntity>> = flowOf(entities)

    override suspend fun getAll(): List<CategoryEntity> = entities

    override suspend fun getByName(name: String): CategoryEntity? =
        entities.firstOrNull { it.name.equals(name, ignoreCase = true) }

    override suspend fun update(category: CategoryEntity): Int = 0

    override suspend fun deleteById(id: Long): Int = 0
}

private class FakeRecipientRuleDao : RecipientRuleDao {
    val rules = mutableListOf<RecipientRuleEntity>()

    override suspend fun insert(rule: RecipientRuleEntity): Long {
        rules += rule
        return rule.id
    }

    override suspend fun update(rule: RecipientRuleEntity): Int = 0

    override suspend fun deleteById(id: Long): Int = 0

    override fun observeAll(): Flow<List<RecipientRuleEntity>> = flowOf(rules.toList())

    override suspend fun getAll(): List<RecipientRuleEntity> = rules.toList()

    override suspend fun findByNormalizedRecipient(normalizedName: String): RecipientRuleEntity? =
        rules.firstOrNull { it.normalizedRecipient == normalizedName }
}

private class FakePendingReversalDao : PendingReversalDao {
    val rows = mutableListOf<PendingReversalEntity>()
    private var nextId = 1L

    override suspend fun insertIfAbsent(reversal: PendingReversalEntity): Long {
        if (rows.any { it.referencedCode == reversal.referencedCode }) return -1L
        val id = nextId++
        rows += reversal.copy(id = id)
        return id
    }

    override suspend fun findByCode(code: String): PendingReversalEntity? =
        rows.firstOrNull { it.referencedCode == code }

    override suspend fun getAll(): List<PendingReversalEntity> =
        rows.sortedBy { it.receivedAt }

    override fun observeAll(): Flow<List<PendingReversalEntity>> = flowOf(rows.toList())

    override suspend fun deleteByCode(code: String): Int =
        if (rows.removeAll { it.referencedCode == code }) 1 else 0

    override suspend fun count(): Int = rows.size
}

private class FakeMpesaReviewRecordDao : MpesaReviewRecordDao {
    val rows = mutableListOf<MpesaReviewRecordEntity>()
    private var nextId = 1L

    override suspend fun insertIfAbsent(record: MpesaReviewRecordEntity): Long {
        if (rows.any { it.identityKey == record.identityKey }) return -1L
        val id = nextId++
        rows += record.copy(id = id)
        return id
    }

    override suspend fun getById(id: Long): MpesaReviewRecordEntity? =
        rows.firstOrNull { it.id == id }

    override fun observeOpen(): Flow<List<MpesaReviewRecordEntity>> =
        flowOf(rows.filter { it.status == ReviewStatus.OPEN })

    override suspend fun getOpen(): List<MpesaReviewRecordEntity> =
        rows.filter { it.status == ReviewStatus.OPEN }

    override suspend fun markResolved(id: Long, transactionId: Long): Int {
        val index = rows.indexOfFirst { it.id == id && it.status == ReviewStatus.OPEN }
        if (index < 0) return 0
        rows[index] = rows[index].copy(
            status = ReviewStatus.RESOLVED,
            resolvedTransactionId = transactionId,
        )
        return 1
    }

    override suspend fun resolveByCode(code: String, transactionId: Long): Int {
        var updated = 0
        rows.forEachIndexed { index, record ->
            if (record.transactionCode == code && record.status == ReviewStatus.OPEN) {
                rows[index] = record.copy(
                    status = ReviewStatus.RESOLVED,
                    resolvedTransactionId = transactionId,
                )
                updated++
            }
        }
        return updated
    }

    override suspend fun countOpen(): Int = rows.count { it.status == ReviewStatus.OPEN }
}
