package dev.grokback.app.acp

import dev.grokback.app.data.SessionRef
import dev.grokback.app.data.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class BridgeClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(45, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun health(base: String): Boolean = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(join(base, "/v1/health")).get().build()
        runCatching { http.newCall(req).execute().use { it.isSuccessful } }.getOrDefault(false)
    }

    suspend fun sessions(base: String, token: String): List<SessionRef> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(join(base, "/v1/sessions"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val body = resp.body?.string().orEmpty()
            val arr = json.parseToJsonElement(body) as? JsonArray ?: return@use emptyList()
            arr.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                SessionRef(
                    id = o.str("id") ?: return@mapNotNull null,
                    hostId = "bridge",
                    title = o.str("title") ?: "untitled",
                    cwd = o.str("cwd") ?: "",
                    status = when (o.str("status")) {
                        "running" -> SessionStatus.Running
                        "idle" -> SessionStatus.Idle
                        "ended" -> SessionStatus.Ended
                        else -> SessionStatus.Unknown
                    },
                    updatedAt = 0L,
                    pendingPerm = o["hasPendingPermission"]?.jsonPrimitive?.contentOrNull == "true",
                    model = o.str("model"),
                    kind = o.str("kind"),
                )
            }
        }
    }

    suspend fun attach(base: String, token: String, id: String): JsonObject? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(join(base, "/v1/sessions/$id/attach"))
            .header("Authorization", "Bearer $token")
            .post("{}".toRequestBody(JSON))
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
        }
    }

    data class TailBatch(val start: Long, val after: Long, val events: List<JsonObject>)

    suspend fun tailUpdates(
        base: String,
        token: String,
        sessionId: String,
        after: Long = -1,
        before: Long? = null,
        tail: Long? = null,
    ): TailBatch = withContext(Dispatchers.IO) {
        val q = buildString {
            append("after=$after")
            if (before != null) append("&before=$before")
            if (tail != null) append("&tail=$tail")
        }
        val req = Request.Builder()
            .url(join(base, "/v1/sessions/$sessionId/updates?$q"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use TailBatch(after, after, emptyList())
            val o = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
                ?: return@use TailBatch(after, after, emptyList())
            val start = o["start"]?.jsonPrimitive?.longOrNull ?: 0L
            val next = o["after"]?.jsonPrimitive?.longOrNull ?: after
            val events = (o["events"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
            TailBatch(start, next, events)
        }
    }

    suspend fun artifacts(base: String, token: String, sessionId: String): List<JsonObject> =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(join(base, "/v1/artifacts?session=$sessionId"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonArray
                    ?: return@use emptyList()
                arr.mapNotNull { it as? JsonObject }
            }
        }

    suspend fun artifactBytes(base: String, token: String, id: String): Pair<String, ByteArray>? =
        withContext(Dispatchers.IO) {
            val encoded = java.net.URLEncoder.encode(id, "UTF-8")
            val req = Request.Builder()
                .url(join(base, "/v1/artifacts/$encoded"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val mime = resp.header("Content-Type") ?: "application/octet-stream"
                val bytes = resp.body?.bytes() ?: return@use null
                mime to bytes
            }
        }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        fun join(base: String, path: String): String {
            val b = base.trim().trimEnd('/')
            return if (path.startsWith("/")) "$b$path" else "$b/$path"
        }
    }
}
