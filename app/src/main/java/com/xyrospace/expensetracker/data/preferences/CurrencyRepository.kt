package com.xyrospace.expensetracker.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.xyrospace.expensetracker.data.model.DEFAULT_CURRENCY
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The currency totals are reported in and new manual transactions are recorded in.
 *
 * Choosing another one never converts anything: each transaction keeps the currency it was made in.
 */
@Singleton
class CurrencyRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    val currency: Flow<String> = dataStore.data
        .map { preferences -> preferences[CURRENCY]?.takeIf { it in SUPPORTED } ?: DEFAULT_CURRENCY }
        .distinctUntilChanged()

    suspend fun setCurrency(code: String) {
        require(code in SUPPORTED) { "Unsupported currency: $code" }
        dataStore.edit { it[CURRENCY] = code }
    }

    companion object {
        private val CURRENCY = stringPreferencesKey("main_currency")

        val SUPPORTED: List<String> = listOf(
            "KES", "UGX", "TZS", "RWF", "ETB", "ZAR", "NGN", "GHS", "USD", "EUR", "GBP", "AED", "INR",
        )
    }
}
