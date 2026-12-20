package com.xyrospace.expensetracker.ui.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.xyrospace.expensetracker.data.preferences.CurrencyRepository
import com.xyrospace.expensetracker.security.AppLockRepository
import java.time.LocalDate
import java.util.Currency
import java.util.Locale

/** Everything the general section can ask for. */
class GeneralSettingsActions(
    val onCategories: () -> Unit = {},
    val onCurrency: () -> Unit = {},
    val onCurrencySelected: (String) -> Unit = {},
    val onCurrenciesDismiss: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onLockToggled: (Boolean) -> Unit = {},
    val onBiometricsToggled: (Boolean) -> Unit = {},
    val onChangePin: () -> Unit = {},
    val onPinChange: (PinDialogState) -> Unit = {},
    val onPinConfirm: () -> Unit = {},
    val onPinDismiss: () -> Unit = {},
)

@Composable
fun GeneralSettings(
    onOpenCategories: () -> Unit,
    viewModel: GeneralSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshDevice()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { destination -> destination?.let(viewModel::export) }

    GeneralSettingsContent(
        state = state,
        actions = GeneralSettingsActions(
            onCategories = onOpenCategories,
            onCurrency = viewModel::onCurrencyClick,
            onCurrencySelected = viewModel::onCurrencySelected,
            onCurrenciesDismiss = viewModel::dismissCurrencies,
            onExport = {
                try {
                    exportLauncher.launch("expense-tracker-${LocalDate.now()}.csv")
                } catch (_: ActivityNotFoundException) {
                    viewModel.onExportUnavailable()
                }
            },
            onLockToggled = viewModel::onLockToggled,
            onBiometricsToggled = viewModel::onBiometricsToggled,
            onChangePin = viewModel::onChangePinClick,
            onPinChange = viewModel::onPinDialogChange,
            onPinConfirm = viewModel::confirmPinDialog,
            onPinDismiss = viewModel::dismissPinDialog,
        ),
    )
}

@Composable
fun GeneralSettingsContent(state: GeneralSettingsState, actions: GeneralSettingsActions) {
    Column(Modifier.fillMaxWidth()) {
        SettingsRow(
            title = "Categories",
            detail = "Add, rename, recolor or remove categories.",
            modifier = Modifier.clickable(onClick = actions.onCategories).testTag("open_categories"),
        )
        HorizontalDivider()
        SettingsRow(
            title = "Currency",
            detail = "Used for your totals, reports and new manual transactions.",
            modifier = Modifier.clickable(onClick = actions.onCurrency).testTag("open_currency"),
        ) {
            Text(
                text = state.currency,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("current_currency"),
            )
        }
        HorizontalDivider()
        SettingsRow(
            title = "Export to CSV",
            detail = when {
                state.isExporting -> "Exporting…"
                state.exportMessage != null -> state.exportMessage
                else -> "Save all transactions as a file for a spreadsheet. The app lock doesn't " +
                    "protect that file."
            },
            modifier = Modifier
                .clickable(enabled = !state.isExporting, onClick = actions.onExport)
                .testTag("export_csv"),
        )
        HorizontalDivider()
        SwitchRow(
            title = "App lock",
            detail = if (state.lock.isEnabled) {
                "On. The app locks whenever you leave it."
            } else {
                "Ask for a PIN before showing your transactions."
            },
            checked = state.lock.isEnabled,
            onCheckedChange = actions.onLockToggled,
            tag = "app_lock_switch",
        )
        if (state.lock.isEnabled) {
            SwitchRow(
                title = "Unlock with fingerprint",
                detail = if (state.canUseBiometrics) {
                    "Any fingerprint saved on this phone can open the app. Your PIN keeps working."
                } else {
                    "Add a fingerprint in Android settings first."
                },
                checked = state.lock.useBiometrics && state.canUseBiometrics,
                enabled = state.canUseBiometrics,
                onCheckedChange = actions.onBiometricsToggled,
                tag = "app_lock_biometrics",
            )
            SettingsRow(
                title = "Change PIN",
                detail = null,
                modifier = Modifier.clickable(onClick = actions.onChangePin).testTag("change_pin"),
            )
        }
    }
    if (state.showCurrencies) CurrencyDialog(state.currency, actions)
    state.pinDialog?.let { PinDialog(it, state, actions) }
}

@Composable
private fun SettingsRow(
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

@Composable
private fun SwitchRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
    enabled: Boolean = true,
) {
    SettingsRow(
        title = title,
        detail = detail,
        modifier = Modifier
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .testTag(tag),
    ) {
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun CurrencyDialog(selected: String, actions: GeneralSettingsActions) {
    AlertDialog(
        onDismissRequest = actions.onCurrenciesDismiss,
        modifier = Modifier.testTag("currency_dialog"),
        title = { Text("Currency") },
        text = {
            Column {
                Text(
                    text = "Amounts are never converted. Transactions in other currencies keep " +
                        "their own currency and are listed apart from your totals.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    CurrencyRepository.SUPPORTED.forEach { code ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(selected = code == selected, role = Role.RadioButton) {
                                    actions.onCurrencySelected(code)
                                }
                                .padding(vertical = 10.dp)
                                .testTag("currency_$code"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = code == selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text("$code · ${Currency.getInstance(code).getDisplayName(Locale.getDefault())}")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onCurrenciesDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun PinDialog(dialog: PinDialogState, state: GeneralSettingsState, actions: GeneralSettingsActions) {
    AlertDialog(
        onDismissRequest = actions.onPinDismiss,
        modifier = Modifier.testTag("pin_dialog"),
        title = {
            Text(
                when (dialog.mode) {
                    PinDialogMode.TURN_ON -> "Turn on app lock"
                    PinDialogMode.CHANGE -> "Change PIN"
                    PinDialogMode.TURN_OFF -> "Turn off app lock?"
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (dialog.asksCurrentPin) {
                    PinField(dialog.currentPin, "Current PIN", "pin_current") {
                        actions.onPinChange(dialog.copy(currentPin = it))
                    }
                }
                if (dialog.asksNewPin) {
                    PinField(dialog.newPin, "New PIN (4–8 digits)", "pin_new") {
                        actions.onPinChange(dialog.copy(newPin = it))
                    }
                    PinField(dialog.repeatedPin, "Repeat new PIN", "pin_repeat") {
                        actions.onPinChange(dialog.copy(repeatedPin = it))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (state.hasScreenLock) {
                            "If you forget this PIN, your phone's own screen lock can turn the app " +
                                "lock off."
                        } else {
                            "Your phone has no screen lock, so a forgotten PIN can't be recovered. " +
                                "You would have to clear the app's data and lose your transactions."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (dialog.mode == PinDialogMode.TURN_ON && state.canUseBiometrics) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(value = dialog.useBiometrics, role = Role.Checkbox) {
                                actions.onPinChange(dialog.copy(useBiometrics = it))
                            }
                            .padding(vertical = 12.dp)
                            .testTag("pin_biometrics"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = dialog.useBiometrics, onCheckedChange = null)
                        Spacer(Modifier.width(12.dp))
                        Text("Also unlock with my fingerprint")
                    }
                }
                dialog.errorMessage?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("pin_error"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = actions.onPinConfirm,
                enabled = !dialog.isSaving,
                modifier = Modifier.testTag("pin_confirm"),
            ) {
                Text(
                    when (dialog.mode) {
                        PinDialogMode.TURN_ON -> "Turn on"
                        PinDialogMode.CHANGE -> "Save"
                        PinDialogMode.TURN_OFF -> "Turn off"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onPinDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun PinField(value: String, label: String, tag: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { input ->
            onChange(input.filter { it in '0'..'9' }.take(AppLockRepository.MAX_PIN_LENGTH))
        },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(tag),
    )
}
