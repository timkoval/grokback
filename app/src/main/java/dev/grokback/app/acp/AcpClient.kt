package dev.grokback.app.acp

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

sealed class AcpEvent {
    data class Update(
        val sessionId: String,
        val update: JsonObject,
        val envelopeId: String? = null,
    ) : AcpEvent()
    data class PermissionRequest(
        val requestId: JsonElement,
        val sessionId: String,
        val options: List<PermissionOptionWire>,
        val toolCall: JsonObject,
    ) : AcpEvent()

    data class PromptFinished(val sessionId: String, val stopReason: String) : AcpEvent()
    data class Connected(val protocolVersion: JsonElement, val agentName: String?) : AcpEvent()
    data class Disconnected(val reason: String) : AcpEvent()
    data class ProtocolError(val message: String) : AcpEvent()
    data class PlanApprovalRequest(
        val requestId: JsonElement,
        val sessionId: String,
        val toolCallId: String,
        val planContent: String?,
    ) : AcpEvent()
    data class UserQuestionRequest(
        val requestId: JsonElement,
        val sessionId: String,
        val toolCallId: String,
        val questions: List<AskUserQ>,
    ) : AcpEvent()
}

data class PermissionOptionWire(
    val optionId: String,
    val name: String,
    val kind: String,
)

data class NewSessionResult(
    val sessionId: String,
    val raw: JsonObject,
)

/**
 * JSON-RPC ACP client over Grok's authenticated WebSocket.
 *
 * Auth: `Authorization: Bearer <secret>` (never logged).
 * Unknown update variants are ignored, not thrown.
 */
class AcpClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = OkHttpClient.Builder()
        // Server already keepalives. Client pings at 15s kill session/load
        // when the socket is busy replaying a large transcript.
        .pingInterval(0, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val nextId = AtomicInteger(1)
    private val pending = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    private val socket = AtomicReference<WebSocket?>(null)

    private val _events = MutableSharedFlow<AcpEvent>(extraBufferCapacity = Channel.UNLIMITED)
    val events: SharedFlow<AcpEvent> = _events

    @Volatile
    var connected: Boolean = false
        private set

    private val opened = AtomicReference<CompletableDeferred<Unit>?>(null)

    suspend fun connect(wsUrl: String, secret: String) {
        disconnect("reconnect")
        val ready = CompletableDeferred<Unit>()
        opened.set(ready)
        val url = WsUrl.normalize(wsUrl)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $secret")
            .build()
        socket.set(client.newWebSocket(request, Listener()))
        ready.await()
    }

    fun disconnect(reason: String = "client") {
        connected = false
        socket.getAndSet(null)?.close(1000, reason)
        failAll(reason)
    }

    suspend fun initialize(): JsonObject {
        val params = buildJsonObject {
            put("protocolVersion", 1)
            put(
                "clientCapabilities",
                buildJsonObject {
                    put(
                        "fs",
                        buildJsonObject {
                            put("readTextFile", false)
                            put("writeTextFile", false)
                        },
                    )
                    put("terminal", false)
                },
            )
            put(
                "clientInfo",
                buildJsonObject {
                    put("name", "grokback")
                    put("version", "0.1.0")
                },
            )
        }
        return request("initialize", params).asObject()
    }

    suspend fun newSession(
        cwd: String,
        yoloMode: Boolean = false,
        agentProfile: String? = null,
    ): NewSessionResult {
        val params = buildJsonObject {
            put("cwd", cwd)
            put("mcpServers", JsonArray(emptyList()))
            if (yoloMode || !agentProfile.isNullOrBlank()) {
                put(
                    "_meta",
                    buildJsonObject {
                        if (yoloMode) put("yoloMode", true)
                        if (!agentProfile.isNullOrBlank()) put("agentProfile", agentProfile)
                    },
                )
            }
        }
        val result = request("session/new", params).asObject()
        val id = result["sessionId"]?.jsonPrimitive?.contentOrNull
            ?: throw AcpException("session/new missing sessionId")
        return NewSessionResult(id, result)
    }

    suspend fun loadSession(sessionId: String, cwd: String): JsonObject {
        val params = buildJsonObject {
            put("sessionId", sessionId)
            put("cwd", cwd)
            put("mcpServers", JsonArray(emptyList()))
        }
        return request("session/load", params).asObject()
    }

    /** Attach without replaying history (Grok sessionCapabilities.resume). */
    suspend fun resumeSession(sessionId: String, cwd: String): JsonObject {
        val params = buildJsonObject {
            put("sessionId", sessionId)
            put("cwd", cwd)
            put("mcpServers", JsonArray(emptyList()))
        }
        return request("session/resume", params).asObject()
    }

    suspend fun sessionInfo(sessionId: String): JsonObject {
        return request(
            AcpExt.method("x.ai/session/info"),
            buildJsonObject { put("sessionId", sessionId) },
        ).asObject()
    }

    suspend fun prompt(
        sessionId: String,
        text: String,
        extraBlocks: List<JsonObject> = emptyList(),
    ): JsonObject {
        val params = buildJsonObject {
            put("sessionId", sessionId)
            put(
                "prompt",
                buildJsonArray {
                    extraBlocks.forEach { add(it) }
                    if (text.isNotEmpty()) {
                        add(
                            buildJsonObject {
                                put("type", "text")
                                put("text", text)
                            },
                        )
                    }
                },
            )
        }
        val result = request("session/prompt", params).asObject()
        val stop = result["stopReason"]?.jsonPrimitive?.contentOrNull ?: "end_turn"
        _events.tryEmit(AcpEvent.PromptFinished(sessionId, stop))
        return result
    }

    fun cancel(sessionId: String) {
        notify(
            "session/cancel",
            buildJsonObject { put("sessionId", sessionId) },
        )
    }

    fun respondPermission(requestId: JsonElement, optionId: String?) {
        val result = if (optionId == null) {
            buildJsonObject {
                put(
                    "outcome",
                    buildJsonObject { put("outcome", "cancelled") },
                )
            }
        } else {
            buildJsonObject {
                put(
                    "outcome",
                    buildJsonObject {
                        put("outcome", "selected")
                        put("optionId", optionId)
                    },
                )
            }
        }
        send(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", requestId)
                put("result", result)
            },
        )
    }

    fun respondExt(requestId: JsonElement, result: JsonObject) {
        send(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", requestId)
                put("result", result)
            },
        )
    }

    fun rejectUnknownRequest(requestId: JsonElement, method: String) {
        send(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", requestId)
                put(
                    "error",
                    buildJsonObject {
                        put("code", -32601)
                        put("message", "Method not found: $method")
                    },
                )
            },
        )
    }

    private suspend fun request(method: String, params: JsonObject): JsonElement {
        val id = nextId.getAndIncrement()
        val idKey = id.toString()
        val deferred = CompletableDeferred<JsonElement>()
        pending[idKey] = deferred
        send(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                put("params", params)
            },
        )
        return deferred.await()
    }

    private fun notify(method: String, params: JsonObject) {
        send(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                put("params", params)
            },
        )
    }

    private fun send(obj: JsonObject) {
        val text = json.encodeToString(JsonObject.serializer(), obj)
        val ws = socket.get() ?: throw AcpException("not connected")
        if (!ws.send(text)) throw AcpException("websocket send failed")
    }

    private fun failAll(reason: String) {
        val err = AcpException(reason)
        pending.values.forEach { it.completeExceptionally(err) }
        pending.clear()
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            connected = true
            opened.get()?.complete(Unit)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleFrame(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            connected = false
            failAll("closed $code")
            _events.tryEmit(AcpEvent.Disconnected(reason.ifBlank { "closed $code" }))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            connected = false
            val msg = t.message ?: t.javaClass.simpleName
            Log.w(TAG, "ws failure: ${SecretLog.redact(msg)}")
            opened.get()?.completeExceptionally(AcpException(msg))
            failAll(msg)
            _events.tryEmit(AcpEvent.Disconnected(msg))
        }
    }

    private fun handleFrame(text: String) {
        val element = try {
            json.parseToJsonElement(text)
        } catch (e: Exception) {
            _events.tryEmit(AcpEvent.ProtocolError("invalid json"))
            return
        }
        val obj = element as? JsonObject ?: return
        val method = obj["method"]?.jsonPrimitive?.contentOrNull
        val id = obj["id"]
        when {
            method == "session/update" || method == "_x.ai/session/update" -> {
                val params = obj["params"]?.asObjectOrNull() ?: return
                val sessionId = params["sessionId"]?.jsonPrimitive?.contentOrNull ?: return
                val update = params["update"]?.asObjectOrNull() ?: return
                val envelopeId = params["_meta"]?.asObjectOrNull()
                    ?.get("eventId")?.jsonPrimitive?.contentOrNull
                _events.tryEmit(AcpEvent.Update(sessionId, update, envelopeId))
            }
            method == "session/request_permission" && id != null && id !is JsonNull -> {
                val params = obj["params"]?.asObjectOrNull() ?: return
                val sessionId = params["sessionId"]?.jsonPrimitive?.contentOrNull ?: ""
                val options = parseOptions(params["options"])
                val toolCall = params["toolCall"]?.asObjectOrNull() ?: buildJsonObject { }
                _events.tryEmit(
                    AcpEvent.PermissionRequest(id, sessionId, options, toolCall),
                )
            }
            method != null && id != null && id !is JsonNull && AcpExt.isExitPlan(method) -> {
                val wire = ExtMethodParse.exitPlan(obj["params"]?.asObjectOrNull())
                _events.tryEmit(
                    AcpEvent.PlanApprovalRequest(id, wire.sessionId, wire.toolCallId, wire.planContent),
                )
            }
            method != null && id != null && id !is JsonNull && AcpExt.isAskUser(method) -> {
                val wire = ExtMethodParse.askUser(obj["params"]?.asObjectOrNull())
                _events.tryEmit(
                    AcpEvent.UserQuestionRequest(id, wire.sessionId, wire.toolCallId, wire.questions),
                )
            }
            method != null && id != null && id !is JsonNull -> {
                rejectUnknownRequest(id, method)
            }
            id != null && id !is JsonNull -> {
                val key = idKey(id)
                val waiter = pending.remove(key)
                if (waiter == null) return
                val error = obj["error"]?.asObjectOrNull()
                if (error != null) {
                    waiter.completeExceptionally(AcpException.fromRpc(error))
                } else {
                    waiter.complete(obj["result"] ?: JsonNull)
                }
            }
        }
    }

    private fun parseOptions(el: JsonElement?): List<PermissionOptionWire> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val optionId = o["optionId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: optionId
            val kind = o["kind"]?.jsonPrimitive?.contentOrNull ?: ""
            PermissionOptionWire(optionId, name, kind)
        }
    }

    private fun idKey(id: JsonElement): String =
        when (id) {
            is JsonPrimitive -> id.content
            else -> id.toString()
        }

    private fun JsonElement.asObject(): JsonObject =
        this as? JsonObject ?: throw AcpException("expected object")

    private fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject

    companion object {
        private const val TAG = "grokback-acp"
    }
}

class AcpException(
    message: String,
    val code: Int? = null,
    val data: String? = null,
) : Exception(message) {
    val unknownSession: Boolean
        get() {
            val hay = listOfNotNull(data, message).joinToString(" ")
            return hay.contains("unknown session", ignoreCase = true)
        }

    companion object {
        fun fromRpc(error: JsonObject): AcpException {
            val message = error["message"]?.jsonPrimitive?.contentOrNull ?: "rpc error"
            val code = error["code"]?.jsonPrimitive?.intOrNull
            val data = error["data"]?.let { el ->
                when (el) {
                    is JsonPrimitive -> el.contentOrNull ?: el.toString()
                    is JsonNull -> null
                    else -> el.toString()
                }
            }?.takeIf { it.isNotBlank() && it != "null" }
            val shown = when {
                data.isNullOrBlank() -> message
                message.contains(data) -> message
                else -> "$message · $data"
            }
            return AcpException(shown, code, data)
        }
    }
}
