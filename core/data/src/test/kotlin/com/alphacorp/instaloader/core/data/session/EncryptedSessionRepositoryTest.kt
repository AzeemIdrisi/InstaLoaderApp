package com.alphacorp.instaloader.core.data.session

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.alphacorp.instaloader.core.model.LoginState
import com.alphacorp.instaloader.core.model.Session
import com.alphacorp.instaloader.core.model.SessionCookie
import java.nio.file.Files
import java.security.GeneralSecurityException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EncryptedSessionRepositoryTest {
    private val folder = Files.createTempDirectory("session").toFile()
    private var failure: Exception? = null
    private var openable = true
    private val cipher = object : SessionCipher {
        override fun encrypt(plain: ByteArray) = plain.reversedArray()
        override fun decrypt(sealed: ByteArray): ByteArray? {
            failure?.let { throw it }
            return if (openable) sealed.reversedArray() else null
        }
    }
    private val repository = EncryptedSessionRepository(
        PreferenceDataStoreFactory.create { folder.resolve("session.preferences_pb") },
        cipher, { 0L }, Dispatchers.IO,
    )

    private fun login(id: String) = Session("me", "1", listOf(SessionCookie("sessionid", id)))

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun `an old download cannot expire a newer login`() = runBlocking {
        repository.save(login("new"))

        repository.markExpired(login("old"))
        assertEquals(LoginState.LoggedIn("me"), repository.loginState.first())

        repository.markExpired(login("new"))
        assertEquals(LoginState.Expired("me"), repository.loginState.first())
        assertNull(repository.usableSession())
    }

    @Test
    fun `a keystore that fails for now does not cost the login`() = runBlocking {
        repository.save(login("a"))

        failure = GeneralSecurityException("busy")
        assertNull(repository.session())
        failure = null

        assertNotNull(repository.session())
    }

    @Test
    fun `a login that can never be opened again is dropped`() = runBlocking {
        repository.save(login("a"))

        openable = false
        assertNull(repository.session())
        openable = true

        assertNull(repository.session())
    }
}
