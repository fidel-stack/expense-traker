package com.xyrospace.expensetracker.sms

import com.xyrospace.expensetracker.data.categorization.MerchantCategoryResolver
import com.xyrospace.expensetracker.data.local.CategoryDao
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.MonthlyAmountRow
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordDao
import com.xyrospace.expensetracker.data.local.MpesaReviewRecordEntity
import com.xyrospace.expensetracker.data.local.PendingReferenceDao
import com.xyrospace.expensetracker.data.local.PendingReferenceEntity
import com.xyrospace.expensetracker.data.local.PendingReversalDao
import com.xyrospace.expensetracker.data.local.PendingReversalEntity
import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.data.local.ReferenceTypes
import com.xyrospace.expensetracker.data.local.ReviewReason
import com.xyrospace.expensetracker.data.local.ReviewStatus
import com.xyrospace.expensetracker.data.local.TransactionDao
import com.xyrospace.expensetracker.data.local.TransactionReferenceDao
import com.xyrospace.expensetracker.data.local.TransactionReferenceEntity
import com.xyrospace.expensetracker.data.local.TransactionRunner
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionStatus
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywordSource
import com.xyrospace.expensetracker.notifications.CategoryPrompt
import com.xyrospace.expensetracker.parser.bank.BankSmsParser
import com.xyrospace.expensetracker.parser.mpesa.MpesaParser
import com.xyrospace.expensetracker.parser.ziidi.ZiidiSmsParser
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
 * Drives [FinancialSmsProcessor] end to end against in-memory DAO fakes, so the persistence rules
 * (composite identity, reversal reconciliation, cross-source references, review handling) are
 * covered by JVM tests rather than only by device-only Room tests.
 */
class FinancialSmsProcessorTest {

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
    private lateinit var referenceDao: FakeTransactionReferenceDao
    private lateinit var pendingReferenceDao: FakePendingReferenceDao
    private lateinit var keywordSource: FakeSubscriptionKeywordSource
    private val asked = mutableListOf<TransactionEntity>()

    @Before
    fun setUp() {
        transactionDao = FakeTransactionDao()
        pendingReversalDao = FakePendingReversalDao()
        reviewRecordDao = FakeMpesaReviewRecordDao()
        recipientRuleDao = FakeRecipientRuleDao()
        categoryDao = FakeCategoryDao(SEEDED_CATEGORIES)
        referenceDao = FakeTransactionReferenceDao()
        pendingReferenceDao = FakePendingReferenceDao()
        keywordSource = FakeSubscriptionKeywordSource()
    }

    private fun deliver(body: String, sender: String = "MPESA") {
        val normalized = SmsSenderId.normalize(sender)
        val message = EligibleSmsMessage(
            sender = AllowedSender(displayName = normalized, senderId = normalized),
            receivedAtMillis = receivedAt,
            bodyReader = { body },
        )
        runBlocking {
            FinancialSmsProcessor(
                parser = MpesaParser(),
                bankParser = BankSmsParser(),
                ziidiParser = ZiidiSmsParser(),
                transactionDao = transactionDao,
                pendingReversalDao = pendingReversalDao,
                reviewRecordDao = reviewRecordDao,
                recipientRuleDao = recipientRuleDao,
                categoryDao = categoryDao,
                referenceDao = referenceDao,
                pendingReferenceDao = pendingReferenceDao,
                merchantCategoryResolver = MerchantCategoryResolver(
                    recipientRuleDao = recipientRuleDao,
                    categoryDao = categoryDao,
                    transactionDao = transactionDao,
                    subscriptionKeywords = keywordSource,
                ),
                transactionRunner = NoOpTransactionRunner,
                categoryPrompt = object : CategoryPrompt {
                    override fun ask(transaction: TransactionEntity) {
                        asked += transaction
                    }

                    override fun dismiss(transactionId: Long) = Unit
                },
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
        assertEquals(FinancialSmsProcessor.UNCATEGORIZED, stored.category)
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

    private val bankElectricityBill = BANK_BILL.replace("EXAMPLE SERVICES", "KPLC PREPAID")

    @Test
    fun aKnownMerchantIsCategorisedWithoutReviewForMpesaBankAndCardPayments() {
        deliver(PAYBILL_EXAMPLE.replace("Example Utility", "KPLC PREPAID"))
        deliver(bankElectricityBill, sender = "COOPBANK")
        deliver(cardNotice(merchant = "UBER *TRIP"), sender = "COOPBANK")

        assertEquals(
            listOf("Bills and utilities", "Bills and utilities", "Transport"),
            transactionDao.rows.map { it.category },
        )
        assertTrue(transactionDao.rows.none { it.needsReview })
    }

    @Test
    fun aRecipientRuleAndASubscriptionKeywordBothWinOverABuiltInKeyword() {
        keywordSource.keywords = listOf("KPLC")
        deliver(bankElectricityBill, sender = "COOPBANK")
        assertEquals("Subscriptions", transactionDao.rows.last().category)

        addRule("KPLC PREPAID", "Food")
        deliver(PAYBILL_EXAMPLE.replace("Example Utility", "KPLC PREPAID"))
        assertEquals("Food", transactionDao.rows.last().category)
    }

    @Test
    fun aMonthlyBillFromAKnownMerchantIsNotMistakenForASubscription() {
        seedPreviousPayment(merchantKey = "KPLC PREPAID", amount = 123_400L, date = monthBeforeBill)

        deliver(bankElectricityBill, sender = "COOPBANK")

        assertEquals("Bills and utilities", transactionDao.rows.last().category)
        assertFalse(transactionDao.rows.last().needsReview)
    }

    @Test
    fun aPersonOrABillAccountThatSharesABrandNameIsNotMatched() {
        deliver(PERSON_SEND.replace("JOHN DOE", "JOHN BOLT"))
        deliver(PAYBILL_EXAMPLE.replace("for account 123456", "for account UBER"))

        assertEquals(
            listOf("Uncategorized", "Uncategorized"),
            transactionDao.rows.map { it.category },
        )
        assertTrue(transactionDao.rows.all { it.needsReview })
    }

    @Test
    fun aKeywordWhoseCategoryWasRemovedFallsBackToReview() {
        categoryDao = FakeCategoryDao(SEEDED_CATEGORIES - "Bills and utilities")

        deliver(PAYBILL_EXAMPLE.replace("Example Utility", "KPLC PREPAID"))

        assertEquals("Uncategorized", transactionDao.rows.single().category)
        assertTrue(transactionDao.rows.single().needsReview)
    }

    @Test
    fun aTransactionWithoutACategoryIsAskedAboutOnce() {
        deliver(PERSON_SEND)
        deliver(PERSON_SEND)
        deliver(BANK_BILL, sender = "COOPBANK")
        deliver(cardNotice(), sender = "COOPBANK")
        deliver(cardNotice(), sender = "COOPBANK")

        assertEquals(transactionDao.rows.map { it.id }, asked.map { it.id })
        assertEquals(3, asked.size)
    }

    @Test
    fun everyKindOfTransactionFromEverySourceIsAskedAboutWhenItHasNoCategory() {
        // With no other category available, nothing can be categorised automatically.
        categoryDao = FakeCategoryDao(listOf("Uncategorized"))

        deliver(PERSON_SEND)
        deliver("TGH5ABC34B Confirmed. Ksh1,250.00 paid to EXAMPLE SHOP. On 5/10/26 at 2:05 PM.")
        deliver(PAYBILL_EXAMPLE)
        deliver("MPE7QRS56D Confirmed. You have received Ksh3,500.00 from JANE DOE 0712345670 on 7/10/26 at 10:15 AM.")
        deliver("BNK1REV23K Confirmed. You have received Ksh10,000.00 from EQUITY BANK on 7/10/26 at 10:15 AM.")
        deliver("DEP4CSH67G Confirmed. Give Ksh1,500.00 cash to AGENT EXAMPLE on 10/10/26 at 11:00 AM.")
        deliver(AIRTIME)
        deliver(WITHDRAWAL)
        deliver(FULIZA_FEE)
        deliver(FULIZA_REPAYMENT)
        deliver(MPESA_TO_BANK.replace("QGH4XYZ12A", "QGH4XYZ12B"))
        deliver("UNK1234567 Confirmed. Ksh75.00 paid using a new service.")
        deliver(BANK_TO_MPESA, sender = "COOPBANK")
        deliver(BANK_BILL, sender = "COOPBANK")
        deliver(cardNotice(), sender = "COOPBANK")
        deliver(ZIIDI_INVESTED, sender = "ZIIDI")
        deliver(ZIIDI_WITHDRAWN, sender = "ZIIDI")

        // A reversal changes an existing transaction instead of adding one.
        assertEquals(
            MessageTypes.all - MessageTypes.REVERSAL,
            transactionDao.rows.map { it.messageType }.toSet(),
        )
        assertEquals(17, transactionDao.rows.size)
        assertEquals(transactionDao.rows.map { it.id }, asked.map { it.id })
    }

    @Test
    fun moneyReceivedWithoutACategoryIsAskedAbout() {
        deliver(
            "QGH4XYZ12C Confirmed. You have received Ksh500.00 from JANE DOE 0712345670 " +
                "on 5/10/26 at 2:15 PM. New M-PESA balance is Ksh1,000.00.",
        )

        assertEquals(TransactionType.INCOME, asked.single().type)
    }

    @Test
    fun aTransactionWithAKnownCategoryIsNotAskedAbout() {
        deliver(AIRTIME)
        deliver(WITHDRAWAL)
        deliver(MPESA_TO_BANK)
        deliver(bankElectricityBill, sender = "COOPBANK")
        addRule("JOHN DOE 0712345678", "Food")
        deliver(PERSON_SEND)

        assertEquals(5, transactionDao.rows.size)
        assertEquals(emptyList<TransactionEntity>(), asked)
    }

    @Test
    fun aPaymentWhoseReversalArrivedFirstIsNotAskedAbout() {
        deliver(REVERSAL)
        deliver(PERSON_SEND)

        assertTrue(transactionDao.rows.single().isReversed)
        assertEquals(emptyList<TransactionEntity>(), asked)
    }

    private fun addRule(name: String, category: String, isOwnAccount: Boolean = false) = runBlocking {
        recipientRuleDao.insert(
            RecipientRuleEntity.create(
                recipientName = name,
                category = category,
                isOwnAccount = isOwnAccount,
            ),
        )
    }

    @Test
    fun moneyToAndFromAnOwnAccountIsATransferFromEverySourceWithoutAQuestion() {
        addRule("JOHN DOE 0712345678", "Self transfer", isOwnAccount = true)
        addRule("Example Utility", "Self transfer", isOwnAccount = true)
        addRule("EXAMPLE SERVICES", "Bank transfer", isOwnAccount = true)

        deliver(PERSON_SEND)
        deliver(
            "QGH4XYZ12C Confirmed. You have received Ksh500.00 from JOHN DOE 0712345678 " +
                "on 5/10/26 at 2:15 PM. New M-PESA balance is Ksh1,000.00.",
        )
        deliver(PAYBILL_EXAMPLE)
        deliver(BANK_BILL, sender = "COOPBANK")

        assertEquals(4, transactionDao.rows.size)
        assertTrue(transactionDao.rows.all { it.type == TransactionType.TRANSFER })
        assertTrue(transactionDao.rows.none { it.needsReview })
        assertEquals(
            listOf("Self transfer", "Self transfer", "Self transfer", "Bank transfer"),
            transactionDao.rows.map { it.category },
        )
        assertEquals(emptyList<TransactionEntity>(), asked)
        // The fee is still money spent.
        assertEquals(1_300L, transactionDao.rows.first().expenseContributionCents())
    }

    @Test
    fun anOwnAccountDoesNotAffectSomeoneElseWithTheSameName() {
        addRule("JOHN DOE 0712345678", "Uncategorized", isOwnAccount = true)

        deliver(PERSON_SEND.replace("0712345678", "0712345679"))

        assertEquals(TransactionType.EXPENSE, transactionDao.rows.single().type)
        assertEquals(1, asked.size)
    }

    @Test
    fun anMpesaRuleIgnoresPunctuationAndCase() {
        addRule("John-Doe 0712345678", "Food")
        // Another person with the same name has another number, so this rule is not for them.
        deliver(PERSON_SEND.replace("0712345678", "0712345679"))
        assertEquals("Uncategorized", transactionDao.rows.single().category)

        deliver(PERSON_SEND.replace("QGH4XYZ12A", "QGH4XYZ12B"))

        assertEquals("Food", transactionDao.rows.last().category)
    }

    @Test
    fun aRuleForOnePaybillAccountWinsOverTheRuleForTheWholeService() {
        deliver(PAYBILL_EXAMPLE)
        val recipient = transactionDao.rows.single().recipient!!
        assertEquals("Uncategorized", transactionDao.rows.single().category)

        addRule("Example Utility", "Cash")
        deliver(PAYBILL_EXAMPLE.replace("RKT8LMN90C", "RKT8LMN90D"))
        assertEquals("Cash", transactionDao.rows.last().category)

        addRule(recipient, "Food")
        deliver(PAYBILL_EXAMPLE.replace("RKT8LMN90C", "RKT8LMN90E"))
        assertEquals("Food", transactionDao.rows.last().category)
    }

    @Test
    fun paybillToASafaricomServiceIsCategorisedAsAirtime() {
        deliver(PAYBILL_SAFARICOM)

        assertEquals("Airtime and data", transactionDao.rows.single().category)
    }

    @Test
    fun removedCategoryFallsBackToUncategorizedAndNeedsReview() {
        categoryDao = FakeCategoryDao(listOf(FinancialSmsProcessor.UNCATEGORIZED))

        deliver(WITHDRAWAL)

        val stored = transactionDao.rows.single()
        assertEquals(FinancialSmsProcessor.UNCATEGORIZED, stored.category)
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
    fun aMessageFromAnotherSenderIsParsedAsABankMessageNotAsMpesa() {
        // The same body from a bank sender is no longer treated as an M-Pesa notice: it is not a
        // supported bank template, so it becomes a review record instead of a transaction.
        deliver(PERSON_SEND, sender = "BANK")

        assertTrue(transactionDao.rows.isEmpty())
        assertEquals(
            ReviewReason.BANK_UNRECOGNIZED_FINANCIAL,
            reviewRecordDao.rows.single().reason,
        )
        assertTrue(pendingReversalDao.rows.isEmpty())
    }

    @Test
    fun conversationalBankMessageIsDiscarded() {
        deliver("Your statement is ready to view in the app.", sender = "COOPBANK")

        assertTrue(transactionDao.rows.isEmpty())
        assertTrue(reviewRecordDao.rows.isEmpty())
    }

    @Test
    fun plainConversationFromAnAllowedSenderIsDiscarded() {
        deliver("See you at 6pm.", sender = "MPESA")

        assertTrue(transactionDao.rows.isEmpty())
        assertTrue(reviewRecordDao.rows.isEmpty())
    }

    // ---------------------------------------------------------------------------------------------
    // Stage 7: M-Pesa to bank, reconciliation and duplicate prevention
    // ---------------------------------------------------------------------------------------------

    @Test
    fun mpesaToBankIsStoredAsABankTransferThatNeverCountsAsSpending() {
        deliver(MPESA_TO_BANK)

        val stored = transactionDao.rows.single()
        assertEquals(MessageTypes.BANK_TRANSFER, stored.messageType)
        assertEquals(TransactionType.TRANSFER, stored.type)
        assertEquals("Bank transfer", stored.category)
        assertEquals(5_000L, stored.amount)
        assertEquals(0L, stored.feeAmountCents)
        // A transfer contributes no principal, so it cannot inflate expenses or income.
        assertEquals(0L, stored.expenseContributionCents())
        assertFalse(stored.needsReview)
        // The masked account number is not part of the stored record.
        assertFalse(stored.recipient!!.contains("0110"))
    }

    @Test
    fun aBankConfirmationAfterTheMpesaNoticeAddsNoSecondTransaction() {
        deliver(MPESA_TO_BANK)
        val original = transactionDao.rows.single()

        deliver(BANK_CONFIRMATION, sender = "COOPBANK")

        assertEquals(1, transactionDao.rows.size)
        val stored = transactionDao.rows.single()
        assertEquals(original.id, stored.id)
        assertEquals(5_000L, stored.amount)
        // The message carried no bank reference, so nothing is invented for it.
        assertTrue(referenceDao.rows.isEmpty())
        assertTrue(pendingReferenceDao.rows.isEmpty())
    }

    @Test
    fun aBankConfirmationWithItsOwnReferenceAttachesItToTheExistingTransaction() {
        deliver(MPESA_TO_BANK)
        val original = transactionDao.rows.single()

        deliver(BANK_CONFIRMATION_WITH_BANK_REF, sender = "COOPBANK")

        assertEquals(1, transactionDao.rows.size)
        val attached = referenceDao.rows.single()
        assertEquals(ReferenceTypes.BANK, attached.referenceType)
        assertEquals("AC64A76BC529", attached.referenceValue)
        assertEquals(original.id, attached.transactionId)
    }

    @Test
    fun aBankConfirmationThatArrivesFirstIsHeldAndReconciledWhenMpesaArrives() {
        deliver(BANK_CONFIRMATION, sender = "COOPBANK")

        // No transaction and no fabricated second movement while the primary is missing.
        assertTrue(transactionDao.rows.isEmpty())
        assertEquals(1, pendingReferenceDao.rows.size)
        assertEquals("QGH4XYZ12A", pendingReferenceDao.rows.single().referenceValue)

        deliver(MPESA_TO_BANK)

        assertEquals(1, transactionDao.rows.size)
        assertTrue(pendingReferenceDao.rows.isEmpty())
        // The held confirmation is consumed rather than left behind.
        assertTrue(pendingReferenceDao.rows.isEmpty())
    }

    @Test
    fun aConfirmationThatDisagreesOnTheAmountCreatesAReviewRecordAndKeepsTheTransaction() {
        deliver(MPESA_TO_BANK)
        val original = transactionDao.rows.single()

        // Same reference, different money: never merged silently.
        deliver(BANK_CONFIRMATION_OTHER_AMOUNT, sender = "COOPBANK")

        assertEquals(1, transactionDao.rows.size)
        assertEquals(original.amount, transactionDao.rows.single().amount)
        assertEquals(original.id, transactionDao.rows.single().id)
        val review = reviewRecordDao.rows.single()
        assertEquals(ReviewReason.REFERENCE_CONFLICT, review.reason)
        assertEquals("QGH4XYZ12A", review.transactionCode)
    }

    @Test
    fun aConfirmationForAnUnknownReferenceNeverCreatesMoney() {
        deliver(BANK_CONFIRMATION, sender = "COOPBANK")
        deliver(BANK_CONFIRMATION, sender = "COOPBANK")

        assertTrue(transactionDao.rows.isEmpty())
        // Repeated delivery collapses onto a single pending row.
        assertEquals(1, pendingReferenceDao.rows.size)
    }

    @Test
    fun bankToAnotherPersonsMpesaIsAnExpenseWithBothReferencesAndNeedsReview() {
        deliver(BANK_TO_MPESA, sender = "COOPBANK")

        val stored = transactionDao.rows.single()
        assertEquals(TransactionType.EXPENSE, stored.type)
        assertEquals(TransactionSource.BANK, stored.source)
        assertEquals(MessageTypes.BANK_MPESA_PAYMENT, stored.messageType)
        assertEquals(5_000L, stored.amount)
        assertEquals("Uncategorized", stored.category)
        assertTrue(stored.needsReview)
        // A masked recipient is stored safely and the amount is still booked as spending.
        assertEquals("M-Pesa recipient", stored.recipient)
        assertEquals(5_000L, stored.expenseContributionCents())
        assertEquals(
            setOf(ReferenceTypes.BANK, ReferenceTypes.MPESA),
            referenceDao.rows.map { it.referenceType }.toSet(),
        )
    }

    @Test
    fun aRecipientRuleCategorisesABankPaymentAndClearsTheReviewFlag() {
        runBlocking {
            recipientRuleDao.insert(
                RecipientRuleEntity.create(
                    recipientName = "EXAMPLE SERVICES",
                    category = "Bills and utilities",
                ),
            )
        }

        deliver(BANK_BILL, sender = "COOPBANK")

        val stored = transactionDao.rows.single()
        assertEquals("Bills and utilities", stored.category)
        assertFalse(stored.needsReview)
        assertEquals("EXAMPLE SERVICES", stored.merchantKey)
    }

    @Test
    fun aSavedRecipientRuleOverridesASubscriptionKeyword() {
        keywordSource.keywords = listOf("EXAMPLE")
        runBlocking {
            recipientRuleDao.insert(
                RecipientRuleEntity.create(
                    recipientName = "EXAMPLE SERVICES",
                    category = "Bills and utilities",
                ),
            )
        }

        deliver(BANK_BILL, sender = "COOPBANK")

        assertEquals("Bills and utilities", transactionDao.rows.single().category)
    }

    @Test
    fun aSubscriptionKeywordCategorisesABankPaymentWithoutReview() {
        keywordSource.keywords = listOf("EXAMPLE")

        deliver(BANK_BILL, sender = "COOPBANK")

        val stored = transactionDao.rows.single()
        assertEquals("Subscriptions", stored.category)
        assertFalse(stored.needsReview)
    }

    @Test
    fun aRecipientRuleMatchesAMerchantThatTheBankPunctuatesDifferently() {
        keywordSource.keywords = listOf("EXAMPLE")
        runBlocking {
            recipientRuleDao.insert(
                RecipientRuleEntity.create(
                    recipientName = "Example-Services",
                    category = "Bills and utilities",
                ),
            )
        }

        deliver(BANK_BILL, sender = "COOPBANK")

        val stored = transactionDao.rows.single()
        assertEquals("Bills and utilities", stored.category)
        assertFalse(stored.needsReview)
    }

    @Test
    fun aKeywordMatchWithoutASubscriptionsCategoryFallsBackToReview() {
        keywordSource.keywords = listOf("EXAMPLE")
        categoryDao = FakeCategoryDao(SEEDED_CATEGORIES - "Subscriptions")

        deliver(BANK_BILL, sender = "COOPBANK")

        val stored = transactionDao.rows.single()
        assertEquals("Uncategorized", stored.category)
        assertTrue(stored.needsReview)
    }

    /** The bill template is dated 19 November 2026 at 10:15 Nairobi time. */
    private val billAt: Long = LocalDateTime.of(2026, 11, 19, 10, 15)
        .atZone(nairobi).toInstant().toEpochMilli()

    /** Inside the monthly window, so only the rule under test can reject the match. */
    private val monthBeforeBill: Long = billAt - 30L * 86_400_000L

    @Test
    fun aPaymentThirtyDaysAfterASimilarOneIsAPossibleSubscriptionThatRequiresReview() {
        seedPreviousPayment(
            merchantKey = "EXAMPLE SERVICES",
            amount = 123_400L,
            date = billAt - 30L * 86_400_000L,
        )

        deliver(BANK_BILL, sender = "COOPBANK")

        val stored = transactionDao.rows.last()
        assertEquals("Subscriptions", stored.category)
        assertTrue(stored.needsReview)
        assertEquals(2, transactionDao.rows.size)
    }

    @Test
    fun aPaymentOutsideTheRecurrenceWindowsIsNotASubscription() {
        // 45 days earlier: neither the monthly nor the yearly window applies.
        seedPreviousPayment(
            merchantKey = "EXAMPLE SERVICES",
            amount = 123_400L,
            date = billAt - 45L * 86_400_000L,
        )

        deliver(BANK_BILL, sender = "COOPBANK")

        assertEquals("Uncategorized", transactionDao.rows.last().category)
        assertTrue(transactionDao.rows.last().needsReview)
    }

    @Test
    fun aPaymentAFullYearEarlierIsInTheYearlyWindow() {
        seedPreviousPayment(
            merchantKey = "EXAMPLE SERVICES",
            amount = 123_400L,
            date = billAt - 365L * 86_400_000L,
        )

        deliver(BANK_BILL, sender = "COOPBANK")

        assertEquals("Subscriptions", transactionDao.rows.last().category)
        assertTrue(transactionDao.rows.last().needsReview)
    }

    @Test
    fun aPaymentThatDiffersByMoreThanTwentyPercentIsNotARecurrence() {
        seedPreviousPayment(merchantKey = "EXAMPLE SERVICES", amount = 60_000L, date = monthBeforeBill)

        deliver(BANK_BILL, sender = "COOPBANK")

        assertEquals("Uncategorized", transactionDao.rows.last().category)
    }

    @Test
    fun differentCurrenciesNeverQualifyAsARecurrence() {
        seedPreviousPayment(
            merchantKey = "EXAMPLE SERVICES",
            amount = 123_400L,
            date = monthBeforeBill,
            currency = "USD",
        )

        deliver(BANK_BILL, sender = "COOPBANK")

        assertEquals("Uncategorized", transactionDao.rows.last().category)
    }

    @Test
    fun aReversedEarlierPaymentIsNotEvidenceOfASubscription() {
        seedPreviousPayment(
            merchantKey = "EXAMPLE SERVICES",
            amount = 123_400L,
            date = monthBeforeBill,
            reversed = true,
        )

        deliver(BANK_BILL, sender = "COOPBANK")

        assertEquals("Uncategorized", transactionDao.rows.last().category)
    }

    // ---------------------------------------------------------------------------------------------
    // Card payments
    // ---------------------------------------------------------------------------------------------

    private fun cardNotice(
        merchant: String = "EXAMPLE* CLOUD SUB>+10000000000 US",
        amount: String = "USD 23.2",
        date: String = "15-OCT-2026 19:14:33",
        outcome: String = "Was Successful",
    ) = "Never Share your Card details with anyone. \nDear **, Card PAYMENT transaction dated " +
        "$date of $amount  $merchant $outcome.Enquiries +254700000000."

    @Test
    fun aCardPaymentKeepsItsCurrencyAndAnUnknownMerchantNeedsReview() {
        deliver(cardNotice(), sender = "COOPBANK")

        val stored = transactionDao.rows.single()
        assertEquals(2_320L, stored.amount)
        assertEquals("USD", stored.currency)
        assertEquals(MessageTypes.CARD_PAYMENT, stored.messageType)
        assertEquals(TransactionType.EXPENSE, stored.type)
        assertEquals(TransactionSource.BANK, stored.source)
        assertEquals("EXAMPLE* CLOUD SUB", stored.recipient)
        assertEquals("Uncategorized", stored.category)
        assertTrue(stored.needsReview)
    }

    @Test
    fun aDefaultKeywordCategorisesACardPaymentDespiteItsOrderNumber() {
        keywordSource.keywords = listOf("GoDaddy")

        deliver(cardNotice(merchant = "GODADDY#1000000001>480-0000000 US"), sender = "COOPBANK")

        val stored = transactionDao.rows.single()
        assertEquals("Subscriptions", stored.category)
        assertFalse(stored.needsReview)
        assertEquals("GODADDY", stored.merchantKey)
    }

    @Test
    fun anUnsuccessfulCardPaymentLeavesNoTrace() {
        deliver(cardNotice(outcome = "Was Unsuccessful"), sender = "COOPBANK")
        deliver(
            "Purchase of KES 560.00 from Example Video>City  at 13-Dec-2026 13:02:03 was " +
                "unsuccessful. Your available balance is KES 100.00.",
            sender = "COOPBANK",
        )

        assertTrue(transactionDao.rows.isEmpty())
        assertTrue(reviewRecordDao.rows.isEmpty())
    }

    @Test
    fun aRedeliveredCardNoticeIsIgnoredEvenAfterTheUserEditsTheRecord() {
        deliver(cardNotice(), sender = "COOPBANK")
        val edited = transactionDao.rows.single().copy(amount = 9_900L, category = "Food")
        runBlocking { transactionDao.update(edited) }

        deliver(cardNotice(), sender = "COOPBANK")

        assertEquals(listOf(edited), transactionDao.rows.toList())
    }

    @Test
    fun twoCardPaymentsToOneMerchantAtDifferentTimesAreBothKept() {
        deliver(cardNotice(), sender = "COOPBANK")
        deliver(cardNotice(date = "15-OCT-2026 19:14:34"), sender = "COOPBANK")

        assertEquals(2, transactionDao.rows.size)
    }

    @Test
    fun aMonthlyCardPaymentIsAPossibleSubscriptionEvenWhenItsOrderNumberChanges() {
        deliver(cardNotice(merchant = "EXAMPLE#1000000001>X US"), sender = "COOPBANK")
        deliver(
            cardNotice(merchant = "EXAMPLE#1000000002>X US", date = "14-NOV-2026 08:00:00"),
            sender = "COOPBANK",
        )

        val latest = transactionDao.rows.last()
        assertEquals("Subscriptions", latest.category)
        assertTrue(latest.needsReview)
    }

    @Test
    fun aMonthlyCardPaymentInAnotherCurrencyIsNotARecurrence() {
        deliver(cardNotice(amount = "USD 23.20"), sender = "COOPBANK")
        deliver(cardNotice(amount = "EUR 23.20", date = "14-NOV-2026 08:00:00"), sender = "COOPBANK")

        assertEquals("Uncategorized", transactionDao.rows.last().category)
    }

    @Test
    fun aBillPaymentIsNotEvidenceForACardRecurrence() {
        seedPreviousPayment(
            merchantKey = "EXAMPLE CLOUD SUB",
            amount = 2_320L,
            date = LocalDateTime.of(2026, 9, 15, 19, 14).atZone(nairobi).toInstant().toEpochMilli(),
            currency = "USD",
            messageType = MessageTypes.BANK_BILL_PAYMENT,
        )

        deliver(cardNotice(), sender = "COOPBANK")

        assertEquals("Uncategorized", transactionDao.rows.last().category)
    }

    @Test
    fun aRepeatedBankMessageDoesNotCreateASecondRecord() {
        deliver(BANK_BILL, sender = "COOPBANK")
        deliver(BANK_BILL, sender = "COOPBANK")

        assertEquals(1, transactionDao.rows.size)
    }

    @Test
    fun aRepeatedBankMessageNeverOverwritesAUserCorrection() {
        deliver(BANK_BILL, sender = "COOPBANK")
        val stored = transactionDao.rows.single()
        runBlocking {
            transactionDao.update(stored.copy(category = "Bills and utilities", needsReview = false))
        }

        deliver(BANK_BILL, sender = "COOPBANK")

        val after = transactionDao.rows.single()
        assertEquals(stored.id, after.id)
        assertEquals("Bills and utilities", after.category)
        assertFalse(after.needsReview)
    }

    // ---------------------------------------------------------------------------------------------
    // Stage 7: Ziidi
    // ---------------------------------------------------------------------------------------------

    @Test
    fun aZiidiMpesaNoticeAndItsConfirmationProduceOneTransaction() {
        deliver(MPESA_TO_ZIIDI)
        deliver(ZIIDI_INVESTED, sender = "ZIIDI")

        val stored = transactionDao.rows.single()
        assertEquals(TransactionType.TRANSFER, stored.type)
        assertEquals("Ziidi investment", stored.category)
        assertEquals(140_000L, stored.amount)
        assertEquals(0L, stored.expenseContributionCents())
    }

    @Test
    fun aZiidiConfirmationArrivingFirstStillProducesOneTransaction() {
        deliver(ZIIDI_INVESTED, sender = "ZIIDI")
        assertEquals(1, transactionDao.rows.size)
        assertEquals(TransactionSource.ZIIDI, transactionDao.rows.single().source)

        deliver(MPESA_TO_ZIIDI)

        // The later M-Pesa notice is recognised as the same event and adds nothing.
        assertEquals(1, transactionDao.rows.size)
        assertEquals(140_000L, transactionDao.rows.single().amount)
    }

    @Test
    fun aRepeatedZiidiConfirmationDoesNotDuplicateTheInvestment() {
        deliver(ZIIDI_INVESTED, sender = "ZIIDI")
        deliver(ZIIDI_INVESTED, sender = "ZIIDI")

        assertEquals(1, transactionDao.rows.size)
    }

    @Test
    fun aZiidiWithdrawalIsATransferAndNeverIncome() {
        deliver(ZIIDI_WITHDRAWN, sender = "ZIIDI")

        val stored = transactionDao.rows.single()
        assertEquals(TransactionType.TRANSFER, stored.type)
        assertEquals("Ziidi investment", stored.category)
        assertEquals(10_000L, stored.amount)
        assertEquals(0L, stored.expenseContributionCents())
        assertEquals("ZII9WDRW22", stored.transactionCode)
    }

    @Test
    fun aZiidiWithdrawalReportedByBothSendersIsOneTransferInEitherOrder() {
        val notices = listOf(MPESA_FROM_ZIIDI to "MPESA", ZIIDI_WITHDRAWN_SAME_CODE to "ZIIDI")
        listOf(notices, notices.reversed()).forEach { order ->
            setUp()
            order.forEach { (body, sender) -> deliver(body, sender) }

            val stored = transactionDao.rows.single()
            assertEquals(TransactionType.TRANSFER, stored.type)
            assertEquals(MessageTypes.ZIIDI_WITHDRAWAL, stored.messageType)
            assertEquals("Ziidi investment", stored.category)
            assertEquals(10_000L, stored.amount)
            assertFalse(stored.needsReview)
            assertTrue(reviewRecordDao.rows.isEmpty())
        }
    }

    @Test
    fun theTransactionCostOfAPaymentIsStoredAndCountedAsSpending() {
        deliver(
            "QGH7FEE12K Confirmed. Ksh380.00 sent to J***N  D****OE 071****00 on 24/12/26 at " +
                "8:59 AM. New M-PESA balance is Ksh**.05. Transaction cost, Ksh7.00.  Amount you " +
                "can transact within the day is 499,620.00. See all your balances now " +
                "https://example.com/a",
        )

        val stored = transactionDao.rows.single()
        assertEquals(38_000L, stored.amount)
        assertEquals(700L, stored.feeAmountCents)
        assertEquals(38_700L, stored.expenseContributionCents())
    }

    private fun seedPreviousPayment(
        merchantKey: String,
        amount: Long,
        date: Long,
        currency: String = "KES",
        reversed: Boolean = false,
        messageType: String = MessageTypes.BANK_BILL_PAYMENT,
    ) {
        transactionDao.seed(
            TransactionEntity(
                id = 100L + transactionDao.rows.size,
                amount = amount,
                type = TransactionType.EXPENSE,
                category = "Uncategorized",
                recipient = merchantKey,
                date = date,
                source = TransactionSource.BANK,
                description = "",
                createdTimestamp = date,
                currency = currency,
                merchantKey = merchantKey,
                messageType = messageType,
                status = if (reversed) {
                    com.xyrospace.expensetracker.data.model.TransactionStatus.REVERSED
                } else {
                    com.xyrospace.expensetracker.data.model.TransactionStatus.ACTIVE
                },
                reversedAt = if (reversed) date else null,
            ),
        )
    }

    companion object {
        private val SEEDED_CATEGORIES = listOf(
            "Uncategorized",
            "Food",
            "Transport",
            "Family and people",
            "Airtime and data",
            "Cash",
            "Fees and charges",
            "Fuliza repayment",
            "Bank transfer",
            "Ziidi investment",
            "Subscriptions",
            "Bills and utilities",
            "Self transfer",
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

        private const val PAYBILL_EXAMPLE =
            "RKT8LMN90C Confirmed. Ksh2,000.00 sent to Example Utility for account " +
                "123456. On 6/10/26 at 9:30 AM."

        private const val FULIZA_FEE =
            "FLZ9FEE01H Confirmed. Fuliza M-PESA amount is Ksh300.00. Fee charged Ksh5.00."

        private const val FULIZA_REPAYMENT =
            "FLZ2PAY34J Confirmed. Ksh200.00 from your M-PESA has been used to partially pay " +
                "your outstanding Fuliza M-PESA."

        private const val REVERSAL =
            "Reversal of transaction QGH4XYZ12A has been successfully reversed. Ksh500.00 " +
                "has been reversed back to your M-PESA account."

        private const val MPESA_TO_BANK =
            "QGH4XYZ12A Confirmed. Ksh50.00 sent to\n" +
                "Co-operative Bank Money Transfer for account\n" +
                "0110***001 on 8/12/26 at 12:45 PM.\n" +
                "New M-PESA balance is Ksh**.\n" +
                "Transaction cost, Ksh0.00.\n" +
                "Amount you can transact within the day is 499,876.00."

        private const val BANK_CONFIRMATION =
            "Dear ****, you have sent Ksh. 50.0 to\n" +
                "***** 01101******001\n" +
                "on 12/12/2026 at 12:45:57.\n" +
                "MPESA Ref. QGH4XYZ12A.\n" +
                "Pay bills on MCoopCash App or Dial *667#."

        private const val BANK_CONFIRMATION_WITH_BANK_REF =
            "Dear ****, you have sent Ksh. 50.0 to\n" +
                "***** 01101******001\n" +
                "on 12/12/2026 at 12:45:57.\n" +
                "MPESA Ref. QGH4XYZ12A.\n" +
                "Ref:AC64A76BC529:\n" +
                "Pay bills on MCoopCash App or Dial *667#."

        private const val BANK_CONFIRMATION_OTHER_AMOUNT =
            "Dear ****, you have sent Ksh. 75.0 to\n" +
                "***** 01101******001\n" +
                "on 12/12/2026 at 12:45:57.\n" +
                "MPESA Ref. QGH4XYZ12A.\n" +
                "Pay bills on MCoopCash App or Dial *667#."

        private const val BANK_TO_MPESA =
            "Please NEVER share your PIN, PASSWORD, any codes\n" +
                "or CARD details with ANYONE!\n\n" +
                "Ref:AC64A76BC526:\n" +
                "Dear ****,\n" +
                "MPESA transfer of KES 50 to\n" +
                "******-254*****798\n" +
                "at 08-12-2026 12:27 PM was successful.\n" +
                "MPESA Ref:UL8AE5MTP5."

        private const val BANK_BILL =
            "Dear ****, Ksh. 1,234.00 paid to EXAMPLE SERVICES on 19/11/2026 at 10:15:00. " +
                "Ref:AC64A76BC528:"

        private const val MPESA_TO_ZIIDI =
            "ZII4AUTO77 Confirmed. Ksh1,400.00 sent to ZIIDI on 8/12/26 at 1:16 PM. " +
                "New M-PESA balance is Ksh1,000.00. Transaction cost, Ksh0.00."

        private const val MPESA_FROM_ZIIDI =
            "ZII5BACK33 Confirmed.You have received Ksh100.00 from ZIIDI on 24/12/26 8:45 AM. " +
                "New M-PESA balance is Ksh**.05.  See all your balances now https://example.com/a."

        private const val ZIIDI_WITHDRAWN_SAME_CODE =
            "You have successfully withdrawn Ksh. 100.00 of transaction code ZII5BACK33. " +
                "Your ZIIDI balance is Ksh. **.27."

        private const val ZIIDI_INVESTED =
            "You have successfully invested Ksh. 1,400.00 of transaction code " +
                "ZII4AUTO77. Your ZIIDI balance is Ksh. ***.63"

        private const val ZIIDI_WITHDRAWN =
            "You have successfully withdrawn Ksh. 100.00 of transaction code " +
                "ZII9WDRW22. Your ZIIDI balance is Ksh. ***.65."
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

    override suspend fun findByOccurrence(
        messageType: String,
        merchantKey: String,
        currency: String,
        date: Long,
    ): TransactionEntity? = rows.firstOrNull {
        it.messageType == messageType &&
            it.merchantKey == merchantKey &&
            it.currency == currency &&
            it.date == date
    }

    override suspend fun getActiveExpenseHistoryByMerchant(
        merchantKey: String,
        messageType: String,
    ): List<TransactionEntity> =
        rows.filter {
            it.merchantKey == merchantKey &&
                it.messageType == messageType &&
                it.type == TransactionType.EXPENSE &&
                it.status == TransactionStatus.ACTIVE
        }.sortedByDescending { it.date }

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

/** Runs each unit of work inline: a JVM test has no SQLite transaction to open. */
private object NoOpTransactionRunner : TransactionRunner {
    override suspend fun <T> run(block: suspend () -> T): T = block()
}

private class FakeSubscriptionKeywordSource(
    var keywords: List<String> = emptyList(),
) : SubscriptionKeywordSource {
    override suspend fun currentKeywords(): List<String> = keywords
}

private class FakeTransactionReferenceDao : TransactionReferenceDao {
    val rows = mutableListOf<TransactionReferenceEntity>()
    private var nextId = 1L

    override suspend fun insertIfAbsent(reference: TransactionReferenceEntity): Long {
        val duplicate = rows.any {
            it.referenceType == reference.referenceType &&
                it.normalizedValue == reference.normalizedValue
        }
        if (duplicate) return -1L
        val id = nextId++
        rows += reference.copy(id = id)
        return id
    }

    override suspend fun find(type: String, normalizedValue: String): TransactionReferenceEntity? =
        rows.firstOrNull { it.referenceType == type && it.normalizedValue == normalizedValue }

    override suspend fun findTransactionId(type: String, normalizedValue: String): Long? =
        rows.firstOrNull { it.referenceType == type && it.normalizedValue == normalizedValue }
            ?.transactionId

    override suspend fun getForTransaction(transactionId: Long): List<TransactionReferenceEntity> =
        rows.filter { it.transactionId == transactionId }

    override fun observeForTransaction(transactionId: Long): Flow<List<TransactionReferenceEntity>> =
        flowOf(rows.filter { it.transactionId == transactionId })

    override suspend fun count(): Int = rows.size
}

private class FakePendingReferenceDao : PendingReferenceDao {
    val rows = mutableListOf<PendingReferenceEntity>()
    private var nextId = 1L

    override suspend fun insertIfAbsent(reference: PendingReferenceEntity): Long {
        val duplicate = rows.any {
            it.referenceType == reference.referenceType &&
                it.normalizedValue == reference.normalizedValue
        }
        if (duplicate) return -1L
        val id = nextId++
        rows += reference.copy(id = id)
        return id
    }

    override suspend fun find(type: String, normalizedValue: String): PendingReferenceEntity? =
        rows.firstOrNull { it.referenceType == type && it.normalizedValue == normalizedValue }

    override suspend fun delete(type: String, normalizedValue: String): Int =
        if (rows.removeAll { it.referenceType == type && it.normalizedValue == normalizedValue }) 1 else 0

    override suspend fun getAll(): List<PendingReferenceEntity> = rows.toList()

    override suspend fun count(): Int = rows.size
}
