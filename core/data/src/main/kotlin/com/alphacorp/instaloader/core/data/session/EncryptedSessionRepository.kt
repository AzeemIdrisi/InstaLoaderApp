package com.alphacorp.instaloader.core.data.session

import kotlin.io.encoding.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.alphacorp.instaloader.core.common.Clock
import com.alphacorp.instaloader.core.common.IoDispatcher
import com.alphacorp.instaloader.core.data.CookieImportResult
import com.alphacorp.instaloader.core.data.SessionRepository
import com.alphacorp.instaloader.core.data.db.StorageJson
import com.alphacorp.instaloader.core.data.di.SessionStore
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.Session
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException

/** The login could not be written because the device keystore refused to encrypt it. */
class SessionStorageException(cause: Throwable) : IOException("The login could not be encrypted", cause)

/**
 * Keeps the Instagram login encrypted in a preferences store. The username, avatar and expired
 * flag are stored in the clear next to it so the login state can be shown without the keystore.
 *
 * [save] and [importCookiesTxt] throw an [IOException] when the login cannot be written.
 */
@Singleton
class EncryptedSessionRepository @Inject constructor(
    @param:SessionStore private val store: DataStore<Preferences>,
    private val cipher: SessionCipher,
    private val clock: Clock,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) : SessionRepository {

    private val verifyLock = Mutex()
    private var verified = false

    private val preferences: Flow<Preferences> = store.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }

    override val loginState: Flow<LoginState> = flow {
        verifyStoredLoginOnce()
        emitAll(preferences.map { it.toLoginState() })
    }.distinctUntilChanged()

    override suspend fun session(): Session? {
        val sealed = preferences.first()[Keys.SEALED_SESSION] ?: return null
        val session = try {
            withContext(io) { open(sealed) }
        } catch (_: GeneralSecurityException) {
            return null // the keystore may work again next time, so the login stays
        } catch (_: ProviderException) {
            return null
        }
        if (session == null) {
            // Unreadable (the key did not survive a restore, or the data is damaged): the login
            // is gone for good, so drop it. Only this exact value is dropped, in case a new login
            // was saved meanwhile.
            store.edit { prefs -> if (prefs[Keys.SEALED_SESSION] == sealed) prefs.clear() }
        }
        return session
    }

    override suspend fun usableSession(): Session? {
        if (preferences.first()[Keys.EXPIRED] == true) return null
        return session()?.takeIf { it.isUsable }
    }

    override suspend fun save(session: Session, avatarUrl: String?) {
        val sealed = withContext(io) { seal(session) }
        store.edit { prefs ->
            val sameAccount = session.username != null && prefs[Keys.USERNAME] == session.username
            val avatar = avatarUrl ?: prefs[Keys.AVATAR_URL]?.takeIf { sameAccount }
            prefs.clear()
            prefs[Keys.SEALED_SESSION] = sealed
            session.username?.let { prefs[Keys.USERNAME] = it }
            avatar?.let { prefs[Keys.AVATAR_URL] = it }
            prefs[Keys.EXPIRED] = false
        }
    }

    override suspend fun importCookiesTxt(text: String): CookieImportResult {
        val parsed = withContext(io) { CookiesTxtParser.parse(text) }
        if (parsed.parsedCount == 0) return CookieImportResult.NotACookieFile
        val session = sessionFromCookies(parsed.instagram, nowSeconds = clock.now() / MILLIS_PER_SECOND)
            ?: return CookieImportResult.NoInstagramLogin
        save(session)
        return CookieImportResult.Imported(session.username)
    }

    override suspend fun markExpired(session: Session) {
        val sealed = preferences.first()[Keys.SEALED_SESSION] ?: return
        // A long download may end with the login it started with, after the user logged in again.
        if (session()?.cookies != session.cookies) return
        store.edit { prefs -> if (prefs[Keys.SEALED_SESSION] == sealed) prefs[Keys.EXPIRED] = true }
    }

    override suspend fun logOut() {
        store.edit { it.clear() }
    }

    /** Drops a login that can no longer be decrypted, so it is not shown as logged in. */
    private suspend fun verifyStoredLoginOnce() {
        verifyLock.withLock {
            if (verified) return
            try {
                session()
            } catch (_: IOException) {
                // The store could not be changed now; session() tries again when it is next read.
            }
            verified = true
        }
    }

    private fun seal(session: Session): String {
        val plain = StorageJson.encodeToString(Session.serializer(), session).toByteArray(Charsets.UTF_8)
        val sealed = try {
            cipher.encrypt(plain)
        } catch (e: GeneralSecurityException) {
            throw SessionStorageException(e)
        } catch (e: ProviderException) {
            throw SessionStorageException(e)
        }
        return Base64.encode(sealed)
    }

    private fun open(sealed: String): Session? {
        val bytes = try {
            Base64.decode(sealed)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val plain = cipher.decrypt(bytes) ?: return null
        return try {
            StorageJson.decodeFromString(Session.serializer(), plain.toString(Charsets.UTF_8))
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun Preferences.toLoginState(): LoginState = when {
        !contains(Keys.SEALED_SESSION) -> LoginState.LoggedOut
        this[Keys.EXPIRED] == true -> LoginState.Expired(this[Keys.USERNAME])
        else -> LoginState.LoggedIn(this[Keys.USERNAME], this[Keys.AVATAR_URL])
    }

    private object Keys {
        val SEALED_SESSION = stringPreferencesKey("session")
        val USERNAME = stringPreferencesKey("username")
        val AVATAR_URL = stringPreferencesKey("avatar_url")
        val EXPIRED = booleanPreferencesKey("expired")
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1000L
    }
}
