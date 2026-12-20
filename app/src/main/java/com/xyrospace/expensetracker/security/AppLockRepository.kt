package com.xyrospace.expensetracker.security

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class AppLockSettings(
    val isEnabled: Boolean = false,
    val useBiometrics: Boolean = false,
    /** Whether the phone's own screen lock may replace a forgotten PIN. */
    val canRecover: Boolean = false,
)

sealed interface PinCheck {
    data object Correct : PinCheck
    data class Wrong(val attemptsLeft: Int) : PinCheck
    data class Wait(val seconds: Long) : PinCheck
}

/**
 * Stores the app lock. The PIN itself is never written: only a salted, deliberately slow hash is.
 * Wrong attempts are stored too, so restarting the app does not give a fresh set of guesses.
 */
@Singleton
class AppLockRepository internal constructor(
    private val dataStore: DataStore<Preferences>,
    private val now: () -> Long,
) {
    @Inject
    constructor(dataStore: DataStore<Preferences>) : this(dataStore, System::currentTimeMillis)

    private val checking = Mutex()

    val settings: Flow<AppLockSettings> = dataStore.data.map { preferences ->
        AppLockSettings(
            isEnabled = preferences[HASH] != null,
            useBiometrics = preferences[BIOMETRICS] == true,
            canRecover = preferences[RECOVERABLE] == true,
        )
    }.distinctUntilChanged()

    /** Turns the lock on, or replaces its PIN. */
    suspend fun setPin(pin: String, useBiometrics: Boolean, canRecover: Boolean) {
        require(isValidPin(pin)) { "A PIN has $MIN_PIN_LENGTH to $MAX_PIN_LENGTH digits." }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val hash = hash(pin, salt)
        dataStore.edit {
            it[HASH] = Base64.getEncoder().encodeToString(hash)
            it[SALT] = Base64.getEncoder().encodeToString(salt)
            it[BIOMETRICS] = useBiometrics
            it[RECOVERABLE] = canRecover
            it.remove(FAILURES)
            it.remove(LAST_FAILURE)
        }
    }

    suspend fun setUseBiometrics(enabled: Boolean) {
        dataStore.edit { if (it[HASH] != null) it[BIOMETRICS] = enabled }
    }

    suspend fun turnOff() {
        dataStore.edit { preferences ->
            listOf(HASH, SALT, BIOMETRICS, RECOVERABLE, FAILURES, LAST_FAILURE)
                .forEach { preferences.remove(it) }
        }
    }

    suspend fun check(pin: String): PinCheck = checking.withLock {
        val stored = dataStore.data.first()
        val hash = stored[HASH] ?: return PinCheck.Correct
        val failures = stored[FAILURES] ?: 0
        val wait = remainingWait(failures, stored[LAST_FAILURE] ?: 0L)
        if (wait > 0L) return PinCheck.Wait(seconds = (wait + 999L) / 1_000L)

        val salt = Base64.getDecoder().decode(stored[SALT].orEmpty())
        if (MessageDigest.isEqual(Base64.getDecoder().decode(hash), hash(pin, salt))) {
            dataStore.edit {
                it.remove(FAILURES)
                it.remove(LAST_FAILURE)
            }
            return PinCheck.Correct
        }
        dataStore.edit {
            it[FAILURES] = failures + 1
            it[LAST_FAILURE] = now()
        }
        val nextWait = waitAfter(failures + 1)
        if (nextWait > 0L) PinCheck.Wait(nextWait / 1_000L) else PinCheck.Wrong(FREE_ATTEMPTS - failures - 1)
    }

    /** Never longer than the full wait, so a changed clock cannot lock the user out for good. */
    private fun remainingWait(failures: Int, lastFailure: Long): Long {
        val wait = waitAfter(failures)
        return (lastFailure + wait - now()).coerceIn(0L, wait)
    }

    private fun waitAfter(failures: Int): Long {
        if (failures < FREE_ATTEMPTS) return 0L
        val doublings = (failures - FREE_ATTEMPTS).coerceAtMost(10)
        return (FIRST_WAIT_MILLIS shl doublings).coerceAtMost(LONGEST_WAIT_MILLIS)
    }

    private suspend fun hash(pin: String, salt: ByteArray): ByteArray = withContext(Dispatchers.Default) {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, HASH_BITS)
        try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 8
        const val FREE_ATTEMPTS = 5

        private const val FIRST_WAIT_MILLIS = 30_000L
        private const val LONGEST_WAIT_MILLIS = 15 * 60_000L
        private const val ITERATIONS = 120_000
        private const val HASH_BITS = 256
        private const val SALT_BYTES = 16

        private val HASH = stringPreferencesKey("app_lock_pin_hash")
        private val SALT = stringPreferencesKey("app_lock_pin_salt")
        private val BIOMETRICS = booleanPreferencesKey("app_lock_biometrics")
        private val RECOVERABLE = booleanPreferencesKey("app_lock_recoverable")
        private val FAILURES = intPreferencesKey("app_lock_failures")
        private val LAST_FAILURE = longPreferencesKey("app_lock_last_failure")

        fun isValidPin(pin: String): Boolean =
            pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all { it in '0'..'9' }
    }
}
