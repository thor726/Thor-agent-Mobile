package com.thoragent.app.core.remote

import com.thoragent.app.core.push.PushPrefs
import com.thoragent.app.core.push.PushStatus
import com.thoragent.app.core.push.pushPairPayload
import com.thoragent.app.core.push.pushPrefsPayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * RemoteGateway — Thor di HP sebagai remote Thor di komputer (tahap 1,
 * tanpa relay). Pairing = alamat gateway + token sesi; token bukan API
 * key provider, provider/model tetap diatur di komputer dan HP memilih.
 */
data class Pairing(val baseUrl: String, val token: String) {
    companion object {
        /** Terima thor://pair?url=..&token=.., JSON {"url":..,"token":..}, atau alamat polos. */
        fun parse(raw: String, tokenFallback: String = ""): Pairing? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            if (text.startsWith("{")) {
                return try {
                    val obj = Json.parseToJsonElement(text).jsonObject
                    val url = (obj["url"] ?: obj["base_url"] ?: obj["gateway"])
                        ?.jsonPrimitive?.contentOrNull ?: return null
                    val token = obj["token"]?.jsonPrimitive?.contentOrNull ?: tokenFallback
                    Pairing(normalize(url), token.trim())
                } catch (e: Exception) { null }
            }
            if (text.startsWith("thor://")) {
                val query = text.substringAfter('?', "")
                val params = query.split('&').mapNotNull {
                    val parts = it.split('=', limit = 2)
                    if (parts.size == 2) parts[0] to URLDecoder.decode(parts[1], "UTF-8") else null
                }.toMap()
                val url = params["url"] ?: params["gateway"] ?: return null
                return Pairing(normalize(url), (params["token"] ?: tokenFallback).trim())
            }
            return Pairing(normalize(text), tokenFallback.trim())
        }

        fun normalize(url: String): String {
            var u = url.trim().trimEnd('/')
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
            // Alamat tanpa port -> port gateway Thor bawaan.
            val authority = u.substringAfter("://").substringBefore('/')
            if (!authority.contains(':')) u = "$u:9120"
            return u
        }
    }
}

data class RemoteSession(val id: String, val title: String, val model: String)
data class RemoteMessage(val role: String, val text: String)
data class RemoteEvent(val type: String, val sessionId: String, val text: String)

class RemoteGateway(
    private val pairing: Pairing,
    private val client: OkHttpClient = defaultClient()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var socket: WebSocket? = null
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val _events = MutableSharedFlow<RemoteEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<RemoteEvent> = _events

    private fun request(path: String): Request.Builder {
        val builder = Request.Builder()
            .url(pairing.baseUrl + path)
            .header("User-Agent", "Thor-Agent-Mobile")
            .header("Accept", "application/json")
        if (pairing.token.isNotEmpty()) {
            builder.header("X-Thor-Session-Token", pairing.token)
        }
        return builder
    }

    private suspend fun getJson(path: String): JsonObject = withContext(Dispatchers.IO) {
        client.newCall(request(path).get().build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${body.take(200)}")
            json.parseToJsonElement(body).jsonObject
        }
    }

    private suspend fun postJson(path: String, payload: JsonObject): JsonObject =
        withContext(Dispatchers.IO) {
            val body = payload.toString().toRequestBody("application/json".toMediaType())
            client.newCall(request(path).post(body).build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${text.take(200)}")
                if (text.isBlank()) JsonObject(emptyMap())
                else json.parseToJsonElement(text).jsonObject
            }
        }

    private suspend fun putJson(path: String, payload: JsonObject): JsonObject =
        withContext(Dispatchers.IO) {
            val body = payload.toString().toRequestBody("application/json".toMediaType())
            client.newCall(request(path).put(body).build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${text.take(200)}")
                if (text.isBlank()) JsonObject(emptyMap())
                else json.parseToJsonElement(text).jsonObject
            }
        }

    private suspend fun deleteJson(path: String): JsonObject = withContext(Dispatchers.IO) {
        client.newCall(request(path).delete().build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${text.take(200)}")
            if (text.isBlank()) JsonObject(emptyMap())
            else json.parseToJsonElement(text).jsonObject
        }
    }

    suspend fun status(): JsonObject = getJson("/api/status")

    // ---- Push FCM tahap 2 (relay Thor; install key tidak pernah ke HP) ----

    /** Daftarkan token FCM HP ini ke gateway untuk diteruskan ke relay. */
    suspend fun pushPair(
        fcmToken: String,
        relayUrl: String,
        deviceName: String,
        prefs: PushPrefs
    ): PushStatus = PushStatus.parse(
        postJson(
            "/api/mobile-push/pair",
            pushPairPayload(fcmToken, relayUrl, deviceName, prefs)
        )
    )

    suspend fun pushStatus(): PushStatus =
        PushStatus.parse(getJson("/api/mobile-push/status"))

    suspend fun pushPrefs(prefs: PushPrefs): JsonObject =
        putJson("/api/mobile-push/prefs", pushPrefsPayload(prefs))

    /** Minta gateway mengirim wake tes (kind=test) lewat relay. */
    suspend fun pushTest(): JsonObject =
        postJson("/api/mobile-push/test", JsonObject(emptyMap()))

    suspend fun pushUnpair(): JsonObject = deleteJson("/api/mobile-push/pair")

    suspend fun sessions(limit: Int = 30): List<RemoteSession> {
        val root = getJson("/api/sessions?limit=$limit&order=recent")
        val rows = root["sessions"] as? JsonArray ?: return emptyList()
        return rows.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            RemoteSession(
                id = id,
                title = obj["title"]?.jsonPrimitive?.contentOrNull?.ifBlank { null }
                    ?: obj["preview"]?.jsonPrimitive?.contentOrNull?.take(60)
                    ?: "Sesi ${id.take(8)}",
                model = obj["model"]?.jsonPrimitive?.contentOrNull.orEmpty()
            )
        }
    }

    suspend fun messages(sessionId: String): List<RemoteMessage> {
        val root = getJson("/api/sessions/$sessionId/messages")
        val rows = (root["messages"] as? JsonArray) ?: return emptyList()
        return rows.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val role = obj["role"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val text = extractText(obj["content"]) ?: return@mapNotNull null
            if (text.isBlank()) null else RemoteMessage(role, text)
        }
    }

    suspend fun modelInfo(): JsonObject = getJson("/api/model/info")
    suspend fun modelOptions(): JsonObject = getJson("/api/model/options")
    suspend fun providers(): JsonObject = getJson("/api/providers/oauth")

    suspend fun setModel(model: String, provider: String?) {
        postJson("/api/model/set", buildJsonObject {
            put("model", model)
            if (!provider.isNullOrBlank()) put("provider", provider)
        })
    }

    /** Buka WebSocket chat: tiket sekali pakai dulu, token tidak menempel di URL. */
    suspend fun connect() {
        if (socket != null) return
        val ticket = try {
            postJson("/api/auth/ws-ticket", JsonObject(emptyMap()))["ticket"]
                ?.jsonPrimitive?.contentOrNull
        } catch (e: Exception) { null }
        val wsBase = pairing.baseUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://")
        val url = if (ticket.isNullOrBlank()) "$wsBase/api/ws"
        else "$wsBase/api/ws?ticket=$ticket"
        val builder = Request.Builder().url(url).header("User-Agent", "Thor-Agent-Mobile")
        if (pairing.token.isNotEmpty()) builder.header("X-Thor-Session-Token", pairing.token)
        val opened = CompletableDeferred<Unit>()
        socket = client.newWebSocket(builder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!opened.isCompleted) opened.complete(Unit)
            }
            override fun onMessage(webSocket: WebSocket, text: String) = onFrame(text)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!opened.isCompleted) opened.completeExceptionally(t)
                socket = null
                pending.values.forEach { it.completeExceptionally(t) }
                pending.clear()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                socket = null
            }
        })
        opened.await()
    }

    fun disconnect() {
        socket?.close(1000, "bye")
        socket = null
    }

    private fun onFrame(text: String) {
        val frame = try { json.parseToJsonElement(text).jsonObject } catch (e: Exception) { return }
        val id = (frame["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        if (id != null) {
            pending.remove(id)?.complete(frame)
            return
        }
        if (frame["method"]?.jsonPrimitive?.contentOrNull == "event") {
            val params = frame["params"] as? JsonObject ?: return
            val payload = params["payload"] as? JsonObject
            _events.tryEmit(
                RemoteEvent(
                    type = params["type"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    sessionId = params["session_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    text = extractText(payload?.get("text") ?: payload?.get("content")
                        ?: payload?.get("delta")) ?: ""
                )
            )
        }
    }

    suspend fun rpc(method: String, params: JsonObject): JsonObject {
        connect()
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred
        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        val sent = socket?.send(frame.toString()) == true
        if (!sent) {
            pending.remove(id)
            throw IllegalStateException("Koneksi ke komputer terputus")
        }
        val reply = deferred.await()
        (reply["error"] as? JsonObject)?.let { error ->
            throw IllegalStateException(
                error["message"]?.jsonPrimitive?.contentOrNull ?: "Gateway menolak permintaan"
            )
        }
        return (reply["result"] as? JsonObject) ?: JsonObject(emptyMap())
    }

    /** Buat sesi remote baru, kembalikan session_id. */
    suspend fun createSession(): String {
        val result = rpc("session.create", buildJsonObject {
            put("request_id", UUID.randomUUID().toString())
        })
        return result["session_id"]?.jsonPrimitive?.contentOrNull
            ?: (result["session"] as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException("Gateway tidak memberi session_id")
    }

    suspend fun resumeSession(sessionId: String) {
        rpc("session.resume", buildJsonObject { put("session_id", sessionId) })
    }

    suspend fun submitPrompt(sessionId: String, text: String) {
        rpc("prompt.submit", buildJsonObject {
            put("session_id", sessionId)
            put("text", text)
            put("submission_id", UUID.randomUUID().toString())
        })
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()

        fun extractText(element: kotlinx.serialization.json.JsonElement?): String? = when (element) {
            null -> null
            is JsonPrimitive -> element.contentOrNull
            is JsonArray -> element.joinToString("") { part ->
                val obj = part as? JsonObject
                extractText(obj?.get("text") ?: obj?.get("content")) ?: ""
            }.ifBlank { null }
            is JsonObject -> extractText(element["text"] ?: element["content"])
            else -> null
        }
    }
}
