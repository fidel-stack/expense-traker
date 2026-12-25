package com.xyrospace.expensetracker.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.xyrospace.expensetracker.sms.SmsAllowlist
import com.xyrospace.expensetracker.sms.SmsSenderValidationError
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SmsPreferencesRepositoryTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var repository: SmsPreferencesRepository

    @Before
    fun setUp() {
        dataStoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        repository = SmsPreferencesRepository(
            PreferenceDataStoreFactory.create(scope = dataStoreScope) {
                File(temporaryFolder.root, "sms_preferences.preferences_pb")
            },
        )
    }

    @After
    fun tearDown() {
        dataStoreScope.cancel()
    }

    /**
     * A second repository over the same file, used to simulate an installation that already has
     * persisted preferences from a previous stage.
     */
    private lateinit var upgradeDataStore: DataStore<Preferences>

    private fun repositoryFor(fileName: String): SmsPreferencesRepository {
        upgradeDataStore = PreferenceDataStoreFactory.create(scope = dataStoreScope) {
            File(temporaryFolder.root, fileName)
        }
        return SmsPreferencesRepository(upgradeDataStore)
    }

    @Test
    fun firstReadSeedsDefaultsAndShipsDisabled() = runBlocking {
        val state = repository.state.first()

        assertEquals(18, state.allowedSenders.size)
        assertEquals(18, state.allowedSenders.map { it.senderId }.toSet().size)
        assertFalse(state.monitoringEnabled)
        assertFalse(state.permissionRequested)
        // Stage 7: Ziidi confirmations are allowlisted by default, exactly as the sender prints it.
        assertTrue(state.allowedSenders.any { it.senderId == "ZIIDI" })
    }

    @Test
    fun anExistingInstallationGainsZiidiWithoutLosingItsOwnSendersOrPreference() = runBlocking {
        // Reproduce a Stage 6 installation: the list was seeded, later customised and the user
        // had monitoring switched on.
        val upgradeRepository = repositoryFor("upgrade.preferences_pb")
        upgradeDataStore.edit { preferences ->
            preferences[booleanPreferencesKey("sms_allowlist_initialized")] = true
            preferences[intPreferencesKey("sms_allowlist_revision")] = 1
            preferences[booleanPreferencesKey("sms_monitoring_enabled")] = true
            preferences[stringSetPreferencesKey("sms_allowed_senders")] = setOf(
                "MPESA\u001FMPESA",
                "MYBANK\u001FMyBank",
            )
        }

        val state = upgradeRepository.state.first()

        // The new default is added…
        assertTrue(state.allowedSenders.any { it.senderId == "ZIIDI" })
        // …without resetting the list or dropping the user's own entry…
        assertEquals(
            setOf("MPESA", "MYBANK", "ZIIDI"),
            state.allowedSenders.map { it.senderId }.toSet(),
        )
        // …and without touching the monitoring preference.
        assertTrue(state.monitoringEnabled)

        // A sender the user removes afterwards stays removed on the next read.
        upgradeRepository.removeSender("ZIIDI")
        assertTrue(
            upgradeRepository.state.first().allowedSenders.none { it.senderId == "ZIIDI" },
        )
    }

    /** Revision 2 shipped the misspelled `ZIDII`, which no message is ever sent from. */
    private suspend fun revisionTwoWith(fileName: String, vararg senders: String): Set<String> {
        val upgraded = repositoryFor("$fileName.preferences_pb")
        upgradeDataStore.edit { preferences ->
            preferences[booleanPreferencesKey("sms_allowlist_initialized")] = true
            preferences[intPreferencesKey("sms_allowlist_revision")] = 2
            preferences[stringSetPreferencesKey("sms_allowed_senders")] =
                senders.map { "$it\u001F$it" }.toSet()
        }
        return upgraded.state.first().allowedSenders.map { it.senderId }.toSet()
    }

    @Test
    fun theMisspelledZiidiSenderIsCorrectedOnExistingInstallations() = runBlocking {
        assertEquals(setOf("MPESA", "ZIIDI"), revisionTwoWith("typo", "MPESA", "ZIDII"))
        // Added by hand to work around the typo.
        assertEquals(setOf("MPESA", "ZIIDI"), revisionTwoWith("both", "MPESA", "ZIDII", "ZIIDI"))
        // Removed by the user, so it must not come back under its corrected name.
        assertEquals(setOf("MPESA"), revisionTwoWith("removed", "MPESA"))
    }

    @Test
    fun removingDefaultsIsNotUndoneByLaterReads() = runBlocking {
        repository.removeSender("MPESA")

        assertTrue(repository.state.first().allowedSenders.none { it.senderId == "MPESA" })
        // Re-collecting represents a later launch; seeding must not restore removed senders.
        assertTrue(repository.state.first().allowedSenders.none { it.senderId == "MPESA" })
        assertEquals(17, repository.state.first().allowedSenders.size)
    }

    @Test
    fun addedSenderPersistsAndDuplicatesAreRejected() = runBlocking {
        assertEquals(SmsSenderAddResult.Added, repository.addSender("  NEWBANK  "))

        val added = repository.state.first().allowedSenders.first { it.senderId == "NEWBANK" }
        assertEquals("NEWBANK", added.displayName)
        assertEquals(SmsSenderAddResult.Duplicate, repository.addSender("newbank"))
        assertEquals(19, repository.state.first().allowedSenders.size)
    }

    @Test
    fun invalidSendersAreRejectedWithoutChangingTheAllowlist() = runBlocking {
        assertEquals(
            SmsSenderAddResult.Rejected(SmsSenderValidationError.EMPTY),
            repository.addSender("   "),
        )
        assertEquals(
            SmsSenderAddResult.Rejected(SmsSenderValidationError.WILDCARD_PATTERN),
            repository.addSender("MP*"),
        )
        assertEquals(18, repository.state.first().allowedSenders.size)
    }

    @Test
    fun intentionallyEmptyAllowlistStaysEmpty() = runBlocking {
        SmsAllowlist.defaultSenders().forEach { repository.removeSender(it.senderId) }

        assertTrue(repository.state.first().allowedSenders.isEmpty())
        assertTrue(repository.state.first().allowedSenders.isEmpty())
    }

    @Test
    fun monitoringPreferenceAndPermissionMarkerPersist() = runBlocking {
        repository.setMonitoringEnabled(true)
        repository.markPermissionRequested()

        val state = repository.state.first()
        assertTrue(state.monitoringEnabled)
        assertTrue(state.permissionRequested)
    }

    @Test
    fun disablingMonitoringPersists() = runBlocking {
        repository.setMonitoringEnabled(true)
        repository.setMonitoringEnabled(false)

        assertFalse(repository.state.first().monitoringEnabled)
    }
}
