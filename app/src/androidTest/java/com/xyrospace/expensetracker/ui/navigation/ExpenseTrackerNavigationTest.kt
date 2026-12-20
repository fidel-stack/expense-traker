package com.xyrospace.expensetracker.ui.navigation

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.xyrospace.expensetracker.HiltTestActivity
import com.xyrospace.expensetracker.ui.theme.ExpenseTrackerTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@HiltAndroidTest
class ExpenseTrackerNavigationTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    // A @AndroidEntryPoint host activity: ExpenseTrackerApp() resolves hiltViewModel().
    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<HiltTestActivity>()

    @Before
    fun inject() {
        hiltRule.inject()
    }

    @Test
    fun bottomNavigationOpensAllFiveScreens() {
        composeRule.setContent {
            ExpenseTrackerTheme {
                ExpenseTrackerApp()
            }
        }

        listOf("home", "history", "add", "reports", "settings").forEach { route ->
            composeRule.onNodeWithTag("tab_$route").fetchSemanticsNode()
            composeRule.onNodeWithTag("tab_$route").performClick()
            // The destination is published through a flow, so it can arrive after Compose is idle.
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodesWithTag("screen_$route").fetchSemanticsNodes().size == 1
            }
        }
    }
}
