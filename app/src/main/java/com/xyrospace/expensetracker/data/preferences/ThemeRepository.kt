package com.xyrospace.expensetracker.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class ThemeMode(val storageValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    fun isDark(systemIsDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemIsDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        /** Anything unknown follows the phone, which is also the default. */
        fun fromStorage(value: String?): ThemeMode =
            entries.firstOrNull { it.storageValue == value } ?: SYSTEM
    }
}

@Singleton
class ThemeRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    val mode: Flow<ThemeMode> = dataStore.data
        .map { preferences -> ThemeMode.fromStorage(preferences[THEME_MODE]) }
        .distinctUntilChanged()

    suspend fun setMode(mode: ThemeMode) {
        dataStore.edit { it[THEME_MODE] = mode.storageValue }
    }

    private companion object {
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }
}
