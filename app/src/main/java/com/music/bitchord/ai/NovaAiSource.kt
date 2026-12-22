package com.music.bitchord.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow

/**
 * A chat source is one independently replaceable AI backend, just as a music
 * source resolves tracks. Implementations must keep credentials out of logs.
 */
interface NovaAiSource {
    val id: String
    val displayName: String
    val kind: NovaAiSourceKind

    /** A cheap local/configuration check; must not start a generation request. */
    suspend fun isConfigured(): Boolean

    /** Stream response chunks. Throw on HTTP, protocol, or provider errors. */
    fun streamReply(messages: List<NovaAiMessage>): Flow<String>
}

enum class NovaAiSourceKind {
    ONLINE,
    ON_DEVICE,
}

data class NovaAiMessage(
    val role: String,
    val content: String,
) {
    init {
        require(role in setOf("system", "user", "assistant")) {
            "Unsupported chat role: $role"
        }
        // Empty assistant content is a transient streaming placeholder in the UI.
        // The online client/server reject empty user input before provider calls.
        require(content.length <= 16_000) { "Chat message is too long." }
    }
}

/** Public metadata only. Secrets and user-specific settings belong in secure storage. */
data class NovaAiSourceDescriptor(
    val id: String,
    val name: String,
    val kind: NovaAiSourceKind,
    val requiresUserCredential: Boolean,
    val description: String,
)

/**
 * Routes to configured sources in priority order.
 *
 * Failover is allowed only before the first response token. Once text has been
 * emitted, switching providers could duplicate or contradict the partial answer.
 */
class NovaAiSourceRouter(
    private val sourcesInPriorityOrder: List<NovaAiSource>,
) {
    fun streamReply(messages: List<NovaAiMessage>): Flow<String> = flow {
        require(messages.isNotEmpty()) { "At least one chat message is required." }
        val failures = mutableListOf<String>()

        for (source in sourcesInPriorityOrder) {
            currentCoroutineContext().ensureActive()
            val configured = try {
                source.isConfigured()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failures += "${source.displayName}: ${failure.message ?: "configuration check failed"}"
                false
            }
            if (!configured) continue

            var emittedAnyChunk = false
            try {
                source.streamReply(messages).collect { chunk ->
                    if (chunk.isNotEmpty()) {
                        emittedAnyChunk = true
                        emit(chunk)
                    }
                }
                return@flow
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (emittedAnyChunk) throw failure
                failures += "${source.displayName}: ${failure.message ?: "request failed"}"
            }
        }

        val detail = failures.takeIf { it.isNotEmpty() }?.joinToString("; ")
            ?: "No AI source is configured."
        throw IllegalStateException("All NOVA AI sources are unavailable. $detail")
    }
}
