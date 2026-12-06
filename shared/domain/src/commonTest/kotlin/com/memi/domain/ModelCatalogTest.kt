package com.memi.domain

import com.memi.domain.model.AppSettings
import com.memi.domain.model.ModelCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelCatalogTest {

    @Test
    fun `识别已知供应商并忽略路径差异`() {
        assertEquals("deepseek", ModelCatalog.providerFor("https://api.deepseek.com")?.id)
        assertEquals("deepseek", ModelCatalog.providerFor("https://api.deepseek.com/v1")?.id)
        assertEquals("kimi", ModelCatalog.providerFor("https://api.moonshot.cn/v1/")?.id)
        assertEquals("deepseek", ModelCatalog.providerFor("https://API.DeepSeek.com")?.id)
    }

    @Test
    fun `未知地址不匹配任何预设`() {
        assertNull(ModelCatalog.providerFor("https://llm.example.com/v1"))
        assertNull(ModelCatalog.providerFor(""))
        assertNull(ModelCatalog.providerFor("not a url"))
    }

    @Test
    fun `本机与局域网调试地址按主机区分`() {
        assertEquals("ollama", ModelCatalog.providerFor("http://localhost:11434/v1")?.id)
        // 同主机不同端口不应误判成 Ollama
        assertNull(ModelCatalog.providerFor("http://localhost:8080/v1"))
    }

    @Test
    fun `默认配置指向 DeepSeek 且不带 v1`() {
        assertEquals("https://api.deepseek.com", AppSettings.DEFAULT_BASE_URL)
        assertEquals("deepseek", ModelCatalog.providerFor(AppSettings.DEFAULT_BASE_URL)?.id)
        assertNull(ModelCatalog.validateBaseUrl(AppSettings.DEFAULT_BASE_URL))
    }

    @Test
    fun `公网地址必须使用 https`() {
        val error = ModelCatalog.validateBaseUrl("http://api.deepseek.com")
        assertNotNull(error)
        assertTrue(error.contains("https"))

        assertNull(ModelCatalog.validateBaseUrl("https://api.deepseek.com"))
    }

    @Test
    fun `本机地址允许 http`() {
        assertNull(ModelCatalog.validateBaseUrl("http://localhost:11434/v1"))
        assertNull(ModelCatalog.validateBaseUrl("http://127.0.0.1:11434/v1"))
        assertNull(ModelCatalog.validateBaseUrl("http://10.0.2.2:11434/v1"))
        assertNotNull(ModelCatalog.validateBaseUrl("http://192.168.1.10:11434/v1"))
    }

    @Test
    fun `缺少协议或主机时给出明确错误`() {
        assertNotNull(ModelCatalog.validateBaseUrl(""))
        assertNotNull(ModelCatalog.validateBaseUrl("api.deepseek.com"))
        assertNotNull(ModelCatalog.validateBaseUrl("ftp://api.deepseek.com"))
        assertNotNull(ModelCatalog.validateBaseUrl("https://"))
    }

    @Test
    fun `主机提取去掉端口与账号信息`() {
        assertEquals("api.deepseek.com", ModelCatalog.hostOf("https://api.deepseek.com/v1"))
        assertEquals("localhost", ModelCatalog.hostOf("http://localhost:11434/v1"))
        assertEquals("example.com", ModelCatalog.hostOf("https://user:pw@example.com/x"))
        assertNull(ModelCatalog.hostOf("nonsense"))
    }

    @Test
    fun `只有 DeepSeek 暴露思考开关`() {
        val withToggle = ModelCatalog.providers.filter { it.supportsThinkingToggle }.map { it.id }
        assertEquals(listOf("deepseek"), withToggle)
    }

    @Test
    fun `DeepSeek 专用接口拒绝仿冒主机`() {
        assertTrue(ModelCatalog.isDeepSeekEndpoint("https://api.deepseek.com"))
        assertTrue(ModelCatalog.isDeepSeekEndpoint("https://API.DEEPSEEK.COM/v1"))
        assertFalse(ModelCatalog.isDeepSeekEndpoint("https://deepseek.com.attacker.example"))
        assertFalse(ModelCatalog.isDeepSeekEndpoint("https://api.deepseek.com.attacker.example"))
        assertFalse(ModelCatalog.isDeepSeekEndpoint("https://attacker.example/deepseek.com"))
        assertFalse(ModelCatalog.isDeepSeekEndpoint("http://api.deepseek.com"))
    }

    @Test
    fun `每个供应商都有可用地址且默认模型属于预设`() {
        ModelCatalog.providers.forEach { provider ->
            assertTrue(provider.name.isNotBlank(), "供应商缺少名称")
            if (provider.id != ModelCatalog.CUSTOM_PROVIDER_ID) {
                assertNull(
                    ModelCatalog.validateBaseUrl(provider.baseUrl),
                    "${provider.name} 的地址不合法：${provider.baseUrl}",
                )
            }
            if (provider.models.isNotEmpty()) {
                assertTrue(provider.models.all { it.id.isNotBlank() }, "${provider.name} 有空模型名")
            }
        }
        assertTrue(ModelCatalog.providers.any { it.id == ModelCatalog.CUSTOM_PROVIDER_ID })
    }

    @Test
    fun `DeepSeek 预设包含当前在售模型`() {
        val deepseek = ModelCatalog.providerById("deepseek")
        assertNotNull(deepseek)
        assertEquals(listOf("deepseek-flash", "deepseek-v4-pro"), deepseek.models.map { it.id })
        assertTrue(deepseek.models.any { it.id == AppSettings.DEFAULT_MODEL })
    }

    @Test
    fun `预设里不再出现旧模型名`() {
        val presetIds = presetIds()
        ModelCatalog.retiredModelReplacements.keys.forEach { old ->
            assertFalse(old in presetIds, "预设里还留着旧模型名：$old")
        }
    }

    @Test
    fun `旧模型名都能换成当前预设`() {
        val presetIds = presetIds()
        ModelCatalog.retiredModelReplacements.forEach { (old, current) ->
            assertTrue(current in presetIds, "$old 被换成了不存在的预设 $current")
            assertEquals(current, ModelCatalog.replacementFor("  $old  "))
        }
        assertNull(ModelCatalog.replacementFor("my-own-model"))
    }

    @Test
    fun `每家的预设都有版本说明且不重复`() {
        ModelCatalog.providers.filter { it.models.isNotEmpty() }.forEach { provider ->
            val ids = provider.models.map { it.id }
            assertEquals(ids.size, ids.toSet().size, "${provider.name} 的预设模型名有重复")
            provider.models.forEach { preset ->
                assertNotNull(preset.hint, "${provider.name} 的 ${preset.id} 缺少版本说明")
                assertTrue(preset.hint.isNotBlank(), "${provider.name} 的 ${preset.id} 版本说明为空")
            }
        }
    }

    private fun presetIds(): Set<String> =
        ModelCatalog.providers.flatMap { it.models }.map { it.id }.toSet()
}
