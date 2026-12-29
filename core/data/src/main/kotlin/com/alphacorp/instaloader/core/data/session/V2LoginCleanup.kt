package com.alphacorp.instaloader.core.data.session

import android.content.Context
import android.util.Log
import com.alphacorp.instaloader.core.common.IoDispatcher
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Deletes the Instagram login of version 2, which kept it unencrypted in app storage and which
 * nothing in this version reads or removes. Safe to run on every start.
 */
class V2LoginCleanup @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:IoDispatcher private val io: CoroutineDispatcher,
) {
    suspend fun run() = withContext(io) {
        deleteV2Sessions(context.filesDir)
        val prefs = File(context.applicationInfo.dataDir, "shared_prefs/$V2_PREFS.xml")
        if (!prefs.exists()) return@withContext
        context.deleteSharedPreferences(V2_PREFS)
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(V2_MASTER_KEY)
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Could not remove the old key", e)
        } catch (e: IOException) {
            Log.w(TAG, "Could not remove the old key", e)
        }
    }

    private companion object {
        const val TAG = "V2LoginCleanup"
        const val V2_PREFS = "instaloader_session"
        const val V2_MASTER_KEY = "_androidx_security_master_key_"
    }
}

/** Removes `sessions/session-<user>` files, and the folder once it is empty. */
internal fun deleteV2Sessions(filesDir: File) {
    val dir = File(filesDir, "sessions")
    dir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("session-") }.forEach { it.delete() }
    if (dir.isDirectory) dir.delete()
}
