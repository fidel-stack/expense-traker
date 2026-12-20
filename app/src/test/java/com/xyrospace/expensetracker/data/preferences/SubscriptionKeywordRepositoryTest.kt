package com.xyrospace.expensetracker.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The subscription keyword list is seeded once and then belongs to the user: removals survive
 * later launches and later application upgrades, exactly like the sender allowlist.
 */
class SubscriptionKeywordRepositoryTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private lateinit var dataStore: DataStore<Preferences>

    private fun repositoryFor(fileName: String = "keywords.preferences_pb"): SubscriptionKeywordRepository {
        dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(temporaryFolder.root, fileName)
        }
        return SubscriptionKeywordRepository(dataStore)
    }

    @Test
    fun defaultsAreSeededOnFirstRead() = runBlocking {
        val keywords = repositoryFor().keywords.first()

        assertEquals(SubscriptionKeywords.defaultKeywords.size, keywords.size)
        assertEquals(
            SubscriptionKeywords.defaultKeywords.map { it.uppercase() }.toSet(),
            keywords.map { it.uppercase() }.toSet(),
        )
    }

    @Test
    fun addingAndRemovingKeywordsPersists() = runBlocking {
        val repository = repositoryFor()

        assertEquals(SubscriptionKeywordResult.Added, repository.addKeyword("  Disney+  "))
        assertTrue(repository.keywords.first().contains("Disney+"))

        repository.removeKeyword("Netflix")
        assertFalse(repository.keywords.first().any { it.equals("Netflix", ignoreCase = true) })
    }

    @Test
    fun duplicatesAndInvalidKeywordsAreRejected() = runBlocking {
        val repository = repositoryFor()

        assertEquals(SubscriptionKeywordResult.Duplicate, repository.addKeyword("netflix"))
        assertEquals(SubscriptionKeywordResult.Rejected, repository.addKeyword("   "))
        assertEquals(SubscriptionKeywordResult.Rejected, repository.addKeyword("***"))
        // The list is unchanged by a rejected entry.
        assertEquals(SubscriptionKeywords.defaultKeywords.size, repository.keywords.first().size)
    }

    @Test
    fun aCustomisedListIsNeverOverwrittenByTheDefaults() = runBlocking {
        // A persisted preference file from an earlier launch, already initialised by the user.
        val repository = repositoryFor()
        dataStore.edit { preferences ->
            preferences[booleanPreferencesKey("subscription_keywords_initialized")] = true
            preferences[stringSetPreferencesKey("subscription_keywords")] = setOf("Figma")
        }

        val afterUpgrade = repository.keywords.first()

        assertEquals(listOf("Figma"), afterUpgrade)
        assertFalse(afterUpgrade.any { it.equals("Spotify", ignoreCase = true) })
    }

    @Test
    fun userEditsSurviveARestart() = runBlocking {
        val beforeRestart = repositoryFor()
        beforeRestart.addKeyword("Figma")
        beforeRestart.removeKeyword("Netflix")
        val expected = beforeRestart.currentKeywords()

        // End the first store completely, then read the same file through a new one.
        scope.coroutineContext.job.cancelAndJoin()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val afterRestart = repositoryFor().currentKeywords()

        assertEquals(expected, afterRestart)
        assertTrue("Figma" in afterRestart)
        assertFalse("Netflix" in afterRestart)
    }

    @Test
    fun theSnapshotUsedDuringProcessingReflectsThePersistedList() = runBlocking {
        val repository = repositoryFor()
        repository.addKeyword("Figma")

        assertTrue(repository.currentKeywords().any { it == "Figma" })
    }
}
