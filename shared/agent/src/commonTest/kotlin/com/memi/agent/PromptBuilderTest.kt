package com.memi.agent

import com.memi.agent.generation.PromptBuilder
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.agent.planning.ReplyPlan
import com.memi.agent.planning.ReplyStrategy
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatMessages
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.DynamicState
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.MessageBlock
import com.memi.domain.model.MessageProjection
import com.memi.domain.model.MessageRole
import com.memi.domain.model.Mood
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 上下文分层的回归测试：稳定内容留在 system，易变内容只出现在本轮注入消息里。
 * 这两条一旦破了，服务端的前缀缓存就会整段失效。
 */
class PromptBuilderTest {

    private val builder = PromptBuilder()
    private val persona = DefaultPersona.create()
    private val perceptionEngine = RuleBasedPerceptionEngine()

    @Test
    fun systemStaysIdenticalAcrossTurns() {
        val calm = turn(
            text = "今天有点累",
            state = DynamicState(intimacy = 3, mood = Mood.CALM),
            plan = ReplyPlan(ReplyStrategy.COMFORT, "先接住情绪", 2, false),
        )
        val excited = turn(
            text = "我升职了！",
            state = DynamicState(
                intimacy = 42,
                mood = Mood.EXCITED,
                growthStage = GrowthStage.BONDED,
            ),
            plan = ReplyPlan(ReplyStrategy.CELEBRATE, "一起高兴一下", 3, false),
        )

        assertEquals(calm.system, excited.system)
    }

    @Test
    fun perTurnStateNeverLeaksIntoSystem() {
        val prompt = turn(
            text = "今天有点累",
            state = DynamicState(intimacy = 42, mood = Mood.GENTLE),
        )

        assertFalse(prompt.system.contains("42/100"))
        assertFalse(prompt.system.contains("柔软"))
        // system 里只允许出现「<本轮上下文>」这个词本身（规则说明），不能出现真正的状态块。
        assertFalse(prompt.system.contains("【此刻】"))
        assertTrue(prompt.messages.any { it.content.contains("<本轮上下文>") })
        assertTrue(prompt.messages.any { it.content.contains("42/100") })
    }

    @Test
    fun turnContextSitsRightBeforeTheLatestUserMessage() {
        val prompt = turn(
            text = "第二句",
            working = listOf(
                user("第一句", 1),
                assistant("回一句", 2),
                user("第二句", 3),
            ),
        )

        assertEquals(4, prompt.messages.size)
        assertTrue(prompt.messages[2].content.contains("<本轮上下文>"))
        assertEquals("user", prompt.messages[3].role)
        assertEquals("第二句", prompt.messages[3].content)
    }

    @Test
    fun historyIsOnlyBoundedByWorkingMemoryTurnLimit() {
        // 8 轮问答 = 16 条消息，正好等于工作记忆上限；不能在这里再截成 10 条，
        // 否则每轮都会把缓存前缀从头部切断。
        val history = (0 until 8).flatMap { index ->
            listOf(user("第${index}句", index * 2L), assistant("第${index}次回应", index * 2L + 1))
        }

        val prompt = turn(text = "第7次回应", working = history)

        assertEquals(17, prompt.messages.size)
        assertTrue(prompt.messages.first().content.startsWith("第0句"))
    }

    @Test
    fun staticSystemKeepsGlobalRules() {
        val prompt = turn(text = "你好")

        assertTrue(prompt.system.contains("【一直有效的规矩】"))
        assertTrue(prompt.system.contains("医疗、法律、投资"))
        assertTrue(prompt.system.contains("【怎么读上下文】"))
        assertEquals("米米", persona.name)
        assertTrue(prompt.system.contains("米米"))
    }

    @Test
    fun emptyHistoryStillCarriesTurnContext() {
        val prompt = turn(text = "你好", working = emptyList())

        assertEquals(1, prompt.messages.size)
        assertTrue(prompt.messages.single().content.contains("<本轮上下文>"))
    }

    @Test
    fun imageGoesOnTheLatestUserMessageOnly() {
        val dataUrl = "data:image/jpeg;base64,AAAA"
        val prompt = builder.build(
            persona = persona,
            state = DynamicState(),
            memories = emptyList(),
            working = listOf(
                user("看这个", 1),
                assistant("看到了", 2),
                imageMessage(3),
            ),
            plan = ReplyPlan(ReplyStrategy.CASUAL, "自然接话", 2, false),
            perception = perceptionEngine.analyze("看这个", emptyList()),
            nowMillis = 1_700_000_000_000L,
            imageDataUrl = dataUrl,
        )

        val carrying = prompt.messages.filter { it.images.isNotEmpty() }
        assertEquals(1, carrying.size)
        assertEquals(listOf(dataUrl), carrying.single().images)
        assertEquals("user", carrying.single().role)
        // 图片本体就在这条消息里，正文不该再留一个「[图片]」占位。
        assertFalse(carrying.single().content.contains(MessageProjection.IMAGE_PLACEHOLDER))
    }

    @Test
    fun historicalImagesStayAsPlaceholder() {
        val prompt = builder.build(
            persona = persona,
            state = DynamicState(),
            memories = emptyList(),
            working = listOf(imageMessage(1), user("后来呢", 2)),
            plan = ReplyPlan(ReplyStrategy.CASUAL, "自然接话", 2, false),
            perception = perceptionEngine.analyze("后来呢", emptyList()),
            nowMillis = 1_700_000_000_000L,
        )

        // 老图不重传：只留占位，模型知道"她发过一张图"，但不会再吃一遍 base64。
        assertTrue(prompt.messages.any { it.content.contains(MessageProjection.IMAGE_PLACEHOLDER) })
        assertTrue(prompt.messages.all { it.images.isEmpty() })
    }

    private fun imageMessage(minute: Long) = ChatMessages.image(
        id = "i$minute",
        sessionId = "s",
        role = MessageRole.USER,
        image = MessageBlock.Image(path = "chat_images/a.jpg", width = 800, height = 600),
        createdAt = 1_700_000_000_000L + minute * 60_000L,
    )

    private fun turn(
        text: String,
        state: DynamicState = DynamicState(),
        working: List<ChatMessage>? = null,
        plan: ReplyPlan = ReplyPlan(ReplyStrategy.CASUAL, "自然接话", 2, false),
    ) = builder.build(
        persona = persona,
        state = state,
        memories = emptyList(),
        working = working ?: listOf(user(text, 0)),
        plan = plan,
        perception = perceptionEngine.analyze(text, emptyList()),
        nowMillis = 1_700_000_000_000L,
    )

    private fun user(content: String, minute: Long) = ChatMessage(
        id = "u$minute",
        sessionId = "s",
        role = MessageRole.USER,
        content = content,
        createdAt = 1_700_000_000_000L + minute * 60_000L,
    )

    private fun assistant(content: String, minute: Long) = ChatMessage(
        id = "a$minute",
        sessionId = "s",
        role = MessageRole.ASSISTANT,
        content = content,
        createdAt = 1_700_000_000_000L + minute * 60_000L,
    )
}
