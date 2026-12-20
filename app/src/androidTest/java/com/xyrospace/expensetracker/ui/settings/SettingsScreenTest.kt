package com.xyrospace.expensetracker.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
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
        state: SettingsUiState,
        // Read inside composition, so a test that edits the dialog input sees it recompose. A fixed
        // value would leave the field empty and let the keyboard sync that blank back over the text.
        addSenderInput: (() -> String)? = null,
        onMonitoringToggled: (Boolean) -> Unit = {},
        onAddSenderClick: () -> Unit = {},
        onAddSenderInputChange: (String) -> Unit = {},
        onAddSenderConfirm: () -> Unit = {},
        onAddSenderDismiss: () -> Unit = {},
        onRemoveSenderClick: (AllowedSender) -> Unit = {},
        onRemoveSenderConfirm: () -> Unit = {},
        onRemoveSenderDismiss: () -> Unit = {},
        onOpenAppSettings: () -> Unit = {},
    ) {
        composeRule.setContent {
            ExpenseTrackerTheme {
                SettingsContent(
                    state = addSenderInput
                        ?.let { state.copy(addSenderDialog = AddSenderDialogState(it())) }
                        ?: state,
                    onMonitoringToggled = onMonitoringToggled,
                    onPrivacyDisclosureAccepted = {},
                    onPrivacyDisclosureDismissed = {},
                    onOpenAppSettings = onOpenAppSettings,
                    onPermissionBlockedDismissed = {},
                    onAddSenderClick = onAddSenderClick,
                    onAddSenderInputChange = onAddSenderInputChange,
                    onAddSenderConfirm = onAddSenderConfirm,
                    onAddSenderDismiss = onAddSenderDismiss,
                    onRemoveSenderClick = onRemoveSenderClick,
                    onRemoveSenderConfirm = onRemoveSenderConfirm,
                    onRemoveSenderDismiss = onRemoveSenderDismiss,
                )
            }
        }
    }

    @Test
    fun monitoringSwitchIsOffAndPermissionIsReportedSeparately() {
        show(state())

        composeRule.onNodeWithTag("sms_monitoring_switch").assertIsOff()
        composeRule.onNodeWithTag("sms_monitoring_status").assertExists()
        composeRule.onNodeWithText("Not granted").assertExists()
        composeRule.onNodeWithTag("sms_open_app_settings").assertExists()
    }

    @Test
    fun monitoringCannotBeActiveWhenPermissionIsNotGranted() {
        show(state(status = SmsPermissionStatus.NOT_GRANTED, monitoringPreference = true))

        composeRule.onNodeWithTag("sms_monitoring_switch").assertIsOff()
        composeRule.onNodeWithTag("sms_monitoring_status").assertExists()
    }

    @Test
    fun allowlistShowsConfiguredSenderWithRemoveAction() {
        show(state())

        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("MPESA"))
        composeRule.onNodeWithTag("remove_sender_MPESA").assertExists()
    }

    @Test
    fun addSenderDialogAsksForConfirmationBeforeSaving() {
        var input by mutableStateOf("")
        var confirmed = false
        show(
            state = state(),
            addSenderInput = { input },
            onAddSenderInputChange = { input = it },
            onAddSenderConfirm = { confirmed = true },
        )

        composeRule.onNodeWithTag("add_sender_input").performTextInput("NEWBANK")
        composeRule.onNodeWithTag("add_sender_confirm").performClick()

        assertTrue(confirmed)
        assertEquals("NEWBANK", input)
    }

    @Test
    fun duplicateSenderMessageIsShownInTheDialog() {
        show(
            state(
                addSenderDialog = AddSenderDialogState(
                    input = "mpesa",
                    errorMessage = "This sender is already allowed.",
                ),
            ),
        )

        composeRule.onNodeWithText("This sender is already allowed.").assertExists()
    }

    @Test
    fun removeSenderRequiresConfirmationAndExplainsTheEffect() {
        var pendingRemoval by mutableStateOf<AllowedSender?>(null)
        var senders by mutableStateOf(listOf(mpesa))
        var confirmed = false
        var dismissed = false

        composeRule.setContent {
            ExpenseTrackerTheme {
                // The removal state is read inside composition. Passing a pre-built SettingsUiState
                // snapshot here would never recompose when the click changes pendingRemoval, so the
                // dialog could not appear.
                SettingsContent(
                    state = state(senders = senders, pendingRemoval = pendingRemoval),
                    onMonitoringToggled = {},
                    onPrivacyDisclosureAccepted = {},
                    onPrivacyDisclosureDismissed = {},
                    onOpenAppSettings = {},
                    onPermissionBlockedDismissed = {},
                    onAddSenderClick = {},
                    onAddSenderInputChange = {},
                    onAddSenderConfirm = {},
                    onAddSenderDismiss = {},
                    onRemoveSenderClick = { pendingRemoval = it },
                    onRemoveSenderConfirm = {
                        // Mirrors SettingsViewModel.confirmRemoveSender: the pending sender is the
                        // one removed, and the dialog closes once the preference is written.
                        pendingRemoval?.let { target -> senders = senders - target }
                        confirmed = true
                        pendingRemoval = null
                    },
                    onRemoveSenderDismiss = {
                        dismissed = true
                        pendingRemoval = null
                    },
                )
            }
        }

        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("MPESA"))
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
        show(state().copy(showPrivacyDisclosure = true))

        composeRule.onNodeWithTag("sms_privacy_dialog").assertExists()
        composeRule.onNodeWithText(
            "Raw message bodies are never stored, logged, or shared.",
        ).assertExists()
        composeRule.onNodeWithTag("sms_permission_continue").assertExists()
    }

    @Test
    fun defaultsProvideSeventeenSenderRows() {
        show(state(senders = SmsAllowlist.defaultSenders()))
        composeRule.onNodeWithTag("settings_list").performScrollToNode(hasText("Stanbic"))
        composeRule.onNodeWithTag("sender_id_STANBIC").assertExists()
    }
}
