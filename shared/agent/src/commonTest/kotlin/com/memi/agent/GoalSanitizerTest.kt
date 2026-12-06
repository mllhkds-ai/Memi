package com.memi.agent

import com.memi.agent.goal.GoalSanitizer
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.Goal
import com.memi.domain.model.GoalSource
import com.memi.domain.model.GoalStatus
import com.memi.domain.model.MessageRole
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class GoalSanitizerTest {

    @Test
    fun `timer request goals are archived but real goals stay`() = runTest {
        val now = 1_700_000_000_000L
        val time = FakeTime(now)
        val conversation = FakeConversationRepository()
        conversation.messages += ChatMessage(
            id = "m1",
            sessionId = "s1",
            role = MessageRole.USER,
            content = "五点半提醒我把衣服洗。",
            createdAt = now,
            turnId = "t1",
        )
        conversation.messages += ChatMessage(
            id = "m2",
            sessionId = "s1",
            role = MessageRole.ASSISTANT,
            content = "好，五点半提醒你。",
            createdAt = now,
            turnId = "t1",
        )
        conversation.messages += ChatMessage(
            id = "m3",
            sessionId = "s1",
            role = MessageRole.USER,
            content = "一分钟后提醒我喝水。",
            createdAt = now,
            turnId = "t2",
        )

        val goals = FakeGoalRepository()
        goals.insert(Goal("g1", "洗衣服", GoalSource.SELF, GoalStatus.OPEN, now))
        goals.insert(Goal("g2", "喝水", GoalSource.SELF, GoalStatus.OPEN, now))
        goals.insert(Goal("g3", "给妈妈打电话", GoalSource.PROMISE, GoalStatus.OPEN, now))
        goals.insert(
            Goal(
                "g4",
                "明天的会议",
                GoalSource.PROMISE,
                GoalStatus.OPEN,
                now,
                dueAt = now + 86_400_000L,
            ),
        )
        // 答应别人的承诺即使标题撞上提醒也不归档。
        goals.insert(Goal("g5", "喝水", GoalSource.PROMISE, GoalStatus.OPEN, now))

        val cleaned = GoalSanitizer(conversation, goals, time).sweep()

        assertEquals(2, cleaned)
        assertEquals(
            listOf("给妈妈打电话", "明天的会议", "喝水"),
            goals.open().map { it.title },
        )
    }

    @Test
    fun `old timer request does not close a new goal`() = runTest {
        val now = 1_700_000_000_000L
        val time = FakeTime(now)
        val conversation = FakeConversationRepository()
        conversation.messages += ChatMessage(
            id = "old",
            sessionId = "s1",
            role = MessageRole.USER,
            content = "一分钟后提醒我喝水。",
            createdAt = now - 3 * 86_400_000L,
            turnId = "t-old",
        )
        val goals = FakeGoalRepository()
        goals.insert(Goal("new", "喝水", GoalSource.SELF, GoalStatus.OPEN, now))

        assertEquals(0, GoalSanitizer(conversation, goals, time).sweep())
        assertEquals(1, goals.open().size)
    }
}
