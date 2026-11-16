package dev.grokback.app.acp

import dev.grokback.app.data.ArchiveHit
import dev.grokback.app.data.PlanParse
import dev.grokback.app.data.PlanSnapshot
import dev.grokback.app.data.SessionRef
import dev.grokback.app.data.SessionStatus
import dev.grokback.app.update.HostAppRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import dev.grokback.app.data.WorkstreamKind
import dev.grokback.app.data.WorkstreamRef
import java.util.concurrent.TimeUnit

class BridgeHttpException(val code: Int, message: String) : RuntimeException(message)

class BridgeClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(45, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun mcp(base: String, token: String): List<dev.grokback.app.data.McpRef> =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(join(base, "/v1/mcp"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonArray
                    ?: return@use emptyList()
                arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val name = o.str("name") ?: return@mapNotNull null
                    dev.grokback.app.data.McpRef(
                        name = name,
                        enabled = o["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                        command = o.str("command"),
                        url = o.str("url"),
                    )
                }
            }
        }

    data class Health(
        val ok: Boolean,
        val whisper: Boolean = false,
        val whisperModel: String = "",
        val piper: Boolean = false,
        val piperVoice: String = "",
    )

    suspend fun health(base: String): Boolean = healthInfo(base).ok

    suspend fun healthInfo(base: String): Health = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(join(base, "/v1/health")).get().build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use Health(false)
                val o = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
                    ?: return@use Health(true)
                Health(
                    ok = o["ok"]?.jsonPrimitive?.booleanOrNull ?: true,
                    whisper = o["whisper"]?.jsonPrimitive?.booleanOrNull ?: false,
                    whisperModel = o.str("whisperModel").orEmpty(),
                    piper = o["piper"]?.jsonPrimitive?.booleanOrNull ?: false,
                    piperVoice = o.str("piperVoice").orEmpty(),
                )
            }
        }.getOrDefault(Health(false))
    }

    suspend fun transcribe(
        base: String,
        token: String,
        wav: ByteArray,
        lang: String = "auto",
    ): String? = withContext(Dispatchers.IO) {
        val url = join(base, "/v1/speech/transcribe").toHttpUrl().newBuilder()
            .addQueryParameter("lang", lang.ifBlank { "auto" })
            .build()
        val body = wav.toRequestBody("audio/wav".toMediaType())
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()
        val client = http.newBuilder().callTimeout(120, TimeUnit.SECONDS).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val o = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
                ?: return@use null
            o.str("text")?.trim()?.ifBlank { null }
        }
    }

    suspend fun speak(
        base: String,
        token: String,
        text: String,
        lang: String = "en",
        lengthScale: Float = 1.0f,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val url = join(base, "/v1/speech/speak").toHttpUrl().newBuilder()
            .addQueryParameter("lang", lang.ifBlank { "en" })
            .addQueryParameter("length_scale", lengthScale.toString())
            .build()
        val body = text.toRequestBody("text/plain; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()
        val client = http.newBuilder().callTimeout(60, TimeUnit.SECONDS).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val bytes = resp.body?.bytes() ?: return@use null
            if (bytes.size < 44) null else bytes
        }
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

    suspend fun sessionPlan(base: String, token: String, id: String): PlanSnapshot? =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(join(base, "/v1/sessions/$id/plan"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val o = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
                    ?: return@use null
                PlanParse.fromBridge(o)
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

    suspend fun artifacts(
        base: String,
        token: String,
        sessionId: String,
    ): List<JsonObject> =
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

    suspend fun appLatest(base: String, token: String): HostAppRelease? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(join(base, "/v1/app/latest"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val o = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
                    ?: return@use null
                val available = o["available"]?.jsonPrimitive?.booleanOrNull
                    ?: (o["versionCode"] != null)
                if (!available) return@use HostAppRelease(available = false)
                HostAppRelease(
                    available = true,
                    versionCode = o.longish("versionCode"),
                    versionName = o.str("versionName").orEmpty(),
                    sha256 = o.str("sha256"),
                    size = o["size"]?.jsonPrimitive?.longOrNull ?: 0L,
                )
            }
        }.getOrNull()
    }

    suspend fun downloadApk(
        base: String,
        token: String,
        dest: java.io.File,
        onProgress: (Long, Long) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        val dl = OkHttpClient.Builder()
            .callTimeout(0, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url(join(base, "/v1/app/apk"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        dl.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("apk download ${resp.code}")
            val total = resp.body?.contentLength() ?: -1L
            dest.parentFile?.mkdirs()
            val tmp = java.io.File(dest.path + ".part")
            tmp.outputStream().use { out ->
                val src = resp.body?.byteStream() ?: error("empty apk")
                val buf = ByteArray(64 * 1024)
                var written = 0L
                while (true) {
                    val n = src.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    written += n
                    onProgress(written, total)
                }
            }
            if (!tmp.renameTo(dest)) {
                dest.delete()
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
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

    suspend fun workstreams(base: String, token: String): List<WorkstreamRef> =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(join(base, "/v1/workstreams"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonArray
                    ?: return@use emptyList()
                arr.mapNotNull { (it as? JsonObject)?.toWorkstream() }
            }
        }

    suspend fun bootstrapHome(base: String, token: String, cwd: String?): JsonObject? =
        jsonCall(base, token, "POST", "/v1/workstreams/home/bootstrap", buildMap {
            if (!cwd.isNullOrBlank()) put("cwd", cwd)
        })

    suspend fun attachWorkstream(base: String, token: String, id: String): JsonObject? =
        jsonCall(base, token, "POST", "/v1/workstreams/$id/attach", emptyMap())

    suspend fun patchWorkstream(
        base: String,
        token: String,
        id: String,
        acpSessionId: String? = null,
        name: String? = null,
        topicId: String? = null,
        topicLabel: String? = null,
    ): JsonObject? = jsonCall(base, token, "PATCH", "/v1/workstreams/$id", buildMap {
        if (acpSessionId != null) put("acpSessionId", acpSessionId)
        if (name != null) put("name", name)
        if (topicId != null) put("topicId", topicId)
        if (topicLabel != null) put("topicLabel", topicLabel)
    })

    suspend fun parallel(base: String, token: String, parentId: String, name: String? = null): JsonObject? =
        jsonCall(base, token, "POST", "/v1/workstreams/$parentId/parallel", buildMap {
            if (!name.isNullOrBlank()) put("name", name)
        })

    suspend fun archiveWorkstream(base: String, token: String, id: String): JsonObject? =
        jsonCall(base, token, "POST", "/v1/workstreams/$id/archive", emptyMap())

    suspend fun activateWorkstream(base: String, token: String, id: String): JsonObject? =
        jsonCall(base, token, "POST", "/v1/workstreams/$id/activate", emptyMap())

    suspend fun bots(base: String, token: String): List<WorkstreamRef> =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(join(base, "/v1/bots"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonArray
                    ?: return@use emptyList()
                arr.mapNotNull { (it as? JsonObject)?.toWorkstream() }
            }
        }

    suspend fun createBot(
        base: String,
        token: String,
        name: String,
        description: String? = null,
        cwd: String? = null,
    ): JsonObject? = jsonCall(base, token, "POST", "/v1/bots", buildMap {
        put("name", name)
        if (!description.isNullOrBlank()) put("description", description)
        if (!cwd.isNullOrBlank()) put("cwd", cwd)
    })

    suspend fun listRoutines(base: String, token: String, wsId: String): JsonArray =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(join(base, "/v1/workstreams/$wsId/routines"))
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use JsonArray(emptyList())
                json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonArray
                    ?: JsonArray(emptyList())
            }
        }

    suspend fun createRoutine(
        base: String,
        token: String,
        wsId: String,
        prompt: String,
        interval: String,
        name: String? = null,
    ): JsonObject? = jsonCall(base, token, "POST", "/v1/workstreams/$wsId/routines", buildMap {
        put("prompt", prompt)
        put("interval", interval)
        if (!name.isNullOrBlank()) put("name", name)
    })

    suspend fun dueRoutines(base: String, token: String): JsonArray = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(join(base, "/v1/routines/due"))
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use JsonArray(emptyList())
            json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonArray
                ?: JsonArray(emptyList())
        }
    }

    suspend fun claimRoutine(base: String, token: String, id: String): JsonObject? =
        jsonCall(base, token, "POST", "/v1/routines/$id/claim", emptyMap())

    suspend fun completeRoutine(
        base: String,
        token: String,
        id: String,
        status: String = "ok",
        excerpt: String? = null,
    ): JsonObject? = jsonCall(base, token, "POST", "/v1/routines/$id/complete", buildMap {
        put("status", status)
        if (!excerpt.isNullOrBlank()) put("excerpt", excerpt)
    })

    suspend fun pauseRoutine(base: String, token: String, id: String): JsonObject? =
        jsonCall(base, token, "POST", "/v1/routines/$id/pause", emptyMap())

    suspend fun heartbeat(base: String, token: String, id: String, status: String): JsonObject? =
        jsonCall(base, token, "POST", "/v1/workstreams/$id/heartbeat", mapOf("status" to status))

    suspend fun archives(
        base: String,
        token: String,
        q: String = "",
        cwd: String = "",
        limit: Int = 20,
    ): List<ArchiveHit> = withContext(Dispatchers.IO) {
        val url = join(base, "/v1/archives?q=${java.net.URLEncoder.encode(q, "UTF-8")}&cwd=${java.net.URLEncoder.encode(cwd, "UTF-8")}&limit=$limit")
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val o = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
                ?: return@use emptyList()
            val arr = o["results"] as? JsonArray ?: return@use emptyList()
            arr.mapNotNull { el ->
                val r = el as? JsonObject ?: return@mapNotNull null
                ArchiveHit(
                    sessionId = r.str("sessionId") ?: return@mapNotNull null,
                    cwd = r.str("cwd") ?: "",
                    summary = r.str("summary") ?: r.str("snippet") ?: "",
                    updatedAt = r.str("updatedAt") ?: "",
                    workstreamId = r.str("workstreamId")?.ifBlank { null },
                )
            }
        }
    }

    suspend fun knowledgeSearch(
        base: String,
        token: String,
        q: String,
        cwd: String?,
    ): List<dev.grokback.app.data.KnowledgeHit> = withContext(Dispatchers.IO) {
        val url = join(base, "/v1/knowledge/search").toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .apply { if (!cwd.isNullOrBlank()) addQueryParameter("cwd", cwd) }
            .build()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val o = json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
                ?: return@use emptyList()
            val arr = o["hits"] as? JsonArray ?: return@use emptyList()
            arr.mapNotNull { el ->
                val h = el as? JsonObject ?: return@mapNotNull null
                dev.grokback.app.data.KnowledgeHit(
                    path = h.str("path") ?: return@mapNotNull null,
                    title = h.str("title") ?: "",
                    snippet = h.str("snippet") ?: "",
                    score = h["score"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0,
                )
            }
        }
    }

    suspend fun knowledgeWindow(
        base: String,
        token: String,
        q: String,
        cwd: String?,
        topicId: String?,
    ): JsonObject? = withContext(Dispatchers.IO) {
        val url = join(base, "/v1/knowledge/window").toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .apply {
                if (!cwd.isNullOrBlank()) addQueryParameter("cwd", cwd)
                if (!topicId.isNullOrBlank()) addQueryParameter("topicId", topicId)
            }
            .build()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
        }
    }

    suspend fun upload(
        base: String,
        token: String,
        filename: String,
        mime: String,
        bytes: ByteArray,
    ): JsonObject? = withContext(Dispatchers.IO) {
        val body = bytes.toRequestBody((mime.ifBlank { "application/octet-stream" }).toMediaType())
        val req = Request.Builder()
            .url(join(base, "/v1/uploads"))
            .header("Authorization", "Bearer $token")
            .header("X-Filename", filename.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80))
            .post(body)
            .build()
        val client = http.newBuilder().callTimeout(120, TimeUnit.SECONDS).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject
        }
    }

    private suspend fun jsonCall(
        base: String,
        token: String,
        method: String,
        path: String,
        fields: Map<String, String>,
    ): JsonObject? = withContext(Dispatchers.IO) {
        val body = JsonObject(fields.mapValues { JsonPrimitive(it.value) }).toString()
        val rb = body.toRequestBody(JSON)
        val b = Request.Builder()
            .url(join(base, path))
            .header("Authorization", "Bearer $token")
        when (method) {
            "POST" -> b.post(rb)
            "PATCH" -> b.patch(rb)
            else -> b.get()
        }
        http.newCall(b.build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val parsed = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                val detail = parsed?.str("message")
                    ?: parsed?.str("error")
                    ?: raw.take(180).ifBlank { resp.message }
                throw BridgeHttpException(resp.code, "HTTP ${resp.code} $detail")
            }
            json.parseToJsonElement(raw) as? JsonObject
        }
    }

    private fun JsonObject.toWorkstream(): WorkstreamRef? {
        val id = str("id") ?: return null
        val status = when (str("status")) {
            "running" -> SessionStatus.Running
            "idle" -> SessionStatus.Idle
            "ended" -> SessionStatus.Ended
            "awaiting_permission" -> SessionStatus.AwaitingPermission
            else -> SessionStatus.Unknown
        }
        val kind = when (str("kind")) {
            "home" -> WorkstreamKind.Home
            "resumed" -> WorkstreamKind.Resumed
            "bot" -> WorkstreamKind.Bot
            else -> WorkstreamKind.Parallel
        }
        return WorkstreamRef(
            id = id,
            name = str("name") ?: id,
            kind = kind,
            cwd = str("cwd") ?: "",
            acpSessionId = str("acpSessionId")?.ifBlank { null },
            status = status,
            topicLabel = str("topicLabel"),
            pendingPerm = this["hasPendingPermission"]?.jsonPrimitive?.booleanOrNull == true,
            pendingSummary = (this["pendingPermission"] as? JsonObject)?.str("summary"),
            model = str("model"),
            parentId = str("parentWorkstreamId"),
            live = this["live"]?.jsonPrimitive?.booleanOrNull ?: true,
            description = str("description"),
            agentProfile = str("agentProfile"),
            topicId = str("topicId"),
        )
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.longish(k: String): Long {
        val p = this[k]?.jsonPrimitive ?: return 0L
        return p.longOrNull ?: p.contentOrNull?.toLongOrNull() ?: 0L
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        fun join(base: String, path: String): String {
            val b = base.trim().trimEnd('/')
            return if (path.startsWith("/")) "$b$path" else "$b/$path"
        }
    }
}
