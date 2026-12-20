package com.xyrospace.expensetracker.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xyrospace.expensetracker.data.export.TransactionExporter
import com.xyrospace.expensetracker.data.model.DEFAULT_CURRENCY
import com.xyrospace.expensetracker.data.preferences.CurrencyRepository
import com.xyrospace.expensetracker.data.preferences.ThemeMode
import com.xyrospace.expensetracker.data.preferences.ThemeRepository
import com.xyrospace.expensetracker.security.AppLock
import com.xyrospace.expensetracker.security.AppLockRepository
import com.xyrospace.expensetracker.security.AppLockSettings
import com.xyrospace.expensetracker.security.DeviceSecurity
import com.xyrospace.expensetracker.security.PinCheck
import com.xyrospace.expensetracker.ui.lock.errorText
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.CancellationException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PinDialogMode { TURN_ON, CHANGE, TURN_OFF }

data class PinDialogState(
    val mode: PinDialogMode,
    val currentPin: String = "",
    val newPin: String = "",
    val repeatedPin: String = "",
    val useBiometrics: Boolean = false,
    val isSaving: Boolean = false,
    val errorMessage: String? = null,
) {
    val asksCurrentPin: Boolean get() = mode != PinDialogMode.TURN_ON
    val asksNewPin: Boolean get() = mode != PinDialogMode.TURN_OFF
}

data class GeneralSettingsState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val currency: String = DEFAULT_CURRENCY,
    val lock: AppLockSettings = AppLockSettings(),
    val canUseBiometrics: Boolean = false,
    val hasScreenLock: Boolean = false,
    val showCurrencies: Boolean = false,
    val pinDialog: PinDialogState? = null,
    val isExporting: Boolean = false,
    val exportMessage: String? = null,
)

@HiltViewModel
class GeneralSettingsViewModel @Inject constructor(
    private val themeRepository: ThemeRepository,
    private val currencyRepository: CurrencyRepository,
    private val appLockRepository: AppLockRepository,
    private val appLock: AppLock,
    private val deviceSecurity: DeviceSecurity,
    private val exporter: TransactionExporter,
) : ViewModel() {
    private val local = MutableStateFlow(GeneralSettingsState())

    val uiState: StateFlow<GeneralSettingsState> = combine(
        local,
        currencyRepository.currency,
        appLockRepository.settings,
        themeRepository.mode,
    ) { state, currency, lock, themeMode ->
        state.copy(currency = currency, lock = lock, themeMode = themeMode)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GeneralSettingsState())

    init {
        refreshDevice()
    }

    /** Fingerprints and the screen lock belong to Android and can change while the app is away. */
    fun refreshDevice() {
        local.update {
            it.copy(
                canUseBiometrics = deviceSecurity.canUseBiometrics(),
                hasScreenLock = deviceSecurity.hasScreenLock,
            )
        }
    }

    fun onThemeSelected(mode: ThemeMode) {
        viewModelScope.launch { themeRepository.setMode(mode) }
    }

    // ---------------------------------------------------------------------------------------------
    // Currency
    // ---------------------------------------------------------------------------------------------

    fun onCurrencyClick() = local.update { it.copy(showCurrencies = true) }

    fun dismissCurrencies() = local.update { it.copy(showCurrencies = false) }

    fun onCurrencySelected(code: String) {
        dismissCurrencies()
        viewModelScope.launch { currencyRepository.setCurrency(code) }
    }

    // ---------------------------------------------------------------------------------------------
    // Export
    // ---------------------------------------------------------------------------------------------

    fun export(destination: Uri) {
        if (local.value.isExporting) return
        local.update { it.copy(isExporting = true, exportMessage = null) }
        viewModelScope.launch {
            val message = try {
                val count = exporter.exportTo(destination)
                if (count == 1) "Exported 1 transaction." else "Exported $count transactions."
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                "Couldn't write the file. It may be incomplete, so please export again."
            }
            local.update { it.copy(isExporting = false, exportMessage = message) }
        }
    }

    fun onExportUnavailable() =
        local.update { it.copy(exportMessage = "This phone has no app that can save files.") }

    // ---------------------------------------------------------------------------------------------
    // App lock
    // ---------------------------------------------------------------------------------------------

    fun onLockToggled(enabled: Boolean) =
        openPinDialog(if (enabled) PinDialogMode.TURN_ON else PinDialogMode.TURN_OFF)

    fun onChangePinClick() = openPinDialog(PinDialogMode.CHANGE)

    private fun openPinDialog(mode: PinDialogMode) = local.update {
        it.copy(pinDialog = PinDialogState(mode, useBiometrics = it.canUseBiometrics))
    }

    fun onPinDialogChange(change: PinDialogState) = local.update {
        if (it.pinDialog == null || it.pinDialog.isSaving) it else it.copy(pinDialog = change.copy(errorMessage = null))
    }

    fun dismissPinDialog() = local.update { it.copy(pinDialog = null) }

    fun onBiometricsToggled(enabled: Boolean) {
        viewModelScope.launch { appLockRepository.setUseBiometrics(enabled) }
    }

    fun confirmPinDialog() {
        val dialog = local.value.pinDialog ?: return
        if (dialog.isSaving) return
        if (dialog.asksNewPin) {
            val problem = when {
                !AppLockRepository.isValidPin(dialog.newPin) -> "Choose a PIN of " +
                    "${AppLockRepository.MIN_PIN_LENGTH} to ${AppLockRepository.MAX_PIN_LENGTH} digits."
                dialog.newPin != dialog.repeatedPin -> "The two PINs are different."
                else -> null
            }
            if (problem != null) return showPinError(problem)
        }
        local.update { it.copy(pinDialog = dialog.copy(isSaving = true, errorMessage = null)) }
        viewModelScope.launch {
            try {
                val check = if (dialog.asksCurrentPin) appLockRepository.check(dialog.currentPin) else PinCheck.Correct
                if (check != PinCheck.Correct) return@launch showPinError(check.errorText())
                // First, so that turning the lock on does not lock the user out of this screen.
                appLock.unlock()
                if (dialog.mode == PinDialogMode.TURN_OFF) {
                    appLockRepository.turnOff()
                } else {
                    appLockRepository.setPin(
                        pin = dialog.newPin,
                        useBiometrics = if (dialog.mode == PinDialogMode.CHANGE) {
                            uiState.value.lock.useBiometrics
                        } else {
                            dialog.useBiometrics && deviceSecurity.canUseBiometrics()
                        },
                        canRecover = deviceSecurity.hasScreenLock,
                    )
                }
                dismissPinDialog()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showPinError("Couldn't save this. Please try again.")
            }
        }
    }

    private fun showPinError(message: String) = local.update {
        it.copy(pinDialog = it.pinDialog?.copy(isSaving = false, errorMessage = message))
    }
}
