package com.memi.agent

import com.memi.agent.memory.WorkingMemory
import com.memi.agent.planning.ReplyPlan
import com.memi.agent.planning.ReplyStrategy
import com.memi.agent.validation.PersonaValidator
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.MessageRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PersonaAndMemoryTest {

    @Test
    fun workingMemoryKeepsHardTurnLimit() {
        val memory = WorkingMemory(maxTurns = 3)
        repeat(6) { index ->
            memory.append(ChatMessage("u$index", "s", MessageRole.USER, "问题 $index", index.toLong()))
            memory.append(ChatMessage("a$index", "s", MessageRole.ASSISTANT, "回答 $index", index.toLong()))
        }
        assertTrue(memory.userTurnCount() <= 3)
        assertTrue(memory.snapshot().size <= 6)
        assertEquals("问题 5", memory.snapshot().last { it.role == MessageRole.USER }.content)
    }

    @Test
    fun validatorRejectsAssistantTone() {
        val validator = PersonaValidator()
        val result = validator.validate(
            text = "作为一个AI，我可以帮您解决这个问题。",
            persona = DefaultPersona.create(),
            plan = ReplyPlan(ReplyStrategy.ANSWER, "", 3, false),
        )
        assertFalse(result.passed)
        assertTrue(result.issues.any { it.contains("客服") || it.contains("AI") })
    }

    @Test
    fun extractorFindsNameAndCommaPreference() {
        val facts = com.memi.agent.memory.MemoryCandidateExtractor()
            .extract("我叫小林，喜欢不加糖的美式")
        assertEquals(2, facts.size)
        assertTrue(facts.any { it.content.contains("小林") })
        assertTrue(facts.any { it.content.contains("不加糖的美式") })
    }

    @Test
    fun preferenceStatementIsNotDetectedAsJoy() {
        val result = com.memi.agent.perception.RuleBasedPerceptionEngine()
            .analyze("我叫小林，喜欢不加糖的美式", emptyList())
        assertEquals(com.memi.agent.perception.Emotion.NEUTRAL, result.emotion)
        assertEquals(com.memi.agent.perception.Intent.SMALL_TALK, result.intent)
    }

    @Test
    fun validatorRejectsRunawayLength() {
        val longReply = buildString {
            repeat(10) { index -> append("这是第${index + 1}句。") }
        }
        val result = PersonaValidator().validate(
            text = longReply,
            persona = DefaultPersona.create(),
            plan = ReplyPlan(ReplyStrategy.ANSWER, "", 3, false),
        )
        assertFalse(result.passed)
        assertTrue(result.issues.any { it.contains("句子太多") })
    }

    @Test
    fun safeFallbackStaysInPersona() {
        val fallback = PersonaValidator().safeFallback(
            persona = DefaultPersona.create(),
            plan = ReplyPlan(ReplyStrategy.COMFORT, "", 3, false),
            perception = com.memi.agent.perception.RuleBasedPerceptionEngine()
                .analyze("今天有点累", emptyList()),
        )
        assertFalse(fallback.contains("作为AI"))
        assertTrue(fallback.contains("我在"))
    }
}
