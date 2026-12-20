package com.xyrospace.expensetracker.ui.lock

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xyrospace.expensetracker.security.AppLock
import com.xyrospace.expensetracker.security.AppLockRepository
import com.xyrospace.expensetracker.security.AppLockSettings
import com.xyrospace.expensetracker.security.DeviceSecurity
import com.xyrospace.expensetracker.security.PinCheck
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

data class AppLockUiState(
    val pin: String = "",
    val isChecking: Boolean = false,
    val errorMessage: String? = null,
    val useBiometrics: Boolean = false,
    val canRecover: Boolean = false,
)

fun PinCheck.errorText(): String = when (this) {
    PinCheck.Correct -> ""
    is PinCheck.Wrong ->
        "Wrong PIN. " + if (attemptsLeft == 1) "1 attempt left." else "$attemptsLeft attempts left."
    is PinCheck.Wait -> if (seconds < 60) {
        "Too many attempts. Try again in $seconds seconds."
    } else {
        val minutes = (seconds + 59) / 60
        "Too many attempts. Try again in $minutes ${if (minutes == 1L) "minute" else "minutes"}."
    }
}

@HiltViewModel
class AppLockViewModel @Inject constructor(
    private val repository: AppLockRepository,
    private val appLock: AppLock,
    private val deviceSecurity: DeviceSecurity,
) : ViewModel() {
    private val local = MutableStateFlow(AppLockUiState())

    val uiState: StateFlow<AppLockUiState> = combine(local, repository.settings) { state, settings ->
        state.copy(
            useBiometrics = settings.useBiometrics && deviceSecurity.canUseBiometrics(),
            canRecover = settings.canRecover && deviceSecurity.hasScreenLock,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppLockUiState())

    fun onPinChange(input: String) = local.update {
        it.copy(
            pin = input.filter { char -> char in '0'..'9' }.take(AppLockRepository.MAX_PIN_LENGTH),
            errorMessage = null,
        )
    }

    fun unlockWithPin() {
        val pin = local.value.pin
        if (local.value.isChecking || pin.isEmpty()) return
        local.update { it.copy(isChecking = true) }
        viewModelScope.launch {
            val error = try {
                val check = repository.check(pin)
                if (check == PinCheck.Correct) null else check.errorText()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                "Couldn't check the PIN. Please try again."
            }
            local.value = AppLockUiState(errorMessage = error)
            if (error == null) appLock.unlock()
        }
    }

    fun onBiometricSuccess() {
        local.value = AppLockUiState()
        appLock.unlock()
    }

    fun recoveryIntent(): Intent? = deviceSecurity.confirmScreenLockIntent()

    /** The phone's own screen lock was passed, so the forgotten PIN is removed. */
    fun onRecovered() {
        viewModelScope.launch {
            repository.turnOff()
            onBiometricSuccess()
        }
    }
}
