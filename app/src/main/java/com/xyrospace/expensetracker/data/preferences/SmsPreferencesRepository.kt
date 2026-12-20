package com.xyrospace.expensetracker.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.xyrospace.expensetracker.sms.AllowedSender
import com.xyrospace.expensetracker.sms.SmsAllowlist
import com.xyrospace.expensetracker.sms.SmsSenderId
import com.xyrospace.expensetracker.sms.SmsSenderValidation
import com.xyrospace.expensetracker.sms.SmsSenderValidationError
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

data class SmsPreferencesState(
    val monitoringEnabled: Boolean = false,
    val permissionRequested: Boolean = false,
    val allowedSenders: List<AllowedSender> = emptyList(),
)

sealed interface SmsSenderAddResult {
    data object Added : SmsSenderAddResult
    data object Duplicate : SmsSenderAddResult
    data class Rejected(val reason: SmsSenderValidationError) : SmsSenderAddResult
}

/**
 * Local, on-device SMS preferences. Only the monitoring opt-in, the permission-request marker and
 * the sender allowlist are stored; message content is never written here.
 *
 * The allowlist is seeded exactly once (guarded by [Keys.AllowlistInitialized]), so later launches
 * never restore senders the user removed and an intentionally empty allowlist stays empty.
 *
 * Senders introduced by a later stage (for example `ZIDII`) are added by a revision marker rather
 * than by reseeding, so an existing installation gains the new sender without losing a single one
 * of its own entries, and a sender the user removes afterwards stays removed.
 */
@Singleton
class SmsPreferencesRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private object Keys {
        val MonitoringEnabled = booleanPreferencesKey("sms_monitoring_enabled")
        val PermissionRequested = booleanPreferencesKey("sms_permission_requested")
        val AllowlistInitialized = booleanPreferencesKey("sms_allowlist_initialized")
        val AllowedSenders = stringSetPreferencesKey("sms_allowed_senders")
        val AllowlistRevision = intPreferencesKey("sms_allowlist_revision")
    }

    /**
     * Revision of the default sender set. Raising it makes [ensureAllowlistInitialized] add only the
     * senders introduced since the stored revision.
     */
    private companion object {
        const val CURRENT_ALLOWLIST_REVISION = 2
    }

    /** Cold: guarantees one-time initialization, then reflects persisted preferences. */
    val state: Flow<SmsPreferencesState> = flow {
        ensureAllowlistInitialized()
        emitAll(dataStore.data.map(::toState))
    }.distinctUntilChanged()

    suspend fun ensureAllowlistInitialized() {
        // Avoid a disk write on every collected message once seeding and upgrades are done.
        val snapshot = dataStore.data.first()
        val initialized = snapshot[Keys.AllowlistInitialized] == true
        val revision = snapshot[Keys.AllowlistRevision] ?: 0
        if (initialized && revision >= CURRENT_ALLOWLIST_REVISION) return

        dataStore.edit { preferences ->
            if (preferences[Keys.AllowlistInitialized] != true) {
                preferences[Keys.AllowedSenders] =
                    SmsAllowlist.encodeAll(SmsAllowlist.defaultSenders())
                preferences[Keys.AllowlistInitialized] = true
                preferences[Keys.AllowlistRevision] = CURRENT_ALLOWLIST_REVISION
                return@edit
            }
            // Upgrade path: union in the senders added since the stored revision, preserving every
            // existing entry and never resetting the list or the monitoring preference.
            val current = SmsAllowlist.decodeAll(preferences[Keys.AllowedSenders].orEmpty())
            val additions = SmsAllowlist.sendersIntroducedAfter(revision)
            val merged = additions.fold(current) { senders, sender ->
                SmsAllowlist.addSender(senders, sender)
            }
            preferences[Keys.AllowedSenders] = SmsAllowlist.encodeAll(merged)
            preferences[Keys.AllowlistRevision] = CURRENT_ALLOWLIST_REVISION
        }
    }

    suspend fun setMonitoringEnabled(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[Keys.MonitoringEnabled] = enabled }
    }

    suspend fun markPermissionRequested() {
        dataStore.edit { preferences -> preferences[Keys.PermissionRequested] = true }
    }

    /** After the app gave the permission back, Android is willing to ask for it again. */
    suspend fun forgetPermissionRequest() {
        dataStore.edit { preferences -> preferences.remove(Keys.PermissionRequested) }
    }

    /** Validates, trims and de-duplicates by normalized identity before persisting. */
    suspend fun addSender(rawSenderId: String): SmsSenderAddResult {
        val validation = SmsSenderId.validateSender(rawSenderId)
        if (validation is SmsSenderValidation.Invalid) {
            return SmsSenderAddResult.Rejected(validation.error)
        }
        val candidate = (validation as SmsSenderValidation.Valid).sender
        ensureAllowlistInitialized()

        var duplicate = false
        dataStore.edit { preferences ->
            val current = SmsAllowlist.decodeAll(preferences[Keys.AllowedSenders].orEmpty())
            if (SmsAllowlist.containsSender(current, candidate.senderId)) {
                duplicate = true
                return@edit
            }
            preferences[Keys.AllowedSenders] =
                SmsAllowlist.encodeAll(SmsAllowlist.addSender(current, candidate))
        }
        return if (duplicate) SmsSenderAddResult.Duplicate else SmsSenderAddResult.Added
    }

    suspend fun removeSender(senderId: String) {
        ensureAllowlistInitialized()
        dataStore.edit { preferences ->
            val current = SmsAllowlist.decodeAll(preferences[Keys.AllowedSenders].orEmpty())
            preferences[Keys.AllowedSenders] =
                SmsAllowlist.encodeAll(SmsAllowlist.removeSender(current, senderId))
        }
    }

    private fun toState(preferences: Preferences): SmsPreferencesState {
        val initialized = preferences[Keys.AllowlistInitialized] == true
        val senders = if (initialized) {
            SmsAllowlist.decodeAll(preferences[Keys.AllowedSenders].orEmpty())
        } else {
            SmsAllowlist.defaultSenders()
        }
        return SmsPreferencesState(
            monitoringEnabled = preferences[Keys.MonitoringEnabled] == true,
            permissionRequested = preferences[Keys.PermissionRequested] == true,
            allowedSenders = senders,
        )
    }
}
