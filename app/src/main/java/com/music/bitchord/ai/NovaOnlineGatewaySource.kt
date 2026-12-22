package com.music.bitchord.ai

import io.ktor.client.HttpClient
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Client for NOVA's own OpenAI-compatible streaming gateway.
 *
 * The gateway URL is public configuration; provider secrets must remain on the
 * server. This class deliberately has no API-key parameter or auth UI.
 */
class NovaOnlineGatewaySource(
    private val gatewayBaseUrl: String,
    private val client: HttpClient,
    private val model: String = "nova-default",
) : NovaAiSource {
    override val id: String = "nova-online"
    override val displayName: String = "NOVA AI"
    override val kind: NovaAiSourceKind = NovaAiSourceKind.ONLINE

    override suspend fun isConfigured(): Boolean =
        gatewayBaseUrl.length <= MAX_URL_LENGTH && runCatching {
            val url = java.net.URL(gatewayBaseUrl)
            val secure = url.protocol.equals("https", ignoreCase = true)
            val localTestEndpoint = url.protocol.equals("http", ignoreCase = true) &&
                url.host in setOf("localhost", "127.0.0.1")
            (secure || localTestEndpoint) && url.host.isNotBlank() && url.userInfo == null
        }.getOrDefault(false)

    override fun streamReply(messages: List<NovaAiMessage>): Flow<String> = flow {
        require(messages.isNotEmpty()) { "At least one message is required." }
        require(messages.size <= MAX_MESSAGES) { "Conversation is too long." }
        require(messages.all { it.content.length <= MAX_MESSAGE_CHARS }) {
            "A chat message exceeds the size limit."
        }
        check(isConfigured()) { "NOVA online service is not configured in this build." }

        val payload = buildJsonObject {
            put("model", model)
            put("stream", true)
            putJsonArray("messages") {
                messages.forEach { message ->
                    add(buildJsonObject {
                        put("role", message.role)
                        put("content", message.content)
                    })
                }
            }
        }.toString()

        withTimeout(REQUEST_TIMEOUT_MS) {
            val response = client.post("${gatewayBaseUrl.trimEnd('/')}/v1/chat/completions") {
                header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                accept(ContentType.Text.EventStream)
                setBody(payload)
            }

            if (response.status != HttpStatusCode.OK) {
                val detail = runCatching { response.bodyAsText() }
                    .getOrDefault("")
                    .take(MAX_ERROR_CHARS)
                throw IllegalStateException(
                    "NOVA AI service returned HTTP ${response.status.value}" +
                        if (detail.isBlank()) "." else ": $detail",
                )
            }

            val channel = response.bodyAsChannel()
            while (true) {
                val line = channel.readUTF8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty()) continue
                if (data == "[DONE]") break

                val root = runCatching { Json.parseToJsonElement(data) }
                    .getOrElse { throw IllegalStateException("NOVA gateway sent invalid event data.", it) }
                val choice = root
                    .let { it as? kotlinx.serialization.json.JsonObject }
                    ?.get("choices")
                    ?.let { it as? kotlinx.serialization.json.JsonArray }
                    ?.firstOrNull()
                    ?.let { it as? kotlinx.serialization.json.JsonObject }
                val delta = choice?.get("delta") as? kotlinx.serialization.json.JsonObject
                val token = delta?.get("content")
                    ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
                    ?.contentOrNull
                if (!token.isNullOrEmpty()) emit(token)

                val error = (root as? kotlinx.serialization.json.JsonObject)?.get("error")
                if (error != null) {
                    throw IllegalStateException("NOVA AI gateway reported a generation error.")
                }
            }
        }
    }

    private companion object {
        const val MAX_URL_LENGTH = 2_048
        const val MAX_MESSAGES = 40
        const val MAX_MESSAGE_CHARS = 16_000
        const val MAX_ERROR_CHARS = 500
        const val REQUEST_TIMEOUT_MS = 120_000L
    }
}
