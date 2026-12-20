package com.xyrospace.expensetracker.ui

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xyrospace.expensetracker.data.local.CategorySeedCallback
import com.xyrospace.expensetracker.data.local.ExpenseTrackerDatabase
import com.xyrospace.expensetracker.data.local.RecipientRuleDao
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.data.local.RoomTransactionRunner
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.data.preferences.CurrencyRepository
import com.xyrospace.expensetracker.data.preferences.SmsPreferencesRepository
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywordRepository
import com.xyrospace.expensetracker.data.repository.CategoryRepository
import com.xyrospace.expensetracker.data.repository.RecipientRuleRepository
import com.xyrospace.expensetracker.data.repository.TransactionRepository
import com.xyrospace.expensetracker.notifications.CategoryNotifier
import com.xyrospace.expensetracker.notifications.CategoryPrompt
import com.xyrospace.expensetracker.sms.SmsPermissionManager
import com.xyrospace.expensetracker.ui.settings.SettingsUiState
import com.xyrospace.expensetracker.ui.settings.SettingsViewModel
import com.xyrospace.expensetracker.ui.transactions.AddTransactionViewModel
import com.xyrospace.expensetracker.ui.transactions.RuleQuestion
import com.xyrospace.expensetracker.ui.transactions.TransactionFormState
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Saving rules through the real view models and database, without showing any screen. */
@RunWith(AndroidJUnit4::class)
class RecipientRuleFlowTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferencesFile = File.createTempFile("rule-flow", ".preferences_pb", context.cacheDir)
    private val dataStore by lazy { PreferenceDataStoreFactory.create(scope = scope) { preferencesFile } }
    private lateinit var database: ExpenseTrackerDatabase
    private lateinit var ruleDao: RecipientRuleDao
    private val dismissed = mutableListOf<Long>()
    private val prompt = object : CategoryPrompt {
        override fun ask(transaction: TransactionEntity) = Unit

        override fun dismiss(transactionId: Long) {
            dismissed += transactionId
        }
    }

    @Before
    fun setUp() {
        preferencesFile.delete()
        database = Room.inMemoryDatabaseBuilder(context, ExpenseTrackerDatabase::class.java)
            .addCallback(CategorySeedCallback())
            .build()
        ruleDao = database.recipientRuleDao()
    }

    @After
    fun tearDown() {
        scope.cancel()
        database.close()
        preferencesFile.delete()
    }

    private suspend fun insertCardPayment(): Long = database.transactionDao().insert(
        TransactionEntity(
            amount = 2_320L,
            type = TransactionType.EXPENSE,
            category = "Uncategorized",
            recipient = "EXAMPLE* CLOUD",
            date = 1_000L,
            source = TransactionSource.BANK,
            needsReview = true,
            createdTimestamp = 1_000L,
            messageType = MessageTypes.CARD_PAYMENT,
            currency = "USD",
            merchantKey = "EXAMPLE CLOUD",
        ),
    )

    private suspend fun editor(id: Long): AddTransactionViewModel {
        val viewModel = AddTransactionViewModel(
            TransactionRepository(database.transactionDao()),
            CategoryRepository(database.categoryDao()),
            RecipientRuleRepository(ruleDao),
            RoomTransactionRunner(database),
            prompt,
            CurrencyRepository(dataStore),
            SavedStateHandle(mapOf(AddTransactionViewModel.TRANSACTION_ID_ARG to id)),
        )
        viewModel.await { it.existing != null && it.categories.isNotEmpty() }
        return viewModel
    }

    private suspend fun AddTransactionViewModel.await(condition: (TransactionFormState) -> Boolean) =
        withTimeout(5_000) { uiState.first(condition) }

    private suspend fun SettingsViewModel.await(condition: (SettingsUiState) -> Boolean) =
        withTimeout(5_000) { uiState.first(condition) }

    @Test
    fun applyingToAllPaymentsSavesTheTransactionAndItsRule() = runBlocking {
        val id = insertCardPayment()
        val editor = editor(id)
        editor.onCategoryChange("Subscriptions")
        editor.onRecipientChange("My cloud")
        editor.save()
        editor.await { it.isAskingAboutRule && !it.isSaving }
        // Nothing is stored before the question is answered.
        assertEquals("Uncategorized", database.transactionDao().getById(id)!!.category)
        editor.onRuleAnswer(applyToAll = true)
        editor.await { it.isSaved }

        val stored = database.transactionDao().getById(id)!!
        assertEquals("Subscriptions", stored.category)
        assertEquals("My cloud", stored.recipient)
        assertEquals("USD", stored.currency)
        assertFalse(stored.needsReview)
        // The rule carries the name the next message will use, not the nickname.
        val rule = ruleDao.getAll().single()
        assertEquals("EXAMPLE* CLOUD", rule.recipientName)
        assertEquals("Subscriptions", rule.category)
    }

    @Test
    fun applyingToOnlyThisPaymentSavesNoRule() = runBlocking {
        val id = insertCardPayment()
        val editor = editor(id)
        editor.onCategoryChange("Food")
        editor.save()
        editor.await { it.isAskingAboutRule }
        editor.onRuleAnswer(applyToAll = false)
        editor.await { it.isSaved }

        assertEquals("Food", database.transactionDao().getById(id)!!.category)
        assertEquals(listOf(id), dismissed)
        assertTrue(ruleDao.getAll().isEmpty())
    }

    private suspend fun totals() = database.transactionDao()
        .observeMonthlyAmountsByTypeAndCategory(0L, 10_000L).first()
        .associate { (it.type to it.category) to it.amount }

    @Test
    fun markingATransferTakesTheAmountButNotTheFeeOutOfTheTotalsAndCanBeUndone() = runBlocking {
        val id = insertCardPayment()
        val dao = database.transactionDao()
        val payment = dao.getById(id)!!.copy(feeAmountCents = 1_300L)
        dao.update(payment)
        val spending = mapOf(
            ("expense" to "Uncategorized") to 2_320L,
            ("expense" to "Fees and charges") to 1_300L,
        )
        assertEquals(spending, totals())

        val editor = editor(id)
        editor.onTypeChange(TransactionType.TRANSFER)
        editor.save()
        assertEquals(
            RuleQuestion.OWN_ACCOUNT,
            editor.await { it.isSaved || it.isAskingAboutRule }.ruleQuestion,
        )
        editor.onRuleAnswer(applyToAll = false)
        editor.await { it.isSaved }
        assertTrue(ruleDao.getAll().isEmpty())
        assertEquals(
            payment.copy(
                type = TransactionType.TRANSFER,
                category = "Self transfer",
                needsReview = false,
            ),
            dao.getById(id),
        )
        assertEquals(mapOf(("expense" to "Fees and charges") to 1_300L), totals())
        assertEquals(listOf(id), dismissed)

        val undo = editor(id)
        undo.onTypeChange(TransactionType.EXPENSE)
        undo.save()
        assertFalse(undo.await { it.isSaved || it.isAskingAboutRule }.isAskingAboutRule)
        assertEquals(payment, dao.getById(id))
        assertEquals(spending, totals())
    }

    @Test
    fun choosingTheSelfTransferCategoryAlsoTakesThePaymentOutOfTheTotals() = runBlocking {
        val id = insertCardPayment()
        val editor = editor(id)
        editor.onCategoryChange("Self transfer")
        editor.save()
        editor.await { it.ruleQuestion == RuleQuestion.OWN_ACCOUNT }
        editor.onRuleAnswer(applyToAll = true)
        editor.await { it.isSaved }

        assertEquals(TransactionType.TRANSFER, database.transactionDao().getById(id)!!.type)
        assertTrue(totals().isEmpty())
        assertTrue(ruleDao.getAll().single().isOwnAccount)
    }

    @Test
    fun anOwnAccountIsRememberedAndCanBeForgottenAgain() = runBlocking {
        val id = insertCardPayment()
        val editor = editor(id)
        editor.onTypeChange(TransactionType.TRANSFER)
        editor.save()
        editor.await { it.ruleQuestion == RuleQuestion.OWN_ACCOUNT }
        editor.onRuleAnswer(applyToAll = true)
        editor.await { it.isSaved }
        val rule = ruleDao.getAll().single()
        assertEquals("EXAMPLE* CLOUD", rule.recipientName)
        assertTrue(rule.isOwnAccount)
        assertEquals("Self transfer", rule.category)

        // Another payment to the same account has nothing left to ask.
        val covered = editor(insertCardPayment())
        covered.onTypeChange(TransactionType.TRANSFER)
        covered.save()
        assertFalse(covered.await { it.isSaved || it.isAskingAboutRule }.isAskingAboutRule)

        val undo = editor(id)
        undo.onTypeChange(TransactionType.EXPENSE)
        undo.save()
        undo.await { it.ruleQuestion == RuleQuestion.NOT_OWN_ACCOUNT }
        undo.onRuleAnswer(applyToAll = true)
        undo.await { it.isSaved }
        assertEquals(TransactionType.EXPENSE, database.transactionDao().getById(id)!!.type)
        assertTrue(ruleDao.getAll().isEmpty())
    }

    @Test
    fun dismissingTheQuestionSavesNothing() = runBlocking {
        val id = insertCardPayment()
        val editor = editor(id)
        editor.onCategoryChange("Food")
        editor.save()
        editor.await { it.isAskingAboutRule }
        editor.dismissRuleQuestion()

        assertTrue(dismissed.isEmpty())
        assertFalse(editor.uiState.value.isSaved)
        assertFalse(editor.uiState.value.isSaving)
        assertEquals("Uncategorized", database.transactionDao().getById(id)!!.category)
        assertTrue(ruleDao.getAll().isEmpty())
    }

    @Test
    fun theQuestionIsSkippedWhenItWouldChangeNothing() = runBlocking {
        // The category was not changed.
        val unchanged = editor(insertCardPayment())
        unchanged.onNoteChange("Team plan")
        unchanged.save()
        assertFalse(unchanged.await { it.isSaved || it.isAskingAboutRule }.isAskingAboutRule)

        // A rule already says the same.
        ruleDao.insert(RecipientRuleEntity.create(recipientName = "Example Cloud", category = "Food"))
        val covered = editor(insertCardPayment())
        covered.onCategoryChange("Food")
        covered.save()
        assertFalse(covered.await { it.isSaved || it.isAskingAboutRule }.isAskingAboutRule)
        assertEquals(1, ruleDao.getAll().size)
    }

    @Test
    fun aRuleThatCannotBeSavedLeavesTheTransactionUnchanged() = runBlocking {
        val id = insertCardPayment()
        val editor = editor(id)
        editor.onCategoryChange("Food")
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER refuse_rules BEFORE INSERT ON recipient_rules " +
                "BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )
        editor.save()
        editor.await { it.isAskingAboutRule }
        editor.onRuleAnswer(applyToAll = true)
        val failed = editor.await { it.errorMessage != null }

        assertFalse(failed.isSaved)
        assertEquals("Uncategorized", database.transactionDao().getById(id)!!.category)
        assertTrue(ruleDao.getAll().isEmpty())
    }

    @Test
    fun settingsAddsEditsRefusesDuplicatesAndRemovesRules() = runBlocking {
        val settings = SettingsViewModel(
            SmsPreferencesRepository(dataStore),
            SmsPermissionManager(context),
            SubscriptionKeywordRepository(dataStore),
            RecipientRuleRepository(ruleDao),
            CategoryRepository(database.categoryDao()),
            CategoryNotifier(context),
        )
        val ready = settings.await { it.ruleCategories.isNotEmpty() }
        assertFalse(ready.ruleCategories.any { it.name == "Uncategorized" })

        settings.onAddRuleClick()
        settings.onRuleNameChange("Naivas")
        settings.confirmRule()
        assertNotNull(settings.await { it.ruleDialog?.errorMessage != null }.ruleDialog)
        settings.onRuleCategoryChange("Food")
        settings.confirmRule()
        val added = settings.await { it.recipientRules.size == 1 && it.ruleDialog == null }

        settings.onEditRuleClick(added.recipientRules.single())
        settings.onRuleCategoryChange("Shopping")
        settings.confirmRule()
        settings.await { it.recipientRules.singleOrNull()?.category == "Shopping" && it.ruleDialog == null }

        settings.onAddRuleClick()
        settings.onRuleNameChange("NAIVAS")
        settings.onRuleCategoryChange("Food")
        settings.confirmRule()
        settings.await { it.ruleDialog?.errorMessage != null }
        settings.dismissRuleDialog()

        // An own account is filed under Self transfer without choosing it.
        settings.onAddRuleClick()
        settings.onRuleNameChange("My second number")
        settings.onRuleOwnAccountChange(true)
        settings.confirmRule()
        val own = settings.await { it.recipientRules.size == 2 && it.ruleDialog == null }
            .recipientRules.single { it.isOwnAccount }
        assertEquals("My second number", own.recipientName)
        assertEquals("Self transfer", own.category)
        // Without the flag the same rule would decide nothing, so a category is required.
        settings.onEditRuleClick(own)
        settings.onRuleOwnAccountChange(false)
        settings.confirmRule()
        settings.await { it.ruleDialog?.errorMessage != null }
        settings.dismissRuleDialog()
        ruleDao.deleteById(own.id)

        val rule: RecipientRuleEntity = ruleDao.getAll().single()
        assertEquals("Shopping", rule.category)
        settings.onRemoveRuleClick(rule)
        settings.confirmRemoveRule()
        settings.await { it.recipientRules.isEmpty() && it.rulePendingRemoval == null }
        assertTrue(ruleDao.getAll().isEmpty())
    }
}
