package com.xyrospace.expensetracker.ui.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.xyrospace.expensetracker.data.preferences.CurrencyRepository
import com.xyrospace.expensetracker.data.preferences.ThemeMode
import com.xyrospace.expensetracker.security.AppLockRepository
import java.time.LocalDate
import java.util.Currency
import java.util.Locale

/** Everything the general section can ask for. */
class GeneralSettingsActions(
    val onThemeSelected: (ThemeMode) -> Unit = {},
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

/** Connects the rows to [viewModel], including Android's own window for choosing a file. */
@Composable
internal fun rememberGeneralSettingsActions(viewModel: GeneralSettingsViewModel): GeneralSettingsActions {
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { destination -> destination?.let(viewModel::export) }

    return remember(viewModel, exportLauncher) {
        GeneralSettingsActions(
            onThemeSelected = viewModel::onThemeSelected,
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
        )
    }
}

@Composable
internal fun GeneralSection(
    state: GeneralSettingsState,
    actions: GeneralSettingsActions,
    onOpenCategories: () -> Unit,
) {
    SettingsSection("General") {
        SettingsRow(
            icon = Icons.Filled.DarkMode,
            title = "Appearance",
            detail = when (state.themeMode) {
                ThemeMode.SYSTEM -> "Follows your phone."
                ThemeMode.LIGHT -> "Always light."
                ThemeMode.DARK -> "Always dark."
            },
        )
        Row(
            modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 6.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeMode.entries.forEach { mode ->
                FilterChip(
                    selected = mode == state.themeMode,
                    onClick = { actions.onThemeSelected(mode) },
                    label = {
                        Text(
                            when (mode) {
                                ThemeMode.SYSTEM -> "Auto"
                                ThemeMode.LIGHT -> "Light"
                                ThemeMode.DARK -> "Dark"
                            },
                        )
                    },
                    modifier = Modifier.testTag("theme_${mode.storageValue}"),
                )
            }
        }
        SettingsDivider()
        SettingsLinkRow(
            icon = Icons.Filled.Payments,
            title = "Currency",
            detail = "Used for your totals, reports and new manual transactions.",
            value = state.currency,
            valueTag = "current_currency",
            onClick = actions.onCurrency,
            tag = "open_currency",
        )
        SettingsDivider()
        SettingsLinkRow(
            icon = Icons.Filled.Category,
            title = "Categories",
            detail = "Add, rename, recolor or remove categories.",
            onClick = onOpenCategories,
            tag = "open_categories",
        )
    }
}

@Composable
internal fun SecuritySection(state: GeneralSettingsState, actions: GeneralSettingsActions) {
    SettingsSection("Security and data") {
        SettingsSwitchRow(
            icon = Icons.Filled.Lock,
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
            SettingsDivider()
            SettingsSwitchRow(
                icon = Icons.Filled.Fingerprint,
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
            SettingsDivider()
            SettingsLinkRow(
                icon = Icons.Filled.Password,
                title = "Change PIN",
                detail = null,
                onClick = actions.onChangePin,
                tag = "change_pin",
            )
        }
        SettingsDivider()
        SettingsRow(
            icon = Icons.Filled.FileDownload,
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
    }
}

@Composable
internal fun GeneralSettingsDialogs(state: GeneralSettingsState, actions: GeneralSettingsActions) {
    if (state.showCurrencies) CurrencyDialog(state.currency, actions)
    state.pinDialog?.let { PinDialog(it, state, actions) }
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
