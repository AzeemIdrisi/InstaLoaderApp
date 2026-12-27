package com.alphacorp.instaloader.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.alphacorp.instaloader.core.common.IoDispatcher
import com.alphacorp.instaloader.core.data.DefaultFileExistenceChecker
import com.alphacorp.instaloader.core.data.FileExistenceChecker
import com.alphacorp.instaloader.core.data.JobRepository
import com.alphacorp.instaloader.core.data.RoomJobRepository
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.data.SettingsRepository
import com.alphacorp.instaloader.core.data.db.InstaLoaderDatabase
import com.alphacorp.instaloader.core.data.db.JobDao
import com.alphacorp.instaloader.core.data.db.SavedItemDao
import com.alphacorp.instaloader.core.data.session.EncryptedSessionRepository
import com.alphacorp.instaloader.core.data.session.KeystoreSessionCipher
import com.alphacorp.instaloader.core.data.session.SessionCipher
import com.alphacorp.instaloader.core.data.settings.DataStoreSettingsRepository
import com.alphacorp.instaloader.core.data.settings.V2SettingsMigration
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** The preferences store holding [com.alphacorp.instaloader.core.model.AppSettings]. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SettingsStore

/** The preferences store holding the encrypted Instagram login. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SessionStore

@Module
@InstallIn(SingletonComponent::class)
abstract class DataBindingsModule {
    @Binds @Singleton
    abstract fun jobRepository(impl: RoomJobRepository): JobRepository

    @Binds @Singleton
    abstract fun settingsRepository(impl: DataStoreSettingsRepository): SettingsRepository

    @Binds @Singleton
    abstract fun sessionRepository(impl: EncryptedSessionRepository): SessionRepository

    @Binds @Singleton
    abstract fun fileExistenceChecker(impl: DefaultFileExistenceChecker): FileExistenceChecker

    @Binds @Singleton
    abstract fun sessionCipher(impl: KeystoreSessionCipher): SessionCipher
}

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    private const val SETTINGS_STORE_NAME = "settings"
    private const val SESSION_STORE_NAME = "session"

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): InstaLoaderDatabase =
        Room.databaseBuilder(context, InstaLoaderDatabase::class.java, InstaLoaderDatabase.NAME)
            .addMigrations(*InstaLoaderDatabase.MIGRATIONS)
            .build()

    @Provides @Singleton
    fun jobDao(database: InstaLoaderDatabase): JobDao = database.jobDao()

    @Provides @Singleton
    fun savedItemDao(database: InstaLoaderDatabase): SavedItemDao = database.savedItemDao()

    @Provides @Singleton @SettingsStore
    fun settingsStore(
        @ApplicationContext context: Context,
        @IoDispatcher io: CoroutineDispatcher,
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        migrations = listOf(V2SettingsMigration.forContext(context)),
        scope = CoroutineScope(io + SupervisorJob()),
        produceFile = { context.preferencesDataStoreFile(SETTINGS_STORE_NAME) },
    )

    @Provides @Singleton @SessionStore
    fun sessionStore(
        @ApplicationContext context: Context,
        @IoDispatcher io: CoroutineDispatcher,
    ): DataStore<Preferences> = PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = CoroutineScope(io + SupervisorJob()),
        produceFile = { context.preferencesDataStoreFile(SESSION_STORE_NAME) },
    )
}
