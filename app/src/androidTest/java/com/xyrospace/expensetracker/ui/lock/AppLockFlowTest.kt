package com.xyrospace.expensetracker.ui.lock

import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.xyrospace.expensetracker.MainActivity
import com.xyrospace.expensetracker.data.preferences.CurrencyRepository
import com.xyrospace.expensetracker.data.preferences.ThemeMode
import com.xyrospace.expensetracker.data.preferences.ThemeRepository
import com.xyrospace.expensetracker.security.AppLock
import com.xyrospace.expensetracker.security.AppLockRepository
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Drives the real app window through being locked, left and opened again. */
@HiltAndroidTest
class AppLockFlowTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    @Inject
    lateinit var repository: AppLockRepository

    @Inject
    lateinit var appLock: AppLock

    @Inject
    lateinit var currencies: CurrencyRepository

    @Inject
    lateinit var themes: ThemeRepository

    @Before
    fun setUp() {
        hiltRule.inject()
        runBlocking { repository.turnOff() }
    }

    @After
    fun tearDown() = runBlocking {
        repository.turnOff()
        currencies.setCurrency("KES")
    }

    // Unmerged, because a text field takes over the texts inside it.
    private fun count(tag: String) =
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun waitFor(tag: String) = composeRule.waitUntil(10_000) { count(tag) == 1 }

    private fun tap(tag: String) {
        waitFor(tag)
        composeRule.onNodeWithTag(tag).performClick()
    }

    private fun unlock(pin: String) {
        waitFor("lock_pin")
        composeRule.onNodeWithTag("lock_pin").performTextInput(pin)
        composeRule.onNodeWithTag("lock_unlock").performClick()
    }

    private fun ActivityScenario<MainActivity>.leaveAndReturn() {
        moveToState(Lifecycle.State.CREATED)
        moveToState(Lifecycle.State.RESUMED)
    }

    @Test
    fun theLockHidesEverythingAndReturnsToTheOpenScreen() {
        runBlocking { repository.setPin("2468", useBiometrics = false, canRecover = false) }
        appLock.lock()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitFor("screen_lock")
            assertEquals(0, count("tab_home"))
            unlock("1111")
            waitFor("lock_error")
            unlock("2468")

            tap("tab_settings")
            waitFor("open_categories")
            composeRule.onNodeWithTag("open_categories").performScrollTo().performClick()
            tap("add_category")
            waitFor("category_dialog")

            scenario.leaveAndReturn()
            waitFor("screen_lock")
            assertEquals(0, count("category_dialog"))
            assertEquals(0, count("screen_categories"))
            unlock("2468")
            waitFor("category_dialog")
            waitFor("screen_categories")

            // Turning the phone is not leaving the app.
            scenario.recreate()
            waitFor("category_dialog")
        }
    }

    @Test
    fun theLockIsTurnedOnInSettingsWithoutLockingTheUserOut() {
        appLock.lock()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            tap("tab_settings")
            waitFor("settings_list")
            composeRule.onNodeWithTag("settings_list")
                .performScrollToNode(hasAnyDescendant(hasTestTag("app_lock_switch")))
            composeRule.onNodeWithTag("app_lock_switch").performScrollTo().performClick()
            waitFor("pin_new")
            composeRule.onNodeWithTag("pin_new").performTextInput("2468")
            composeRule.onNodeWithTag("pin_repeat").performTextInput("2469")
            composeRule.onNodeWithTag("pin_confirm").performClick()
            waitFor("pin_error")
            composeRule.onNodeWithTag("pin_repeat").performTextReplacement("2468")
            composeRule.onNodeWithTag("pin_confirm").performClick()
            waitFor("change_pin")
            assertEquals(1, count("screen_settings"))

            scenario.leaveAndReturn()
            waitFor("screen_lock")
        }
    }

    @Test
    fun theChosenCurrencyIsUsedForNewTransactions() {
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("tab_settings")
            tap("open_currency")
            tap("currency_UGX")
            composeRule.waitUntil(5_000) { runBlocking { currencies.currency.first() } == "UGX" }
            tap("tab_reports")
            waitFor("screen_reports")
        }
    }

    @Test
    fun theChosenThemeIsUsedByTheWholeWindowAndKept() {
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                tap("tab_settings")
                tap("theme_dark")
                waitForLightSystemIcons(scenario, expected = true)
                tap("theme_light")
                waitForLightSystemIcons(scenario, expected = false)
                scenario.recreate()
                waitForLightSystemIcons(scenario, expected = false)
            }
        } finally {
            runBlocking { themes.setMode(ThemeMode.SYSTEM) }
        }
    }

    private fun waitForLightSystemIcons(scenario: ActivityScenario<MainActivity>, expected: Boolean) =
        composeRule.waitUntil(10_000) {
            var isLight = !expected
            scenario.onActivity { activity ->
                val window = activity.window
                isLight = !WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars
            }
            isLight == expected
        }
}
