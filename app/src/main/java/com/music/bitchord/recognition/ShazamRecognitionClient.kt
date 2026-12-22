package com.music.bitchord.recognition

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

/** Sends only an audio fingerprint to Shazam; microphone recordings are never uploaded or saved. */
object ShazamRecognitionClient {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client by lazy {
        HttpClient(OkHttp) {
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 30_000
                connectTimeoutMillis = 10_000
                socketTimeoutMillis = 30_000
            }
        }
    }

    suspend fun recognize(signature: String, sampleDurationMs: Long): Result<RecognitionResult> {
        if (signature.isBlank() || sampleDurationMs <= 0L) {
            return Result.failure(IllegalArgumentException("Audio fingerprint is empty."))
        }
        val timestamp = System.currentTimeMillis() / 1000L
        val payload = buildJsonObject {
            put("geolocation", buildJsonObject {
                put("altitude", 0)
                put("latitude", 0)
                put("longitude", 0)
            })
            put("signature", buildJsonObject {
                put("samplems", sampleDurationMs)
                put("timestamp", timestamp)
                put("uri", signature)
            })
            put("timestamp", timestamp)
            put("timezone", "Asia/Kolkata")
        }.toString()
        var lastFailure: Exception? = null
        for (attempt in 0 until 3) {
            try {
                val tagId = UUID.randomUUID().toString().uppercase()
                val requestId = UUID.randomUUID().toString()
                val response = client.post("https://amp.shazam.com/discovery/v5/en/IN/android/-/tag/$tagId/$requestId") {
                    parameter("sync", "true")
                    parameter("webv3", "true")
                    parameter("sampling", "true")
                    parameter("connected", "")
                    parameter("shazamapiversion", "v3")
                    parameter("sharehub", "true")
                    parameter("video", "v3")
                    header(HttpHeaders.UserAgent, "NOVA-MUSIC/1.0 Android")
                    header(HttpHeaders.AcceptLanguage, "en_IN")
                    accept(ContentType.Application.Json)
                    contentType(ContentType.Application.Json)
                    setBody(payload)
                }
                val body = response.bodyAsText().take(1_000_000)
                if (!response.status.isSuccess()) {
                    when (response.status.value) {
                        404 -> return Result.failure(IllegalStateException("No match found. Try clearer audio."))
                        429 -> lastFailure = IllegalStateException("Recognition is rate-limited. Try again shortly.")
                        in 500..599 -> lastFailure = IllegalStateException("Shazam recognition is temporarily unavailable.")
                        else -> return Result.failure(IllegalStateException("Recognition failed (HTTP ${response.status.value})."))
                    }
                    if (attempt < 2) delay(if (response.status.value == 429) 1_500L * (attempt + 1) else 1_000L * (attempt + 1))
                    continue
                }
                val root = json.parseToJsonElement(body).jsonObject
                val track = root["track"]?.jsonObject ?: return Result.failure(IllegalStateException("No match found."))
                val title = track["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val artist = track["subtitle"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (title.isBlank()) return Result.failure(IllegalStateException("No match found."))
                val sections = track["sections"]?.jsonArray.orEmpty()
                fun metadata(label: String): String? = sections.asSequence()
                    .mapNotNull { runCatching { it.jsonObject["metadata"]?.jsonArray }.getOrNull() }
                    .flatten()
                    .mapNotNull { runCatching { it.jsonObject }.getOrNull() }
                    .firstNotNullOfOrNull { item ->
                        val name = item["title"]?.jsonPrimitive?.contentOrNull ?: return@firstNotNullOfOrNull null
                        if (name.equals(label, ignoreCase = true)) item["text"]?.jsonPrimitive?.contentOrNull else null
                    }
                val images = track["images"]?.jsonObject
                return Result.success(
                    RecognitionResult(
                        trackId = track["key"]?.jsonPrimitive?.contentOrNull ?: root["tagid"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        title = title,
                        artist = artist,
                        album = metadata("Album"),
                        coverArtUrl = images?.get("coverart")?.jsonPrimitive?.contentOrNull,
                        coverArtHqUrl = images?.get("coverarthq")?.jsonPrimitive?.contentOrNull,
                        genre = track["genres"]?.jsonObject?.get("primary")?.jsonPrimitive?.contentOrNull,
                        releaseDate = metadata("Released"),
                        label = metadata("Label"),
                        lyrics = null,
                        shazamUrl = track["url"]?.jsonPrimitive?.contentOrNull,
                        appleMusicUrl = null,
                        spotifyUrl = null,
                        isrc = track["isrc"]?.jsonPrimitive?.contentOrNull,
                    )
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                lastFailure = failure
                if (attempt < 2) delay(750L * (attempt + 1))
            }
        }
        return Result.failure(lastFailure ?: IllegalStateException("Music recognition failed."))
    }
}
