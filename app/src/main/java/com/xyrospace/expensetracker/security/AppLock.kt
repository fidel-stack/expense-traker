package com.xyrospace.expensetracker.security

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

enum class LockState {
    /** The stored setting has not been read yet, so nothing may be shown. */
    CHECKING,
    LOCKED,
    UNLOCKED,
}

/** Whether the app may be shown right now. A new process always starts locked. */
@Singleton
class AppLock @Inject constructor(repository: AppLockRepository) {
    private val isUnlocked = MutableStateFlow(false)

    val state: StateFlow<LockState> = combine(repository.settings, isUnlocked) { settings, unlocked ->
        if (!settings.isEnabled || unlocked) LockState.UNLOCKED else LockState.LOCKED
    }.stateIn(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        started = SharingStarted.Eagerly,
        initialValue = LockState.CHECKING,
    )

    fun lock() {
        isUnlocked.value = false
    }

    fun unlock() {
        isUnlocked.value = true
    }
}
