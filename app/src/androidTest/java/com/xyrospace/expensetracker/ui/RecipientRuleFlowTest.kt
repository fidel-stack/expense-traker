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
import com.xyrospace.expensetracker.data.preferences.SmsPreferencesRepository
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywordRepository
import com.xyrospace.expensetracker.data.repository.CategoryRepository
import com.xyrospace.expensetracker.data.repository.RecipientRuleRepository
import com.xyrospace.expensetracker.data.repository.TransactionRepository
import com.xyrospace.expensetracker.sms.SmsPermissionManager
import com.xyrospace.expensetracker.ui.settings.SettingsUiState
import com.xyrospace.expensetracker.ui.settings.SettingsViewModel
import com.xyrospace.expensetracker.ui.transactions.AddTransactionViewModel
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
    private lateinit var database: ExpenseTrackerDatabase
    private lateinit var ruleDao: RecipientRuleDao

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
    fun editingWithAlwaysUseSavesTheTransactionAndItsRule() = runBlocking {
        val id = insertCardPayment()
        val editor = editor(id)
        editor.onCategoryChange("Subscriptions")
        editor.onRecipientChange("My cloud")
        editor.onRememberCategoryChange(true)
        editor.save()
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
    fun editingWithoutAlwaysUseSavesNoRule() = runBlocking {
        val editor = editor(insertCardPayment())
        editor.onCategoryChange("Food")
        editor.save()
        editor.await { it.isSaved }

        assertTrue(ruleDao.getAll().isEmpty())
    }

    @Test
    fun aRuleThatCannotBeSavedLeavesTheTransactionUnchanged() = runBlocking {
        val id = insertCardPayment()
        val editor = editor(id)
        editor.onCategoryChange("Food")
        editor.onRememberCategoryChange(true)
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER refuse_rules BEFORE INSERT ON recipient_rules " +
                "BEGIN SELECT RAISE(ABORT, 'refused'); END",
        )
        editor.save()
        val failed = editor.await { it.errorMessage != null }

        assertFalse(failed.isSaved)
        assertEquals("Uncategorized", database.transactionDao().getById(id)!!.category)
        assertTrue(ruleDao.getAll().isEmpty())
    }

    @Test
    fun settingsAddsEditsRefusesDuplicatesAndRemovesRules() = runBlocking {
        val dataStore = PreferenceDataStoreFactory.create(scope = scope) { preferencesFile }
        val settings = SettingsViewModel(
            SmsPreferencesRepository(dataStore),
            SmsPermissionManager(context),
            SubscriptionKeywordRepository(dataStore),
            RecipientRuleRepository(ruleDao),
            CategoryRepository(database.categoryDao()),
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

        val rule: RecipientRuleEntity = ruleDao.getAll().single()
        assertEquals("Shopping", rule.category)
        settings.onRemoveRuleClick(rule)
        settings.confirmRemoveRule()
        settings.await { it.recipientRules.isEmpty() && it.rulePendingRemoval == null }
        assertTrue(ruleDao.getAll().isEmpty())
    }
}
