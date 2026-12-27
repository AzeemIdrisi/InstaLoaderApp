package com.alphacorp.instaloader.core.data.session

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Seals the stored login so it is unreadable outside this device and app. */
interface SessionCipher {
    /** @throws GeneralSecurityException or [ProviderException] when the device keystore fails. */
    fun encrypt(plain: ByteArray): ByteArray

    /**
     * Returns null when [sealed] can never be opened again, for example after a restore to a new
     * device.
     *
     * @throws GeneralSecurityException or [ProviderException] when the keystore does not work right
     * now; the same data may open later.
     */
    fun decrypt(sealed: ByteArray): ByteArray?
}

/**
 * AES-256-GCM with a key that never leaves the Android keystore. Sealed form:
 * one version byte, one IV-length byte, the IV, then the ciphertext with its tag.
 */
@Singleton
class KeystoreSessionCipher @Inject constructor() : SessionCipher {

    @Synchronized
    override fun encrypt(plain: ByteArray): ByteArray = try {
        seal(plain, existingKey() ?: createKey())
    } catch (_: GeneralSecurityException) {
        // A key that exists but no longer works is replaced; a second failure is reported.
        seal(plain, replaceKey())
    } catch (_: ProviderException) {
        seal(plain, replaceKey())
    }

    @Synchronized
    override fun decrypt(sealed: ByteArray): ByteArray? {
        if (sealed.size < HEADER_SIZE || sealed[0] != FORMAT_VERSION) return null
        val ivLength = sealed[1].toInt()
        if (ivLength <= 0 || sealed.size <= HEADER_SIZE + ivLength) return null
        return try {
            val key = existingKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, HEADER_SIZE, ivLength))
            cipher.doFinal(sealed, HEADER_SIZE + ivLength, sealed.size - HEADER_SIZE - ivLength)
        } catch (_: AEADBadTagException) {
            null
        } catch (_: KeyPermanentlyInvalidatedException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun seal(plain: ByteArray, key: SecretKey): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // The keystore picks the IV; supplying one is not allowed for this key.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)
        return byteArrayOf(FORMAT_VERSION, iv.size.toByte()) + iv + ciphertext
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun existingKey(): SecretKey? = keyStore().getKey(KEY_ALIAS, null) as? SecretKey

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private fun replaceKey(): SecretKey {
        keyStore().deleteEntry(KEY_ALIAS)
        return createKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "instaloader_session"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val FORMAT_VERSION: Byte = 1
        const val HEADER_SIZE = 2
    }
}
