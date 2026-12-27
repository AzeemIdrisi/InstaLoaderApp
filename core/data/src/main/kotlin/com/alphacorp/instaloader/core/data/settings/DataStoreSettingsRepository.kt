package com.alphacorp.instaloader.core.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.data.di.SettingsStore
import com.alphacorp.instaloader.core.model.AppSettings
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

@Singleton
class DataStoreSettingsRepository @Inject constructor(
    @param:SettingsStore private val store: DataStore<Preferences>,
) : SettingsRepository {

    // An unreadable store falls back to defaults instead of failing every screen that reads it.
    override val settings: Flow<AppSettings> = store.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { it.toAppSettings() }
        .distinctUntilChanged()

    override suspend fun current(): AppSettings = settings.first()

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        store.updateData { prefs ->
            val before = prefs.toAppSettings()
            val after = transform(before)
            if (after == before) {
                prefs
            } else {
                prefs.toMutablePreferences().apply { writeAppSettings(after) }.toPreferences()
            }
        }
    }
}
