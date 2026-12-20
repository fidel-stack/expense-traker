package com.xyrospace.expensetracker.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Module
import dagger.Provides
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn

/** Every test gets a new graph in the same process, but a file may only be open once. */
@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [PreferencesModule::class])
object TestPreferencesModule {
    private var shared: DataStore<Preferences>? = null

    @Provides
    @Synchronized
    fun providePreferencesDataStore(
        @ApplicationContext context: Context,
    ): DataStore<Preferences> = shared ?: PreferenceDataStoreFactory.create(
        produceFile = { context.preferencesDataStoreFile("test_preferences") },
    ).also { shared = it }
}
