package com.xyrospace.expensetracker.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xyrospace.expensetracker.data.local.CategoryEntity
import com.xyrospace.expensetracker.data.local.RecipientRuleEntity
import com.xyrospace.expensetracker.data.model.MessageTypes
import com.xyrospace.expensetracker.data.model.TransactionEntity
import com.xyrospace.expensetracker.data.model.TransactionSource
import com.xyrospace.expensetracker.data.model.TransactionType
import com.xyrospace.expensetracker.ui.settings.GeneralSettingsActions
import com.xyrospace.expensetracker.ui.settings.GeneralSettingsState
import com.xyrospace.expensetracker.ui.settings.RecipientRulesContent
import com.xyrospace.expensetracker.ui.settings.RuleActions
import com.xyrospace.expensetracker.ui.settings.RuleDialogState
import com.xyrospace.expensetracker.ui.settings.SettingsActions
import com.xyrospace.expensetracker.ui.settings.SettingsContent
import com.xyrospace.expensetracker.ui.settings.SettingsUiState
import com.xyrospace.expensetracker.ui.theme.ExpenseTrackerTheme
import com.xyrospace.expensetracker.ui.transactions.RuleQuestion
import com.xyrospace.expensetracker.ui.transactions.TransactionFormContent
import com.xyrospace.expensetracker.ui.transactions.TransactionFormState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecipientRuleScreensTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val food = CategoryEntity(id = 1, name = "Food", icon = "restaurant", color = "#C62828")
    private val rule =
        RecipientRuleEntity.create(id = 7, recipientName = "Naivas", category = "Food")

    private fun showRules(actions: RuleActions = RuleActions(), state: () -> SettingsUiState) {
        composeRule.setContent {
            ExpenseTrackerTheme { RecipientRulesContent(state(), actions) }
        }
    }

    @Test
    fun changingACategoryAsksWhetherToApplyItToTheRecipient() {
        val answers = mutableListOf<Boolean>()
        var form by mutableStateOf(
            TransactionFormState(
                transactionId = 1,
                existing = TransactionEntity(
                    id = 1,
                    amount = 1_000L,
                    type = TransactionType.EXPENSE,
                    category = "Uncategorized",
                    recipient = "Naivas",
                    date = 0L,
                    source = TransactionSource.MPESA,
                    createdTimestamp = 0L,
                    messageType = MessageTypes.MERCHANT_PAYMENT,
                ),
                category = "Uncategorized",
                categories = listOf(food),
            ),
        )
        composeRule.setContent {
            ExpenseTrackerTheme {
                TransactionFormContent(
                    state = form,
                    onBack = {},
                    onAmountChange = {},
                    onTypeChange = {},
                    onCategoryChange = {},
                    onRecipientChange = {},
                    onDateChange = {},
                    onNoteChange = {},
                    onSave = {},
                    onRetryLoad = {},
                    onRuleAnswer = { answers += it },
                )
            }
        }
        composeRule.onNodeWithTag("rule_question").assertDoesNotExist()

        form = form.copy(category = "Food", ruleQuestion = RuleQuestion.CATEGORY)
        composeRule.onNodeWithText("Apply to all payments to this recipient?").assertExists()
        composeRule.onNodeWithTag("rule_question_no").performClick()
        composeRule.onNodeWithTag("rule_question_yes").performClick()

        composeRule.runOnIdle { assertEquals(listOf(false, true), answers) }

        form = form.copy(type = TransactionType.TRANSFER, ruleQuestion = RuleQuestion.OWN_ACCOUNT)
        composeRule.onNodeWithText("Always treat this as your own account?").assertExists()
        form = form.copy(type = TransactionType.EXPENSE, ruleQuestion = RuleQuestion.NOT_OWN_ACCOUNT)
        composeRule.onNodeWithText("Stop treating this as your own account?").assertExists()
    }

    @Test
    fun aTransactionCanBeMarkedAsATransfer() {
        var form by mutableStateOf(TransactionFormState(categories = listOf(food)))
        composeRule.setContent {
            ExpenseTrackerTheme {
                TransactionFormContent(
                    state = form,
                    onBack = {},
                    onAmountChange = {},
                    onTypeChange = { form = form.copy(type = it) },
                    onCategoryChange = {},
                    onRecipientChange = {},
                    onDateChange = {},
                    onNoteChange = {},
                    onSave = {},
                    onRetryLoad = {},
                )
            }
        }
        composeRule.onNodeWithTag("form_transfer_note").assertDoesNotExist()
        composeRule.onNodeWithTag("form_type_transfer").performClick()
        composeRule.onNodeWithTag("form_transfer_note").assertExists()
        composeRule.onNodeWithTag("form_type_expense").performClick()
        composeRule.runOnIdle { assertEquals(TransactionType.EXPENSE, form.type) }
    }

    @Test
    fun settingsListsRulesAndReportsEditAndRemove() {
        val events = mutableListOf<String>()
        showRules(
            RuleActions(
                onEdit = { events += "edit ${it.id}" },
                onRemove = { events += "remove ${it.id}" },
                onAdd = { events += "add" },
            ),
        ) { SettingsUiState(isLoading = false, recipientRules = listOf(rule)) }

        composeRule.onNodeWithTag("rules_list").performScrollToNode(hasTestTag("rule_7"))
        composeRule.onNodeWithTag("rule_7").performClick()
        composeRule.onNodeWithTag("remove_rule_7").performClick()
        composeRule.onNodeWithTag("add_rule_button").performClick()

        composeRule.runOnIdle { assertEquals(listOf("edit 7", "remove 7", "add"), events) }
    }

    @Test
    fun settingsShowsWhetherCategoryRemindersAreOn() {
        var clicks = 0
        var enabled by mutableStateOf(false)
        composeRule.setContent {
            ExpenseTrackerTheme {
                SettingsContent(
                    state = SettingsUiState(isLoading = false, remindersEnabled = enabled),
                    actions = SettingsActions(onReminders = { clicks++ }),
                    general = GeneralSettingsState(),
                    generalActions = GeneralSettingsActions(),
                )
            }
        }

        composeRule.onNodeWithTag("settings_list")
            .performScrollToNode(hasAnyDescendant(hasTestTag("reminders_button")))
        composeRule.onNodeWithTag("reminders_status", useUnmergedTree = true).assertTextEquals("Off")
        composeRule.onNodeWithTag("reminders_button").performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, clicks) }

        enabled = true
        composeRule.onNodeWithTag("reminders_status", useUnmergedTree = true).assertTextEquals("On")
    }

    @Test
    fun theRuleDialogPicksACategory() {
        var dialog by mutableStateOf(RuleDialogState(recipientName = "Naivas"))
        showRules(RuleActions(onCategoryChange = { dialog = dialog.copy(category = it) })) {
            SettingsUiState(isLoading = false, ruleCategories = listOf(food), ruleDialog = dialog)
        }

        composeRule.onNodeWithTag("rule_category").performClick()
        composeRule.onNodeWithText("Food").performClick()

        composeRule.runOnIdle { assertEquals("Food", dialog.category) }
    }

    @Test
    fun anOwnAccountIsListedAndCanBeChosenInTheDialog() {
        var dialog by mutableStateOf<RuleDialogState?>(null)
        showRules(RuleActions(onOwnAccountChange = { dialog = dialog?.copy(isOwnAccount = it) })) {
            SettingsUiState(
                isLoading = false,
                recipientRules = listOf(rule.copy(category = "Self transfer", isOwnAccount = true)),
                ruleDialog = dialog,
            )
        }
        composeRule.onNodeWithTag("rules_list").performScrollToNode(hasTestTag("rule_7"))
        composeRule.onNodeWithText("My own account").assertExists()

        dialog = RuleDialogState(recipientName = "My second number")
        composeRule.onNodeWithText("Choose a category").assertExists()
        composeRule.onNodeWithTag("rule_own_account").performClick()
        composeRule.runOnIdle { assertEquals(true, dialog?.isOwnAccount) }
    }
}
