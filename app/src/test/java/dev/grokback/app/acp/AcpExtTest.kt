package dev.grokback.app.acp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AcpExtTest {
    @Test
    fun prefixesUnderscoreOnce() {
        assertEquals("_x.ai/session/info", AcpExt.method("x.ai/session/info"))
        assertEquals("_x.ai/session/info", AcpExt.method("_x.ai/session/info"))
    }

    @Test
    fun recognizesExitPlanAndAskUser() {
        assertTrue(AcpExt.isExitPlan("_x.ai/exit_plan_mode"))
        assertTrue(AcpExt.isExitPlan("x.ai/exit_plan_mode"))
        assertTrue(AcpExt.isAskUser("_x.ai/ask_user_question"))
        assertTrue(AcpExt.isAskUser("x.ai/ask_user_question"))
        assertEquals(false, AcpExt.isExitPlan("session/request_permission"))
    }

    @Test
    fun parsesExitPlanCamelAndWrapped() {
        val direct = Json.parseToJsonElement(
            """{"sessionId":"s1","toolCallId":"t1","planContent":"# Plan"}""",
        ) as JsonObject
        val w = ExtMethodParse.exitPlan(direct)
        assertEquals("s1", w.sessionId)
        assertEquals("t1", w.toolCallId)
        assertEquals("# Plan", w.planContent)

        val wrapped = Json.parseToJsonElement(
            """{"method":"x.ai/exit_plan_mode","params":{"sessionId":"s2","toolCallId":"t2"}}""",
        ) as JsonObject
        val inner = ExtMethodParse.exitPlan(wrapped)
        assertEquals("s2", inner.sessionId)
        assertEquals("t2", inner.toolCallId)
    }

    @Test
    fun planAndQuestionReplies() {
        assertEquals("approved", ExtMethodParse.approved()["outcome"]!!.jsonPrimitive.content)
        assertEquals("abandoned", ExtMethodParse.abandoned()["outcome"]!!.jsonPrimitive.content)
        val c = ExtMethodParse.planCancelled("add tests")
        assertEquals("cancelled", c["outcome"]!!.jsonPrimitive.content)
        assertEquals("add tests", c["feedback"]!!.jsonPrimitive.content)
        val a = ExtMethodParse.questionAccepted(mapOf("Where?" to listOf("scrollback/tui")))
        assertEquals("accepted", a["outcome"]!!.jsonPrimitive.content)
        val answers = a["answers"] as JsonObject
        assertEquals("scrollback/tui", answers["Where?"]!!.jsonArray[0].jsonPrimitive.content)
    }

    @Test
    fun parsesAskUserQuestions() {
        val p = Json.parseToJsonElement(
            """{"sessionId":"s","toolCallId":"t","questions":[{"question":"Where?","options":[{"label":"tui","description":"crate"}]}]}""",
        ) as JsonObject
        val w = ExtMethodParse.askUser(p)
        assertEquals("Where?", w.questions[0].question)
        assertEquals("tui", w.questions[0].options[0].label)
    }

    @Test
    fun rpcErrorIncludesData() {
        val error = Json.parseToJsonElement(
            """{"code":-32602,"message":"Invalid params","data":"unknown session id"}""",
        ) as JsonObject
        val ex = AcpException.fromRpc(error)
        assertEquals("Invalid params · unknown session id", ex.message)
        assertTrue(ex.unknownSession)
        assertEquals(-32602, ex.code)
    }
}
