package dev.grokback.app.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class PlanTodo(
    val content: String,
    val status: String,
    val priority: String = "",
)

data class PlanSnapshot(
    val todos: List<PlanTodo> = emptyList(),
    val todosSource: String = "",
    val planMd: String = "",
    val planMode: String = "",
)

object PlanParse {
    fun todosFromUpdate(update: JsonObject): List<PlanTodo> {
        val entries = update["entries"] as? JsonArray ?: return emptyList()
        return entries.mapNotNull { el -> todoFrom(el as? JsonObject ?: return@mapNotNull null) }
    }

    fun fromBridge(o: JsonObject): PlanSnapshot {
        val todos = (o["todos"] as? JsonArray)?.mapNotNull { el ->
            todoFrom(el as? JsonObject ?: return@mapNotNull null)
        }.orEmpty()
        return PlanSnapshot(
            todos = todos,
            todosSource = o.str("todosSource").orEmpty(),
            planMd = o.str("planMd").orEmpty(),
            planMode = o.str("planMode").orEmpty(),
        )
    }

    fun mark(status: String): String = when (status.lowercase()) {
        "in_progress", "in-progress" -> "▶"
        "completed", "complete" -> "✓"
        "cancelled", "canceled" -> "✗"
        else -> "□"
    }

    private fun todoFrom(o: JsonObject): PlanTodo? {
        val content = o.str("content")?.trim().orEmpty()
        if (content.isEmpty()) return null
        return PlanTodo(
            content = content,
            status = o.str("status") ?: "pending",
            priority = o.str("priority").orEmpty(),
        )
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
}
