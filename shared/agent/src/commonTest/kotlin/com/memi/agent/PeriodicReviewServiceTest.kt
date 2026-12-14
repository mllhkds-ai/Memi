package com.memi.agent

import com.memi.agent.review.PeriodicReviewService
import com.memi.domain.health.HealthAccess
import com.memi.domain.health.HealthDataSource
import com.memi.domain.health.HealthPeriodSummary
import com.memi.domain.health.HealthSnapshot
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.DefaultPersona
import com.memi.domain.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

class PeriodicReviewServiceTest {

    @Test
    fun `weekly review counts turns and active days`() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val session = conversations.createSession("s", time.current)
        conversations.appendMessage(
            ChatMessage(
                id = "m1",
                sessionId = session.id,
                role = MessageRole.USER,
                content = "今天有点累",
                createdAt = time.current - 2 * DAY_MS,
            ),
        )
        conversations.appendMessage(
            ChatMessage(
                id = "m2",
                sessionId = session.id,
                role = MessageRole.USER,
                content = "周末去爬山",
                createdAt = time.current - DAY_MS,
            ),
        )

        val text = PeriodicReviewService(conversations, memories, time).weekly()

        assertTrue(text.contains("2 轮"), text)
        assertTrue(text.contains("2 天"), text)
    }

    @Test
    fun `empty week stays gentle`() = runTest {
        val text = PeriodicReviewService(
            FakeConversationRepository(),
            FakeMemoryRepository(),
            FakeTime(),
        ).monthly()

        assertTrue(text.contains("还没怎么聊"), text)
    }

    @Test
    fun `weekly review weaves in health data naturally`() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val session = conversations.createSession("s", time.current)
        conversations.appendMessage(
            ChatMessage(
                id = "m1",
                sessionId = session.id,
                role = MessageRole.USER,
                content = "这周跑了两次步",
                createdAt = time.current - DAY_MS,
            ),
        )
        val persona = FakePersonaRepository().apply {
            core = DefaultPersona.create().copy(name = "阿团")
        }
        val review = PeriodicReviewService(
            conversations,
            memories,
            time,
            healthDataSource = FakeHealthSource,
            personaRepository = persona,
        )

        val text = review.weekly()

        assertTrue(text.contains("一共走了 3.5万步"), text)
        assertTrue(text.contains("动起来了 2 次"), text)
        assertTrue(text.contains("晚上平均睡 7 小时"), text)
        assertTrue(text.contains("静息心率大概 58 次/分"), text)
    }

    @Test
    fun `review model prompt receives health facts and persona name`() = runTest {
        val time = FakeTime()
        val conversations = FakeConversationRepository()
        val memories = FakeMemoryRepository()
        val model = FakeLanguageModel(configured = true, summary = "这周有在动，挺好。")
        val persona = FakePersonaRepository().apply {
            core = DefaultPersona.create().copy(name = "阿团")
        }
        val review = PeriodicReviewService(
            conversations,
            memories,
            time,
            languageModel = model,
            healthDataSource = FakeHealthSource,
            personaRepository = persona,
        )

        val generated = review.generate(com.memi.domain.review.ReviewPeriod.WEEK)

        assertTrue(generated?.text == "这周有在动，挺好。")
        val prompt = model.prompts.single()
        assertTrue(prompt.system.contains("你是阿团"), prompt.system)
        val facts = prompt.messages.single().content
        assertTrue(facts.contains("3.5万步"), facts)
        assertTrue(facts.contains("运动 2 次"), facts)
        assertTrue(facts.contains("晚上平均睡 7 小时"), facts)
    }

    private object FakeHealthSource : HealthDataSource {
        override suspend fun access(): HealthAccess = HealthAccess.GRANTED

        override suspend fun snapshot(): HealthSnapshot = HealthSnapshot(available = true)

        override suspend fun periodSummary(days: Int): HealthPeriodSummary = HealthPeriodSummary(
            available = true,
            days = days,
            stepsTotal = 35_000,
            stepsDailyAverage = 5_000,
            workoutCount = 2,
            workoutMinutes = 70,
            workoutTypes = listOf("跑步"),
            sleepAverageMinutes = 7 * 60,
            sleepNights = 6,
            restingHeartRate = 58,
        )
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
