package com.alphacorp.instaloader.core.data.settings

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first

/**
 * Copies the settings of the version 2 app into the new store the first time it is opened.
 * The old files are left where they are; nothing reads them afterwards.
 *
 * [readOldValues] returns the old preferences keyed by name, or an empty map when there are none.
 */
internal class V2SettingsMigration(
    private val readOldValues: suspend () -> Map<String, Any?>,
) : DataMigration<Preferences> {

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[SettingsKeys.V2_MIGRATED] != true

    override suspend fun migrate(currentData: Preferences): Preferences {
        val old = readOldValues()
        val result = currentData.toMutablePreferences()
        if (old.isNotEmpty()) {
            result.writeAppSettings(mapV2Settings(old, currentData.toAppSettings()))
        }
        result[SettingsKeys.V2_MIGRATED] = true
        return result.toPreferences()
    }

    override suspend fun cleanUp() = Unit

    companion object {
        fun forContext(context: Context): V2SettingsMigration = V2SettingsMigration {
            readPreferencesFile(context.preferencesDataStoreFile(V2Stores.OPTIONS)) +
                readPreferencesFile(context.preferencesDataStoreFile(V2Stores.LOCATION))
        }
    }
}

/**
 * Reads a preferences file once through a short-lived DataStore. Any failure (corrupt file,
 * unreadable disk) gives an empty map: losing old settings is better than blocking the new store.
 */
internal suspend fun readPreferencesFile(file: File): Map<String, Any?> {
    if (!file.exists()) return emptyMap()
    val job = Job()
    return try {
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
        store.data.first().asMap().mapKeys { it.key.name }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyMap()
    } finally {
        // DataStore allows one open instance per file; ending the scope releases this one.
        job.cancelAndJoin()
    }
}
