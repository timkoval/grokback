package dev.grokback.app.acp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * ACP custom methods are `_`-prefixed on the wire.
 * `ExtRequest::new("x.ai/session/info")` is sent as `_x.ai/session/info`.
 */
object AcpExt {
    const val EXIT_PLAN = "x.ai/exit_plan_mode"
    const val ASK_USER = "x.ai/ask_user_question"

    fun method(name: String): String {
        val n = name.trim().removePrefix("_")
        return "_$n"
    }

    fun bare(method: String): String = method.trim().removePrefix("_")

    fun isExitPlan(method: String): Boolean = bare(method) == EXIT_PLAN

    fun isAskUser(method: String): Boolean = bare(method) == ASK_USER

    /** Leader wrap: `{ method: "_x.ai/foo", params: { method: "x.ai/foo", params: {…} } }`. */
    fun innerParams(params: JsonObject?): JsonObject {
        if (params == null) return JsonObject(emptyMap())
        val nested = params["params"] as? JsonObject
        return if (params["method"] != null && nested != null) nested else params
    }
}

data class ExitPlanWire(
    val sessionId: String,
    val toolCallId: String,
    val planContent: String?,
)

data class AskUserWire(
    val sessionId: String,
    val toolCallId: String,
    val questions: List<AskUserQ>,
)

data class AskUserQ(
    val question: String,
    val options: List<AskUserOpt>,
)

data class AskUserOpt(
    val label: String,
    val description: String,
)

object ExtMethodParse {
    fun exitPlan(params: JsonObject?): ExitPlanWire {
        val p = AcpExt.innerParams(params)
        return ExitPlanWire(
            sessionId = str(p, "sessionId") ?: str(p, "session_id") ?: "",
            toolCallId = str(p, "toolCallId") ?: str(p, "tool_call_id") ?: "",
            planContent = str(p, "planContent") ?: str(p, "plan_content"),
        )
    }

    fun askUser(params: JsonObject?): AskUserWire {
        val p = AcpExt.innerParams(params)
        val qs = (p["questions"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val q = str(o, "question") ?: return@mapNotNull null
            val opts = (o["options"] as? JsonArray)?.mapNotNull { optEl ->
                val oo = optEl as? JsonObject ?: return@mapNotNull null
                val label = str(oo, "label") ?: return@mapNotNull null
                AskUserOpt(label, str(oo, "description") ?: "")
            } ?: emptyList()
            AskUserQ(q, opts)
        } ?: emptyList()
        return AskUserWire(
            sessionId = str(p, "sessionId") ?: str(p, "session_id") ?: "",
            toolCallId = str(p, "toolCallId") ?: str(p, "tool_call_id") ?: "",
            questions = qs,
        )
    }

    fun approved(): JsonObject = JsonObject(mapOf("outcome" to JsonPrimitive("approved")))

    fun planCancelled(feedback: String): JsonObject = JsonObject(
        buildMap {
            put("outcome", JsonPrimitive("cancelled"))
            if (feedback.isNotBlank()) put("feedback", JsonPrimitive(feedback))
        },
    )

    fun abandoned(): JsonObject = JsonObject(mapOf("outcome" to JsonPrimitive("abandoned")))

    fun questionAccepted(answers: Map<String, List<String>>): JsonObject {
        val ans = JsonObject(
            answers.mapValues { (_, v) ->
                JsonArray(v.map { JsonPrimitive(it) })
            },
        )
        return JsonObject(
            mapOf(
                "outcome" to JsonPrimitive("accepted"),
                "answers" to ans,
            ),
        )
    }

    fun questionCancelled(): JsonObject = JsonObject(mapOf("outcome" to JsonPrimitive("cancelled")))

    private fun str(o: JsonObject, k: String): String? {
        val el = o[k] ?: return null
        if (el is JsonNull) return null
        return (el as? JsonPrimitive)?.contentOrNull
    }
}
