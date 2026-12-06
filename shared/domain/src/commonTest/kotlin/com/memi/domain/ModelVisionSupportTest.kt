package com.memi.domain

import com.memi.domain.model.ModelCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 视觉能力门禁：只有明确知道"看不了图"的模型才拦人。
 *
 * 这条规则很容易写反——默认 false 会让用户手填的模型、本地 Ollama 模型
 * 无端失去发图入口，而报错提示又不会出现，人会以为功能坏了。
 */
class ModelVisionSupportTest {

    @Test
    fun knownBlindModelIsBlocked() {
        assertEquals(false, ModelCatalog.visionSupport("deepseek-v4-pro"))
        assertFalse(ModelCatalog.canSendImages("deepseek-v4-pro"))
    }

    @Test
    fun knownVisionModelIsAllowed() {
        assertEquals(true, ModelCatalog.visionSupport("deepseek-flash"))
        assertTrue(ModelCatalog.canSendImages("deepseek-flash"))
    }

    @Test
    fun unknownModelIsAllowed() {
        // 用户自己填的名字、本地模型：判断不了就别拦。
        assertEquals(null, ModelCatalog.visionSupport("my-local-llama"))
        assertTrue(ModelCatalog.canSendImages("my-local-llama"))
        assertTrue(ModelCatalog.canSendImages(""))
    }

    @Test
    fun retiredModelNameFollowsItsReplacement() {
        // 老配置里存的是旧名字，能力应该跟新档位一致，而不是掉回"不知道"。
        assertEquals(
            ModelCatalog.visionSupport("deepseek-flash"),
            ModelCatalog.visionSupport("deepseek-chat"),
        )
    }

    @Test
    fun lookupIgnoresCaseAndPadding() {
        assertEquals(true, ModelCatalog.visionSupport("  DeepSeek-Flash "))
    }
}
