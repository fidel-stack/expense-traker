package com.xyrospace.expensetracker.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

sealed interface SubscriptionKeywordResult {
    data object Added : SubscriptionKeywordResult
    data object Duplicate : SubscriptionKeywordResult
    data object Rejected : SubscriptionKeywordResult
}

/**
 * Read access to the configured subscription keywords, so the categorisation path depends on a
 * single suspend call rather than on the storage mechanism.
 */
interface SubscriptionKeywordSource {
    suspend fun currentKeywords(): List<String>
}

/**
 * The user-editable subscription keyword list, stored in the existing SMS preferences DataStore.
 *
 * The defaults are seeded exactly once (guarded by [Keys.Initialized]), so an upgrade never
 * restores keywords the user removed and never overwrites a customised list. Matching is
 * case-insensitive and lives in [SubscriptionKeywords].
 */
@Singleton
class SubscriptionKeywordRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : SubscriptionKeywordSource {
    private object Keys {
        val Initialized = booleanPreferencesKey("subscription_keywords_initialized")
        val Keywords = stringSetPreferencesKey("subscription_keywords")
    }

    /** Cold: guarantees one-time seeding, then reflects the persisted list, sorted for display. */
    val keywords: Flow<List<String>> = flow {
        ensureInitialized()
        emitAll(dataStore.data.map { preferences -> read(preferences) })
    }.distinctUntilChanged()

    suspend fun ensureInitialized() {
        if (dataStore.data.first()[Keys.Initialized] == true) return
        dataStore.edit { preferences ->
            if (preferences[Keys.Initialized] == true) return@edit
            preferences[Keys.Keywords] = SubscriptionKeywords.defaultKeywords.toSet()
            preferences[Keys.Initialized] = true
        }
    }

    suspend fun addKeyword(raw: String): SubscriptionKeywordResult {
        val value = raw.trim()
        if (!SubscriptionKeywords.isValid(value)) return SubscriptionKeywordResult.Rejected
        ensureInitialized()
        var duplicate = false
        dataStore.edit { preferences ->
            val current = read(preferences)
            if (SubscriptionKeywords.contains(current, value)) {
                duplicate = true
                return@edit
            }
            preferences[Keys.Keywords] = (current + value).toSet()
        }
        return if (duplicate) SubscriptionKeywordResult.Duplicate else SubscriptionKeywordResult.Added
    }

    suspend fun removeKeyword(keyword: String) {
        ensureInitialized()
        dataStore.edit { preferences ->
            val current = read(preferences)
            val target = SubscriptionKeywords.normalize(keyword)
            preferences[Keys.Keywords] = current.filterNot {
                SubscriptionKeywords.normalize(it) == target
            }.toSet()
        }
    }

    /** Snapshot for the parser path, which cannot collect a flow per message. */
    override suspend fun currentKeywords(): List<String> {
        ensureInitialized()
        return read(dataStore.data.first())
    }

    private fun read(preferences: Preferences): List<String> {
        val initialized = preferences[Keys.Initialized] == true
        val raw = if (initialized) {
            preferences[Keys.Keywords].orEmpty()
        } else {
            SubscriptionKeywords.defaultKeywords.toSet()
        }
        return raw.filter(SubscriptionKeywords::isValid)
            .distinctBy(SubscriptionKeywords::normalize)
            .sortedWith(String.CASE_INSENSITIVE_ORDER)
    }
}

/**
 * Pure keyword rules: validation, normalization and matching.
 *
 * Matching compares normalized tokens instead of doing a substring search, so `Apple` matches
 * `APPLE.COM/BILL` and `APPLE  *SUBSCRIPTION` but never `PINEAPPLE CAFE`, and `Google` does not
 * match `GOOGLEPLAY` unless the keyword itself is written that way.
 */
object SubscriptionKeywords {
    const val MAX_LENGTH = 40

    val defaultKeywords: List<String> = listOf(
        "OpenAI",
        "ChatGPT",
        "GoDaddy",
        "Netflix",
        "Spotify",
        "Apple",
        "Google",
        "Microsoft",
        "Adobe",
        "Canva",
        "GitHub",
        "Notion",
        "Dropbox",
        "Zoom",
    )

    fun normalize(value: String): String =
        value.trim().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    fun isValid(value: String): Boolean =
        value.isNotBlank() && value.length <= MAX_LENGTH && normalize(value).isNotEmpty()

    fun contains(keywords: List<String>, candidate: String): Boolean {
        val target = normalize(candidate)
        return keywords.any { normalize(it) == target }
    }

    /** True when [merchant] contains [keyword] as a whole token sequence. */
    fun matches(merchant: String, keyword: String): Boolean {
        val target = normalize(keyword)
        if (target.isEmpty()) return false
        val tokens = tokenize(merchant)
        // A keyword can span adjacent tokens, so `ADOBE SYSTEMS` matches the merchant text
        // `ADOBE SYSTEMS IRELAND`.
        for (start in tokens.indices) {
            val joined = StringBuilder()
            for (index in start until tokens.size) {
                joined.append(tokens[index])
                if (joined.length >= target.length) break
            }
            if (joined.toString() == target) return true
        }
        return false
    }

    fun matchesAny(merchant: String, keywords: List<String>): Boolean =
        keywords.any { matches(merchant, it) }

    private fun tokenize(value: String): List<String> =
        value.uppercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.isNotEmpty() }
}
