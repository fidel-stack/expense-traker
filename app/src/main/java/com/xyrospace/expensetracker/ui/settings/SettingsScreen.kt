package com.xyrospace.expensetracker.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.xyrospace.expensetracker.sms.SmsPermissionStatus
import com.xyrospace.expensetracker.ui.navigation.LocalBottomBarSpace
import kotlin.system.exitProcess

/** The pages that are opened from the main settings page. */
enum class SettingsPage { CATEGORIES, SENDERS, RULES, KEYWORDS }

/** Everything the main page can ask for outside its general rows. */
class SettingsActions(
    val onOpenPage: (SettingsPage) -> Unit = {},
    val onMonitoringToggled: (Boolean) -> Unit = {},
    val onPrivacyDisclosureAccepted: () -> Unit = {},
    val onPrivacyDisclosureDismissed: () -> Unit = {},
    val onRemoveSmsAccess: () -> Unit = {},
    val onRemovalPendingDismissed: () -> Unit = {},
    val onCloseApp: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onPermissionBlockedDismissed: () -> Unit = {},
    val onReminders: () -> Unit = {},
)

@Composable
fun SettingsScreen(
    onOpenPage: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
    generalViewModel: GeneralSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val general by generalViewModel.uiState.collectAsState()
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onPermissionResult(granted, activity)
    }

    val openNotificationSettings = {
        context.startActivity(viewModel.notificationSettingsIntent())
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.refreshReminders()
        // Without a rationale Android will not show its dialog again; only its settings can help.
        val canAskAgain = activity != null && ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        if (!granted && !canAskAgain) openNotificationSettings()
    }

    DisposableEffect(lifecycleOwner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionStatus(activity)
                viewModel.refreshReminders()
                generalViewModel.refreshDevice()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsContent(
        state = state,
        actions = SettingsActions(
            onOpenPage = onOpenPage,
            onMonitoringToggled = viewModel::onMonitoringToggled,
            onPrivacyDisclosureAccepted = {
                viewModel.onPrivacyDisclosureAccepted()
                permissionLauncher.launch(Manifest.permission.RECEIVE_SMS)
            },
            onPrivacyDisclosureDismissed = viewModel::dismissPrivacyDisclosure,
            onRemoveSmsAccess = { viewModel.onMonitoringToggled(false) },
            onRemovalPendingDismissed = viewModel::dismissRemovalPendingDialog,
            onCloseApp = {
                viewModel.dismissRemovalPendingDialog()
                activity?.finishAndRemoveTask()
                // Android waits for the process to end, which could take it minutes by itself.
                exitProcess(0)
            },
            onOpenAppSettings = {
                viewModel.dismissPermissionBlockedDialog()
                context.startActivity(viewModel.appSettingsIntent())
            },
            onPermissionBlockedDismissed = viewModel::dismissPermissionBlockedDialog,
            onReminders = {
                if (viewModel.needsNotificationPermission()) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings()
                }
            },
        ),
        general = general,
        generalActions = rememberGeneralSettingsActions(generalViewModel),
        modifier = modifier,
    )
}

@Composable
fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    general: GeneralSettingsState,
    generalActions: GeneralSettingsActions,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize().testTag("screen_settings")) {
        if (state.isLoading) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("settings_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = 16.dp,
                    end = 16.dp,
                    bottom = 16.dp + LocalBottomBarSpace.current,
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item {
                    Text(
                        text = "Settings",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                state.errorMessage?.let { message ->
                    item { ErrorCard(message) }
                }
                item {
                    GeneralSection(
                        state = general,
                        actions = generalActions,
                        onOpenCategories = { actions.onOpenPage(SettingsPage.CATEGORIES) },
                    )
                }
                item { SmsTrackingSection(state, actions) }
                item { AutomaticCategoriesSection(state, actions) }
                item { SecuritySection(general, generalActions) }
            }
        }
    }

    GeneralSettingsDialogs(general, generalActions)
    if (state.showPrivacyDisclosure) {
        PrivacyDisclosureDialog(
            onAccept = actions.onPrivacyDisclosureAccepted,
            onDismiss = actions.onPrivacyDisclosureDismissed,
        )
    }
    if (state.showPermissionBlockedDialog) {
        PermissionBlockedDialog(
            onOpenSettings = actions.onOpenAppSettings,
            onDismiss = actions.onPermissionBlockedDismissed,
        )
    }
    if (state.showRemovalPendingDialog) {
        RemovalPendingDialog(
            onCloseApp = actions.onCloseApp,
            onDismiss = actions.onRemovalPendingDismissed,
        )
    }
}

@Composable
private fun SmsTrackingSection(state: SettingsUiState, actions: SettingsActions) {
    Column {
        SettingsSection("SMS tracking") {
            SettingsSwitchRow(
                icon = Icons.Filled.Sms,
                title = "Automatic SMS tracking",
                detail = if (state.isMonitoringActive) {
                    "On. M-Pesa and bank messages are added for you."
                } else {
                    "Off. Turn it on to add M-Pesa and bank messages for you."
                },
                detailTag = "sms_monitoring_status",
                checked = state.isMonitoringActive,
                onCheckedChange = actions.onMonitoringToggled,
                tag = "sms_monitoring_switch",
            )
            SettingsDivider()
            SettingsRow(
                icon = Icons.Filled.VerifiedUser,
                title = "SMS permission",
                detail = permissionExplanation(state),
            ) {
                Text(
                    text = state.permissionStatusLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = permissionStatusColor(state.permissionStatus),
                    modifier = Modifier.testTag("sms_permission_status"),
                )
            }
            if (state.canRemoveSmsAccess) {
                PermissionButton("Remove SMS access", actions.onRemoveSmsAccess, "sms_remove_access")
            } else if (state.canOpenAppSettings) {
                PermissionButton("Open app settings", actions.onOpenAppSettings, "sms_open_app_settings")
            }
            SettingsDivider()
            SettingsLinkRow(
                icon = Icons.Filled.AccountBalance,
                title = "Allowed senders",
                detail = "Banks and services whose messages are read.",
                value = state.allowedSenders.size.toString(),
                onClick = { actions.onOpenPage(SettingsPage.SENDERS) },
                tag = "open_senders",
            )
        }
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp)) {
            Icon(
                imageVector = Icons.Filled.Security,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Messages are processed on this phone. They are never stored in their " +
                    "original form or uploaded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AutomaticCategoriesSection(state: SettingsUiState, actions: SettingsActions) {
    SettingsSection("Automatic categories") {
        SettingsLinkRow(
            icon = Icons.AutoMirrored.Filled.Rule,
            title = "Recipient rules",
            detail = "Always use the same category for a recipient.",
            value = state.recipientRules.size.toString(),
            onClick = { actions.onOpenPage(SettingsPage.RULES) },
            tag = "open_rules",
        )
        SettingsDivider()
        SettingsLinkRow(
            icon = Icons.Filled.Autorenew,
            title = "Subscription keywords",
            detail = "Recognize subscriptions by the merchant's name.",
            value = state.subscriptionKeywords.size.toString(),
            onClick = { actions.onOpenPage(SettingsPage.KEYWORDS) },
            tag = "open_keywords",
        )
        SettingsDivider()
        SettingsLinkRow(
            icon = Icons.Filled.Notifications,
            title = "Category reminders",
            detail = "A notification asks you when a new transaction has no category.",
            value = if (state.remindersEnabled) "On" else "Off",
            valueTag = "reminders_status",
            onClick = actions.onReminders,
            tag = "reminders_button",
        )
    }
}

@Composable
private fun permissionStatusColor(status: SmsPermissionStatus) = when (status) {
    SmsPermissionStatus.GRANTED -> MaterialTheme.colorScheme.primary
    SmsPermissionStatus.REMOVAL_PENDING,
    SmsPermissionStatus.NOT_GRANTED,
    -> MaterialTheme.colorScheme.onSurfaceVariant
    SmsPermissionStatus.DENIED_PERMANENTLY,
    SmsPermissionStatus.RESTRICTED,
    -> MaterialTheme.colorScheme.error
}

private fun permissionExplanation(state: SettingsUiState): String = when (state.permissionStatus) {
    SmsPermissionStatus.GRANTED -> if (state.monitoringPreferenceEnabled) {
        "Android lets the app receive new messages."
    } else {
        "Allowed, but tracking is off, so messages are ignored. Turn on the switch above."
    }
    SmsPermissionStatus.REMOVAL_PENDING ->
        "Tracking is off. Android removes the permission a minute or two after you leave the app."
    SmsPermissionStatus.NOT_GRANTED -> if (state.permissionRequested) {
        "Not allowed. Try again with the switch above, or allow it in Android settings."
    } else {
        "The app can't receive messages. Adding transactions by hand works without it."
    }
    SmsPermissionStatus.DENIED_PERMANENTLY ->
        "Android blocks SMS for this app. Tap the switch above to see how to allow it."
    SmsPermissionStatus.RESTRICTED ->
        "This phone or your installer doesn't allow it. Adding transactions by hand keeps working."
}

@Composable
private fun PermissionButton(label: String, onClick: () -> Unit, tag: String) {
    TextButton(onClick = onClick, modifier = Modifier.padding(start = 44.dp).testTag(tag)) {
        Text(label)
    }
}

/** Android can't call the removal off, so tracking can only be turned on again after it. */
@Composable
private fun RemovalPendingDialog(onCloseApp: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sms_removal_pending_dialog"),
        title = { Text("SMS access is being removed") },
        text = {
            Text(
                "You turned tracking off, and Android removes SMS access once the app is closed. " +
                    "Close it, open it again after a few seconds, and then turn tracking on.",
            )
        },
        confirmButton = {
            TextButton(onClick = onCloseApp, modifier = Modifier.testTag("sms_close_app")) {
                Text("Close app")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun PrivacyDisclosureDialog(
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sms_privacy_dialog"),
        title = { Text("Turn on SMS tracking?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Expense Tracker needs SMS access to recognize supported M-Pesa and " +
                        "bank transaction messages.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                DisclosurePoint("Only messages from senders you allow are processed. Messages from everyone else are ignored immediately.")
                DisclosurePoint("Raw message bodies are never stored, logged, or shared.")
                DisclosurePoint("All processing happens on this device. Nothing is uploaded.")
                DisclosurePoint("You can turn tracking off or change allowed senders at any time.")
                Text(
                    text = "SMS sender IDs can be spoofed, so review automatically detected " +
                        "transactions before relying on them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onAccept,
                modifier = Modifier.testTag("sms_permission_continue"),
            ) {
                Text("Continue")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Not now") }
        },
    )
}

@Composable
private fun DisclosurePoint(text: String) {
    Row {
        Text(
            text = "•",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun PermissionBlockedDialog(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sms_permission_blocked_dialog"),
        title = { Text("SMS access is blocked") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Android won't ask again, but you can allow it in app settings:")
                Text("1. Tap ⋮ at the top and choose Allow restricted settings. Skip this if it isn't there.")
                Text("2. Tap Permissions, then SMS, then Allow.")
                Text("3. Come back here. Tracking turns on by itself.")
            }
        },
        confirmButton = {
            TextButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("sms_open_settings_confirm"),
            ) {
                Text("Open app settings")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
