package com.xyrospace.expensetracker.ui.settings

import com.xyrospace.expensetracker.data.preferences.SmsPreferencesRepository
import com.xyrospace.expensetracker.data.preferences.SubscriptionKeywordRepository
import com.xyrospace.expensetracker.data.repository.CategoryRepository
import com.xyrospace.expensetracker.data.repository.RecipientRuleRepository
import com.xyrospace.expensetracker.notifications.CategoryNotifier
import com.xyrospace.expensetracker.sms.SmsPermissionManager
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Android 15 refuses the SMS dialog for an app installed from a file; the permission is then given
 * in Android's settings. Choosing tracking must survive that, or every message is ignored.
 */
@HiltAndroidTest
class SmsTrackingOptInTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject lateinit var preferences: SmsPreferencesRepository
    @Inject lateinit var permissionManager: SmsPermissionManager
    @Inject lateinit var keywords: SubscriptionKeywordRepository
    @Inject lateinit var rules: RecipientRuleRepository
    @Inject lateinit var categories: CategoryRepository
    @Inject lateinit var notifier: CategoryNotifier

    @Before
    fun setUp() {
        hiltRule.inject()
        reset()
    }

    @After
    fun reset() = runBlocking {
        preferences.setMonitoringEnabled(false)
        preferences.forgetPermissionRequest()
    }

    @Test
    fun choosingTrackingIsRememberedWhenAndroidRefusesItsDialog() = runBlocking {
        val viewModel = SettingsViewModel(
            preferences, permissionManager, keywords, rules, categories, notifier,
        )

        viewModel.onPrivacyDisclosureAccepted()
        viewModel.onPermissionResult(granted = false, activity = null)

        withTimeout(5_000) { preferences.state.first { it.monitoringEnabled } }
        Unit
    }
}
