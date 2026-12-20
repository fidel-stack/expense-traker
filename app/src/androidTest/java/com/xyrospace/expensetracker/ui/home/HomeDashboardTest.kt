package com.xyrospace.expensetracker.ui.home

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.xyrospace.expensetracker.HiltTestActivity
import com.xyrospace.expensetracker.ui.navigation.ExpenseTrackerApp
import com.xyrospace.expensetracker.ui.theme.ExpenseTrackerTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.time.YearMonth
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@HiltAndroidTest
class HomeDashboardTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    // ExpenseTrackerApp() resolves hiltViewModel(), so the host activity needs a Hilt component.
    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<HiltTestActivity>()

    @Before
    fun inject() {
        hiltRule.inject()
    }

    @Test
    fun monthSelectorChangesSelectionAndDisablesNextAtCurrentMonth() {
        val currentMonth = YearMonth.now()
        val selectedMonth = mutableStateOf(currentMonth)
        composeRule.setContent {
            ExpenseTrackerTheme {
                HomeDashboardContent(
                    state = HomeDashboardUiState(selectedMonth = selectedMonth.value, isLoading = false),
                    onPreviousMonth = {
                        selectedMonth.value = adjacentMonth(selectedMonth.value, -1, currentMonth)
                    },
                    onNextMonth = {
                        selectedMonth.value = adjacentMonth(selectedMonth.value, 1, currentMonth)
                    },
                    onViewAll = {},
                    today = currentMonth,
                )
            }
        }
        composeRule.onNodeWithContentDescription("Next month").assertIsNotEnabled()
        composeRule.onNodeWithText(currentMonth.displayName()).assertExists()

        composeRule.onNodeWithContentDescription("Previous month").assertIsEnabled().performClick()
        val previousMonth = adjacentMonth(currentMonth, -1, currentMonth)
        composeRule.onNodeWithText(previousMonth.displayName()).assertExists()

        composeRule.onNodeWithContentDescription("Next month").performClick()
        composeRule.onNodeWithText(currentMonth.displayName()).assertExists()
        composeRule.onNodeWithContentDescription("Next month").assertIsNotEnabled()
    }

    @Test
    fun otherCurrenciesAreShownBesideTheKesTotals() {
        composeRule.setContent {
            ExpenseTrackerTheme {
                HomeDashboardContent(
                    state = HomeDashboardUiState(
                        expensesMinor = 100_000L,
                        otherCurrencies = listOf(OtherCurrencyTotal("USD", 0L, 6_865L)),
                        isLoading = false,
                    ),
                    onPreviousMonth = {},
                    onNextMonth = {},
                    onViewAll = {},
                )
            }
        }
        composeRule.onNodeWithTag("home_other_currencies").assertExists()
        composeRule.onNodeWithText("USD\u00A068.65 spent").assertExists()
    }

    @Test
    fun viewAllNavigatesToExistingHistoryTab() {
        composeRule.setContent {
            ExpenseTrackerTheme { ExpenseTrackerApp() }
        }
        composeRule.onNodeWithTag("home_dashboard_list")
            .performScrollToNode(androidx.compose.ui.test.hasText("View all"))
        // The list continues behind the floating bar, so its end has to scroll clear of it.
        repeat(3) {
            composeRule.onNodeWithTag("home_dashboard_list").performTouchInput { swipeUp() }
        }
        val button = composeRule.onNodeWithText("View all")
        val barTop = composeRule.onNodeWithTag("tab_home").fetchSemanticsNode().boundsInRoot.top
        assertTrue(button.fetchSemanticsNode().boundsInRoot.bottom <= barTop)
        button.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("screen_history").fetchSemanticsNodes().size == 1
        }
    }
}
