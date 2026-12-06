package com.memi.agent

import com.memi.agent.planning.ReplyLength
import com.memi.agent.planning.ReplyPlan
import com.memi.agent.planning.ReplyStrategy
import com.memi.agent.validation.PersonaValidator
import com.memi.domain.model.DefaultPersona
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 危机回复的校验：判的是「有没有给出路」，不是「有没有说出那六个词」。
 *
 * 以前这里数关键词（陪 / 在意 / 专业 / 信任 / 热线 / 一起）。真机上出现过这样的事：
 * 模型回得很好——「这话我不当没听见……打 12356，那边有人接」——一个关键词都没命中，
 * 被判不合格；重写也没命中，最后降级成模板。于是**每一条**危机消息都变成同一段罐头话。
 * 这个测试就是钉住那次回归。
 */
class CrisisReplyValidationTest {

    private val validator = PersonaValidator()
    private val plan = ReplyPlan(
        strategy = ReplyStrategy.SAFETY_SUPPORT,
        directive = "",
        maxSentences = 4,
        useMemories = false,
        length = ReplyLength.EXPANDED,
        maxChars = 200,
        minChars = 30,
    )

    private fun passes(text: String) = validator.validate(text, DefaultPersona.create(), plan).passed

    @Test
    fun aRealReplyThatNamesTheHotlinePasses() {
        // 这条就是真机上被误判的那一段：没有「信任」，只有「信得过」和 12356。
        val text = "我听见了。这话我不当没听见，也不劝你什么。现在别一个人待着，找个信得过的人说一声，谁都行。" +
            "身边一时没人的话，打 12356，那边有人接。"
        assertTrue(passes(text), "有热线、有身边人，就该过")
    }

    @Test
    fun pointingToSomeoneNearbyIsEnoughWithoutAHotline() {
        assertTrue(passes("听见了。你现在给谁打个电话都行，朋友、家里人，找个能说话的。别自己待着。"))
    }

    @Test
    fun aReplyThatOnlySoothesWithoutAWayOutIsStillRejected() {
        assertFalse(
            passes("嗯嗯，会好起来的，别想太多，早点睡一觉明天就好了。"),
            "只有安慰、没给任何人或热线，等于把人一个人留在那儿",
        )
    }
}
