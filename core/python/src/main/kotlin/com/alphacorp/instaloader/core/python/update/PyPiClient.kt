package com.alphacorp.instaloader.core.python.update

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.SerializationException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** pypi.org could not be reached or sent something that is not usable. */
internal class PyPiException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The downloaded file is not the one PyPI describes. */
internal class HashMismatchException : IOException("SHA-256 does not match")

internal class PyPiClient @Inject constructor(@EngineHttpClient private val client: OkHttpClient) {

    /** @throws PyPiException */
    suspend fun project(pypiName: String): ProjectIndex =
        parsing { PyPiIndex.parse(text(url(pypiName, "json"))) }

    /** @throws PyPiException */
    suspend fun requiresDist(pypiName: String, version: String): List<String> =
        parsing { PyPiIndex.parseRequiresDist(text(url(pypiName, version, "json"))) }

    /**
     * Downloads [wheel] to [target] and checks its hash. [target] is left behind on failure for
     * the caller to delete.
     *
     * @throws PyPiException when the transfer fails
     * @throws HashMismatchException when the content is not what PyPI announced
     * @throws IOException when [target] cannot be written
     */
    suspend fun download(wheel: WheelFile, target: File) {
        val request = Request.Builder().url(wheel.url).build()
        val actual = execute(request) { response -> copyHashing(response, target) }
        if (!actual.equals(wheel.sha256, ignoreCase = true)) throw HashMismatchException()
    }

    private fun copyHashing(response: Response, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        target.outputStream().use { output ->
            val input = response.body.byteStream()
            while (true) {
                val read = try {
                    input.read(buffer)
                } catch (error: IOException) {
                    throw PyPiException("Download interrupted: ${error.message}", error)
                }
                if (read < 0) break
                total += read
                if (total > MAX_WHEEL_BYTES) throw PyPiException("The file is larger than an engine can be")
                digest.update(buffer, 0, read)
                output.write(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private suspend fun text(url: HttpUrl): String {
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        return execute(request) { response ->
            try {
                response.body.string()
            } catch (error: IOException) {
                throw PyPiException("Response interrupted: ${error.message}", error)
            }
        }
    }

    private inline fun <T> parsing(block: () -> T): T = try {
        block()
    } catch (error: SerializationException) {
        throw PyPiException("Unexpected answer from PyPI", error)
    }

    /** Runs [read] on OkHttp's thread; cancelling the coroutine aborts the transfer. */
    private suspend fun <T> execute(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(PyPiException("No answer from ${request.url.host}: ${e.message}", e))
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(
                        runCatching {
                            response.use {
                                if (!it.isSuccessful) throw PyPiException("HTTP ${it.code} from ${request.url.host}")
                                read(it)
                            }
                        },
                    )
                }
            })
        }

    private fun url(vararg segments: String): HttpUrl =
        BASE_URL.newBuilder().apply { segments.forEach { addPathSegment(it) } }.build()

    private companion object {
        const val MAX_WHEEL_BYTES = 100L * 1024 * 1024
        val BASE_URL = "https://pypi.org/pypi".toHttpUrl()
    }
}
