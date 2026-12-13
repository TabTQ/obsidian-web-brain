package dev.brain.core.network

import dev.brain.core.model.Backlink
import dev.brain.core.model.CaptureResult
import dev.brain.core.model.DailyNote
import dev.brain.core.model.Health
import dev.brain.core.model.Me
import dev.brain.core.model.Note
import dev.brain.core.model.PairResult
import dev.brain.core.model.Pins
import dev.brain.core.model.Saved
import dev.brain.core.model.SearchResponse
import dev.brain.core.model.Tree
import dev.brain.core.model.VaultEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** An error the server answered with. [code] is the server's machine-readable reason. */
class BrainApiException(val status: Int, message: String, val code: String?) : IOException(message) {
    val isAuth: Boolean get() = status == 401
    val isScope: Boolean get() = status == 403 && code == "scope"
    val isStale: Boolean get() = status == 409 && code == "stale"
}

@Serializable
private data class ErrorBody(val error: String? = null, val code: String? = null)

/**
 * Talks to one brain server. Every request carries the device key as a bearer token.
 * Network calls run on the IO dispatcher.
 */
class BrainClient(
    baseUrl: String,
    private val key: String?,
    http: OkHttpClient = defaultHttp(),
) {
    private val base: HttpUrl = baseUrl.trimEnd('/').toHttpUrl()
    private val http = http
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    private fun url(path: String, vararg query: Pair<String, Any?>): HttpUrl {
        val b = base.newBuilder()
        path.trimStart('/').split('/').forEach { b.addPathSegment(it) }
        for ((k, v) in query) if (v != null) b.addQueryParameter(k, v.toString())
        return b.build()
    }

    private fun request(url: HttpUrl, method: String = "GET", body: RequestBody? = null, headers: Map<String, String> = emptyMap()): Request {
        val r = Request.Builder().url(url).method(method, body)
            .header("Accept", "application/json")
            .header("X-Brain-Request", "1")
            .header("User-Agent", "BrainAndroid/0.1")
        if (key != null) r.header("Authorization", "Bearer $key")
        headers.forEach { (k, v) -> r.header(k, v) }
        return r.build()
    }

    private fun jsonBody(obj: JsonObject): RequestBody = obj.toString().toRequestBody(JSON)

    private suspend fun <T> call(req: Request, ser: KSerializer<T>): T = withContext(Dispatchers.IO) {
        http.newCall(req).await().use { res ->
            val text = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                val err = runCatching { json.decodeFromString(ErrorBody.serializer(), text) }.getOrNull()
                throw BrainApiException(res.code, err?.error ?: "HTTP ${res.code}", err?.code)
            }
            json.decodeFromString(ser, text)
        }
    }

    private suspend inline fun <reified T> get(path: String, vararg query: Pair<String, Any?>): T =
        call(request(url(path, *query)), serializer())

    private suspend inline fun <reified T> send(method: String, path: String, body: JsonObject, headers: Map<String, String> = emptyMap()): T =
        call(request(url(path), method, jsonBody(body), headers), serializer())

    // ----- connection -----
    suspend fun health(): Health = get("api/v1/health")
    suspend fun me(): Me = get("api/v1/auth/me")

    /** Trade a one-time pairing code for this phone's own key. Needs no key. */
    suspend fun finishPairing(code: String, deviceName: String): PairResult =
        send("POST", "api/v1/devices/pair/finish", buildJsonObject { put("code", code); put("name", deviceName) })

    // ----- notes -----
    suspend fun tree(): Tree = get("api/v1/tree")
    suspend fun note(path: String): Note = get("api/v1/note", "path" to path)
    suspend fun backlinks(path: String): List<Backlink> = get("api/v1/backlinks", "path" to path)

    /** Save with the etag you read; the server refuses with [BrainApiException.isStale] if the note changed. */
    suspend fun save(path: String, content: String, etag: String?): Saved =
        send("PUT", "api/v1/note", buildJsonObject { put("path", path); put("content", content); if (etag != null) put("etag", etag) })

    suspend fun create(path: String, content: String): Saved =
        send("POST", "api/v1/note", buildJsonObject { put("path", path); put("content", content) })

    suspend fun search(query: String, limit: Int = 50): SearchResponse =
        get("api/v1/search", "q" to query, "limit" to limit, "sort" to "relevance")

    suspend fun daily(): DailyNote = send("POST", "api/v1/daily", buildJsonObject { })

    suspend fun pins(): Pins = get("api/v1/pins")
    suspend fun setPins(paths: List<String>): Pins =
        send("PUT", "api/v1/pins", buildJsonObject { put("paths", kotlinx.serialization.json.JsonArray(paths.map { kotlinx.serialization.json.JsonPrimitive(it) })) })

    /**
     * Quick capture. [idempotencyKey] makes retries safe: the server returns the first
     * result again instead of adding the text twice.
     */
    suspend fun capture(text: String, to: String, idempotencyKey: String, path: String? = null, title: String? = null): CaptureResult =
        send(
            "POST", "api/v1/capture",
            buildJsonObject { put("text", text); put("to", to); if (path != null) put("path", path); if (title != null) put("title", title) },
            mapOf("Idempotency-Key" to idempotencyKey),
        )

    /** Live vault changes over server-sent events. Completes with an error when the stream drops. */
    fun events(): Flow<VaultEvent> = callbackFlow {
        val sseHttp = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val req = request(url("api/v1/events")).newBuilder().header("Accept", "text/event-stream").build()
        val source = EventSources.createFactory(sseHttp).newEventSource(req, object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (type == "vault") runCatching { json.decodeFromString(VaultEvent.serializer(), data) }.onSuccess { trySend(it) }
            }
            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                close(t ?: BrainApiException(response?.code ?: 0, "Live updates stopped", null))
            }
            override fun onClosed(eventSource: EventSource) { close() }
        })
        awaitClose { source.cancel() }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) { cont.resume(response) }
        override fun onFailure(call: Call, e: IOException) { if (!cont.isCancelled) cont.resumeWithException(e) }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}
