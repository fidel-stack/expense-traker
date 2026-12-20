package com.xyrospace.expensetracker.ui.navigation

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.xyrospace.expensetracker.HiltTestActivity
import com.xyrospace.expensetracker.ui.theme.ExpenseTrackerTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Assert.assertTrue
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

    private fun waitForOnly(screen: String, gone: String) = composeRule.waitUntil(timeoutMillis = 5_000) {
        composeRule.onAllNodesWithTag(screen).fetchSemanticsNodes().size == 1 &&
            composeRule.onAllNodesWithTag(gone).fetchSemanticsNodes().isEmpty()
    }

    @Test
    fun settingsPagesOpenAndReturnWithBackOrTheirTab() {
        composeRule.setContent {
            ExpenseTrackerTheme { ExpenseTrackerApp() }
        }
        composeRule.onNodeWithTag("tab_settings").performClick()
        waitForOnly("screen_settings", gone = "screen_home")
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag("settings_list").fetchSemanticsNodes().size == 1
        }

        listOf("senders", "rules", "keywords").forEachIndexed { index, page ->
            composeRule.onNodeWithTag("settings_list")
                .performScrollToNode(hasAnyDescendant(hasTestTag("open_$page")))
            composeRule.onNodeWithTag("open_$page").performScrollTo().performClick()
            waitForOnly("screen_$page", gone = "screen_settings")
            if (index == 0) {
                composeRule.onNodeWithTag("tab_settings").performClick()
            } else {
                composeRule.onNodeWithContentDescription("Back").performClick()
            }
            waitForOnly("screen_settings", gone = "screen_$page")
        }
    }

    // Not boundsInRoot: that is cut at the edge of the screen, so a screen leaving it stays at 0.
    private fun left(tag: String) = composeRule.onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.x

    /** Halfway through, both screens are shown, and they move the way the tabs are ordered. */
    private fun assertSlides(from: String, to: String, fromLeftOfTo: Boolean) {
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag("tab_$to").performClick()
        // The new screen is added a frame or two after the tap; the slide starts from there.
        var frames = 0
        while (composeRule.onAllNodesWithTag("screen_$to").fetchSemanticsNodes().isEmpty()) {
            check(++frames < 60) { "screen_$to never appeared" }
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.mainClock.advanceTimeBy(120)
        val fromLeft = left("screen_$from")
        val toLeft = left("screen_$to")
        assertTrue("$from at $fromLeft, $to at $toLeft", (fromLeft < toLeft) == fromLeftOfTo)
        assertTrue(fromLeft != 0f && toLeft != 0f)
        composeRule.mainClock.autoAdvance = true
        waitForOnly("screen_$to", gone = "screen_$from")
    }

    @Test
    fun screensSlideInTheDirectionOfTheTab() {
        composeRule.setContent {
            ExpenseTrackerTheme { ExpenseTrackerApp() }
        }
        composeRule.waitUntil(5_000) { composeRule.onAllNodesWithTag("screen_home").fetchSemanticsNodes().size == 1 }
        assertSlides(from = "home", to = "reports", fromLeftOfTo = true)
        assertSlides(from = "reports", to = "history", fromLeftOfTo = false)
    }
}
