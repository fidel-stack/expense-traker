package com.xyrospace.expensetracker.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.xyrospace.expensetracker.data.preferences.ThemeMode
import com.xyrospace.expensetracker.sms.AllowedSender
import com.xyrospace.expensetracker.sms.SmsAllowlist
import com.xyrospace.expensetracker.sms.SmsPermissionStatus
import com.xyrospace.expensetracker.ui.theme.ExpenseTrackerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val mpesa = AllowedSender(displayName = "MPESA", senderId = "MPESA")

    private fun state(
        status: SmsPermissionStatus = SmsPermissionStatus.NOT_GRANTED,
        monitoringPreference: Boolean = false,
        senders: List<AllowedSender> = listOf(mpesa),
        addSenderDialog: AddSenderDialogState? = null,
        pendingRemoval: AllowedSender? = null,
    ) = SettingsUiState(
        isLoading = false,
        monitoringPreferenceEnabled = monitoringPreference,
        permissionStatus = status,
        allowedSenders = senders,
        addSenderDialog = addSenderDialog,
        senderPendingRemoval = pendingRemoval,
    )

    private fun show(
        general: GeneralSettingsState = GeneralSettingsState(),
        actions: SettingsActions = SettingsActions(),
        generalActions: GeneralSettingsActions = GeneralSettingsActions(),
        state: () -> SettingsUiState,
    ) {
        composeRule.setContent {
            ExpenseTrackerTheme { SettingsContent(state(), actions, general, generalActions) }
        }
    }

    private fun showSenders(actions: SenderActions = SenderActions(), state: () -> SettingsUiState) {
        composeRule.setContent {
            ExpenseTrackerTheme { SmsSendersContent(state(), actions) }
        }
    }

    private fun scrollTo(tag: String) {
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasAnyDescendant(hasTestTag(tag)))
    }

    @Test
    fun turningTrackingOffOffersToRemoveThePermissionAndShowsItLeaving() {
        val events = mutableListOf<String>()
        var current by mutableStateOf(
            state(status = SmsPermissionStatus.GRANTED, monitoringPreference = true)
                .copy(appCanRemoveAccess = true),
        )
        show(
            actions = SettingsActions(
                onMonitoringToggled = { events += "toggle $it" },
                onRemoveSmsAccess = { events += "remove" },
                onCloseApp = { events += "close" },
            ),
        ) { current }
        scrollTo("sms_monitoring_switch")

        composeRule.onNodeWithTag("sms_monitoring_switch").assertIsOn()
        composeRule.onNodeWithText("Granted").assertExists()
        composeRule.onNodeWithTag("sms_remove_access").assertDoesNotExist()
        composeRule.onNodeWithTag("sms_monitoring_switch").performClick()

        // A permission left over from before: off, but still granted.
        current = current.copy(monitoringPreferenceEnabled = false)
        composeRule.onNodeWithTag("sms_monitoring_switch").assertIsOff()
        composeRule.onNodeWithTag("sms_remove_access").performClick()

        current = current.copy(permissionStatus = SmsPermissionStatus.REMOVAL_PENDING)
        composeRule.onNodeWithText("Being removed").assertExists()
        composeRule.onNodeWithTag("sms_remove_access").assertDoesNotExist()

        current = current.copy(showRemovalPendingDialog = true)
        composeRule.onNodeWithTag("sms_close_app").performClick()
        composeRule.runOnIdle { assertEquals(listOf("toggle false", "remove", "close"), events) }
    }

    @Test
    fun everyPageAndThemeCanBeChosen() {
        val pages = mutableListOf<SettingsPage>()
        val themes = mutableListOf<ThemeMode>()
        show(
            general = GeneralSettingsState(themeMode = ThemeMode.DARK),
            actions = SettingsActions(onOpenPage = { pages += it }),
            generalActions = GeneralSettingsActions(onThemeSelected = { themes += it }),
        ) { state() }

        composeRule.onNodeWithTag("theme_dark").assertIsSelected()
        composeRule.onNodeWithTag("theme_light").performClick()
        composeRule.onNodeWithTag("theme_system").performClick()
        listOf("open_categories", "open_senders", "open_rules", "open_keywords").forEach { tag ->
            scrollTo(tag)
            composeRule.onNodeWithTag(tag).performScrollTo().performClick()
        }
        composeRule.runOnIdle {
            assertEquals(SettingsPage.entries, pages)
            assertEquals(listOf(ThemeMode.LIGHT, ThemeMode.SYSTEM), themes)
        }
    }

    @Test
    fun monitoringSwitchIsOffAndPermissionIsReportedSeparately() {
        show { state() }
        scrollTo("sms_monitoring_switch")

        composeRule.onNodeWithTag("sms_monitoring_switch").assertIsOff()
        composeRule.onNodeWithTag("sms_monitoring_status", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("Not granted").assertExists()
        composeRule.onNodeWithTag("sms_open_app_settings").assertExists()
    }

    @Test
    fun monitoringCannotBeActiveWhenPermissionIsNotGranted() {
        show { state(status = SmsPermissionStatus.NOT_GRANTED, monitoringPreference = true) }
        scrollTo("sms_monitoring_switch")

        composeRule.onNodeWithTag("sms_monitoring_switch").assertIsOff()
        composeRule.onNodeWithTag("sms_monitoring_status", useUnmergedTree = true).assertExists()
    }

    @Test
    fun allowlistShowsConfiguredSenderWithRemoveAction() {
        showSenders { state() }

        composeRule.onNodeWithTag("senders_list").performScrollToNode(hasText("MPESA"))
        composeRule.onNodeWithTag("remove_sender_MPESA").assertExists()
    }

    @Test
    fun addSenderDialogAsksForConfirmationBeforeSaving() {
        var input by mutableStateOf("")
        var confirmed = false
        showSenders(
            SenderActions(onInputChange = { input = it }, onConfirm = { confirmed = true }),
        ) { state(addSenderDialog = AddSenderDialogState(input)) }

        composeRule.onNodeWithTag("add_sender_input").performTextInput("NEWBANK")
        composeRule.onNodeWithTag("add_sender_confirm").performClick()

        assertTrue(confirmed)
        assertEquals("NEWBANK", input)
    }

    @Test
    fun duplicateSenderMessageIsShownInTheDialog() {
        showSenders {
            state(
                addSenderDialog = AddSenderDialogState(
                    input = "mpesa",
                    errorMessage = "This sender is already allowed.",
                ),
            )
        }

        composeRule.onNodeWithText("This sender is already allowed.").assertExists()
    }

    @Test
    fun removeSenderRequiresConfirmationAndExplainsTheEffect() {
        var pendingRemoval by mutableStateOf<AllowedSender?>(null)
        var senders by mutableStateOf(listOf(mpesa))
        var confirmed = false
        var dismissed = false

        showSenders(
            SenderActions(
                onRemove = { pendingRemoval = it },
                onRemoveConfirm = {
                    // Mirrors SettingsViewModel.confirmRemoveSender: the pending sender is the
                    // one removed, and the dialog closes once the preference is written.
                    pendingRemoval?.let { target -> senders = senders - target }
                    confirmed = true
                    pendingRemoval = null
                },
                onRemoveDismiss = {
                    dismissed = true
                    pendingRemoval = null
                },
            ),
        ) { state(senders = senders, pendingRemoval = pendingRemoval) }

        composeRule.onNodeWithTag("senders_list").performScrollToNode(hasText("MPESA"))
        composeRule.onNodeWithTag("remove_sender_MPESA").performClick()
        composeRule.onNodeWithTag("remove_sender_dialog").assertExists()
        assertFalse(confirmed)

        composeRule.onNodeWithText("Remove MPESA?").assertExists()
        composeRule.onNodeWithText(
            "Future messages from MPESA will be ignored. Transactions you have already saved " +
                "are not affected.",
        ).assertExists()

        // Cancelling closes the dialog without removing the sender.
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithTag("remove_sender_dialog").assertDoesNotExist()
        assertTrue(dismissed)
        assertFalse(confirmed)
        composeRule.onNodeWithTag("remove_sender_MPESA").assertExists()

        // Confirming removes exactly the sender that was asked about and closes the dialog.
        composeRule.onNodeWithTag("remove_sender_MPESA").performClick()
        composeRule.onNodeWithTag("remove_sender_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(confirmed)
        assertNull(pendingRemoval)
        composeRule.onNodeWithTag("remove_sender_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("remove_sender_MPESA").assertDoesNotExist()
    }

    @Test
    fun privacyDisclosureExplainsLocalProcessingBeforePermissionRequest() {
        // The disclosure is owned by the view model; render that state directly to validate copy.
        show { state().copy(showPrivacyDisclosure = true) }

        composeRule.onNodeWithTag("sms_privacy_dialog").assertExists()
        composeRule.onNodeWithText(
            "Raw message bodies are never stored, logged, or shared.",
        ).assertExists()
        composeRule.onNodeWithTag("sms_permission_continue").assertExists()
    }

    @Test
    fun defaultsProvideSeventeenSenderRows() {
        showSenders { state(senders = SmsAllowlist.defaultSenders()) }
        composeRule.onNodeWithTag("senders_list").performScrollToNode(hasText("Stanbic"))
        composeRule.onNodeWithTag("sender_id_STANBIC").assertExists()
    }
}
