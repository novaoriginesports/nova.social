package com.music.bitchord.ai

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Downloads an optional GGUF model into app-private storage.
 *
 * A model is considered ready only after its byte count and SHA-256 digest
 * match the descriptor. The caller must supply a verified HTTPS URL and the
 * published checksum for the exact model artifact; no default model URL is
 * intentionally hard-coded here.
 */
class NovaModelDownloadManager(context: Context) {
    private val modelDirectory = File(context.applicationContext.filesDir, "nova-ai/models")
    private val mutableState = MutableStateFlow<NovaModelDownloadState>(NovaModelDownloadState.Idle)
    val state: StateFlow<NovaModelDownloadState> = mutableState

    /**
     * Restores the Ready state after app/process recreation.
     *
     * A file is never trusted merely because it exists: its exact size and
     * SHA-256 are checked again before the UI can offer it as installed.
     */
    suspend fun refreshInstalledModel(model: NovaModelArtifact): File? = withContext(Dispatchers.IO) {
        val validationError = validateNovaModelArtifact(model)
        if (validationError != null) {
            mutableState.value = NovaModelDownloadState.Failed(validationError)
            return@withContext null
        }
        val file = File(modelDirectory, "${model.id}.gguf")
        val verified = runCatching {
            file.isFile &&
                file.length() == model.expectedBytes &&
                sha256(file).equals(model.sha256, ignoreCase = true)
        }.getOrDefault(false)
        if (verified) {
            mutableState.value = NovaModelDownloadState.Ready(file)
            file
        } else {
            if (file.exists()) file.delete()
            mutableState.value = NovaModelDownloadState.Idle
            null
        }
    }

    suspend fun download(model: NovaModelArtifact): Result<File> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        val validationError = validateNovaModelArtifact(model)
        if (validationError != null) {
            return@withContext Result.failure(IllegalArgumentException(validationError))
        }
        val safeId = model.id

        val destination = File(modelDirectory, "$safeId.gguf")
        val partial = File(modelDirectory, "$safeId.gguf.part")
        try {
            modelDirectory.mkdirs()
            if (destination.isFile && destination.length() == model.expectedBytes &&
                sha256(destination).equals(model.sha256, ignoreCase = true)
            ) {
                mutableState.value = NovaModelDownloadState.Ready(destination)
                return@withContext Result.success(destination)
            }

            val usable = modelDirectory.usableSpace
            if (usable < model.expectedBytes + (16L * 1024 * 1024)) {
                throw IOException("Not enough free storage for this model.")
            }

            mutableState.value = NovaModelDownloadState.Downloading(0L, model.expectedBytes)
            connection = openVerifiedHttpsConnection(URL(model.url))
            if (connection.responseCode !in 200..299) {
                throw IOException("Model server returned HTTP ${connection.responseCode}.")
            }
            val declaredLength = connection.contentLengthLong
            if (declaredLength > 0L && declaredLength != model.expectedBytes) {
                throw IOException("Downloaded model size does not match the expected size.")
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var received = 0L
            connection.inputStream.buffered().use { input ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        received += count
                        if (received > model.expectedBytes) {
                            throw IOException("Model download exceeded the expected size.")
                        }
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                        mutableState.value = NovaModelDownloadState.Downloading(received, model.expectedBytes)
                    }
                    output.flush()
                }
            }

            if (received != model.expectedBytes) {
                throw IOException("Model download was incomplete.")
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualHash.equals(model.sha256, ignoreCase = true)) {
                throw IOException("Model SHA-256 verification failed.")
            }
            if (destination.exists() && !destination.delete()) {
                throw IOException("Could not replace the previous model file.")
            }
            if (!partial.renameTo(destination)) {
                throw IOException("Could not finalize the downloaded model.")
            }
            mutableState.value = NovaModelDownloadState.Ready(destination)
            Result.success(destination)
        } catch (cancelled: CancellationException) {
            partial.delete()
            mutableState.value = NovaModelDownloadState.Idle
            throw cancelled
        } catch (failure: Exception) {
            partial.delete()
            mutableState.value = NovaModelDownloadState.Failed(failure.message ?: "Model download failed.")
            Result.failure(failure)
        } finally {
            connection?.disconnect()
        }
    }

    fun deleteModel(modelId: String): Boolean {
        if (!modelId.matches(Regex("[A-Za-z0-9._-]{1,80}"))) return false
        val file = File(modelDirectory, "$modelId.gguf")
        val deleted = !file.exists() || file.delete()
        if (deleted) mutableState.value = NovaModelDownloadState.Idle
        return deleted
    }


    /**
     * Follow common model-host redirects (for example, a model registry to a
     * CDN) without allowing HTTPS to downgrade to clear-text HTTP.
     */
    private fun openVerifiedHttpsConnection(initialUrl: URL): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS + 1) { redirectCount ->
            if (!currentUrl.protocol.equals("https", ignoreCase = true)) {
                throw IOException("Model download redirects must remain HTTPS.")
            }
            val current = (currentUrl.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("Accept", "application/octet-stream")
            }
            current.connect()
            val status = current.responseCode
            if (status in REDIRECT_CODES) {
                val location = current.getHeaderField("Location")
                current.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Model server returned a redirect without a destination.")
                }
                if (redirectCount == MAX_REDIRECTS) {
                    throw IOException("Model server exceeded the redirect limit.")
                }
                currentUrl = URL(currentUrl, location)
            } else {
                return current
            }
        }
        throw IOException("Could not resolve model download URL.")
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        val REDIRECT_CODES = setOf(
            HttpURLConnection.HTTP_MOVED_PERM,
            HttpURLConnection.HTTP_MOVED_TEMP,
            HttpURLConnection.HTTP_SEE_OTHER,
            307,
            308,
        )
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

data class NovaModelArtifact(
    val id: String,
    val url: String,
    val expectedBytes: Long,
    val sha256: String,
    val license: String,
)

sealed interface NovaModelDownloadState {
    data object Idle : NovaModelDownloadState
    data class Downloading(val receivedBytes: Long, val totalBytes: Long) : NovaModelDownloadState
    data class Ready(val file: File) : NovaModelDownloadState
    data class Failed(val reason: String) : NovaModelDownloadState
}


/** Pure metadata validation, kept separate so security rules can be unit-tested. */
internal fun validateNovaModelArtifact(model: NovaModelArtifact): String? {
    if (!model.id.matches(Regex("[A-Za-z0-9._-]{1,80}"))) {
        return "Invalid model identifier."
    }
    val parsedUrl = runCatching { URL(model.url) }.getOrNull()
    if (parsedUrl == null ||
        !parsedUrl.protocol.equals("https", ignoreCase = true) ||
        parsedUrl.host.isNullOrBlank() ||
        parsedUrl.userInfo != null
    ) {
        return "Model downloads require a valid HTTPS URL without embedded credentials."
    }
    if (model.expectedBytes <= 0L || !model.sha256.matches(Regex("[a-fA-F0-9]{64}"))) {
        return "A valid model size and SHA-256 checksum are required."
    }
    return null
}
