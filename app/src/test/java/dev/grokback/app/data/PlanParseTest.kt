package dev.grokback.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class PlanParseTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun todosFromAcpPlanUpdate() {
        val o = json.parseToJsonElement(
            """{"sessionUpdate":"plan","entries":[
              {"content":"Explore SPEC","status":"in_progress","priority":"medium"},
              {"content":"Write doc","status":"pending","priority":"medium"}
            ]}""",
        ).jsonObject
        val todos = PlanParse.todosFromUpdate(o)
        assertEquals(2, todos.size)
        assertEquals("Explore SPEC", todos[0].content)
        assertEquals("▶", PlanParse.mark(todos[0].status))
        assertEquals("□", PlanParse.mark(todos[1].status))
    }

    @Test
    fun fromBridgeSnapshot() {
        val o = json.parseToJsonElement(
            """{"todos":[{"content":"live","status":"completed","priority":"low"}],
               "todosSource":"jsonl","planMd":"# ship","planMode":"inactive"}""",
        ).jsonObject
        val snap = PlanParse.fromBridge(o)
        assertEquals("jsonl", snap.todosSource)
        assertEquals("# ship", snap.planMd)
        assertEquals("inactive", snap.planMode)
        assertEquals("✓", PlanParse.mark(snap.todos[0].status))
    }
}
