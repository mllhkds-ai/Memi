package com.memi.domain.model

/**
 * 模型预设：只用于把名字填进输入框，用户仍然可以改成任意值。
 *
 * [supportsVision] 三态：true 确定能看图、false 确定不能、null 不知道。
 * 用 null 而不是 false 当默认值，是因为用户手填的模型名、本地 Ollama 模型
 * 我们都无从判断——把"不知道"当成"不支持"会凭空锁死一个本来能用的功能。
 */
data class ModelPreset(
    val id: String,
    val hint: String? = null,
    val supportsVision: Boolean? = null,
)

/**
 * 供应商预设。baseUrl 是各家最容易填错的部分，这里固定下来。
 *
 * 模型 ID 是 2026-12-03 照着各家官方文档核对过的快照（链接见 [ModelCatalog]）；
 * 服务商迭代很快，所以这些值只用来快捷填充，输入框始终可编辑。
 */
data class ModelProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val models: List<ModelPreset> = emptyList(),
    /** 是否支持用 reasoning_effort 关闭思考模式。目前只确认了 DeepSeek。 */
    val supportsThinkingToggle: Boolean = false,
    val note: String? = null,
)

/**
 * 各家供应商与模型预设。
 *
 * 预设最后核对日期：2026-12-03。对应官方文档：
 * - DeepSeek  https://api-docs.deepseek.com/zh-cn/quick_start/pricing/
 * - OpenAI    https://developers.openai.com/api/docs/models
 * - Kimi      https://platform.kimi.com/docs/models
 * - 智谱 GLM   https://docs.bigmodel.cn/cn/guide/start/model-overview
 * - 通义千问   https://help.aliyun.com/zh/model-studio/models
 * - 豆包       https://docs.volcengine.com/docs/ark/model-list
 * - Gemini    https://ai.google.dev/gemini-api/docs/models
 *             （国内网络打不开时看 https://docs.cloud.google.com/gemini-enterprise-agent-platform/models/start/get-started-with-gemini-4）
 *
 * 每家按「旗舰 → 均衡 → 更省」排列，hint 里写明对应的模型版本，
 * 用户选之前就能看出是不是当前的型号。
 */
object ModelCatalog {

    const val CUSTOM_PROVIDER_ID = "custom"

    val providers: List<ModelProvider> = listOf(
        ModelProvider(
            id = "deepseek",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com",
            models = listOf(
                ModelPreset("deepseek-flash", "V4.1 Flash：1M 上下文，支持看图，日常够用", supportsVision = true),
                ModelPreset("deepseek-v4-pro", "V4 Pro：推理更强，不支持图片输入", supportsVision = false),
            ),
            supportsThinkingToggle = true,
        ),
        ModelProvider(
            id = "openai",
            name = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            models = listOf(
                ModelPreset("gpt-6.2-astra", "旗舰：复杂推理与编程最强，也最贵", supportsVision = true),
                ModelPreset("gpt-6.2-sol", "均衡：智能与成本折中", supportsVision = true),
                ModelPreset("gpt-6-luna", "更省：适合高频轻量对话", supportsVision = true),
            ),
        ),
        ModelProvider(
            id = "kimi",
            name = "Kimi",
            baseUrl = "https://api.moonshot.cn/v1",
            models = listOf(
                ModelPreset("kimi-k3.1-pro", "K3.1 旗舰：1M 上下文，支持看图", supportsVision = true),
                ModelPreset("kimi-k3.1-pro-highspeed", "同款旗舰，速度约 2～3 倍", supportsVision = true),
                ModelPreset("kimi-k3", "上一代旗舰，更便宜"),
            ),
        ),
        ModelProvider(
            id = "glm",
            name = "智谱 GLM",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            models = listOf(
                ModelPreset("glm-5.4", "旗舰：Loop 架构，1M 上下文，能看图", supportsVision = true),
                ModelPreset("glm-5.3", "编程与智能体更强，1M 上下文"),
                ModelPreset("glm-5.3-flash", "更省：原生多模态，速度更快", supportsVision = true),
            ),
        ),
        ModelProvider(
            id = "qwen",
            name = "通义千问",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            models = listOf(
                ModelPreset("qwen4-max", "旗舰：1M 上下文，多模态", supportsVision = true),
                ModelPreset("qwen3.7-plus", "均衡：日常首选"),
                ModelPreset("qwen3.8-flash", "更省：快，1M 上下文"),
            ),
        ),
        ModelProvider(
            id = "doubao",
            name = "豆包",
            baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
            models = listOf(
                ModelPreset("doubao-seed-2-1-pro-260915", "旗舰：1M 上下文，Coding 与 Agent 强", supportsVision = true),
                ModelPreset("doubao-seed-2-1-turbo-260628", "均衡：低延迟，适合高并发", supportsVision = true),
                ModelPreset("doubao-seed-2-1-lite-260915", "更省：原生多模态", supportsVision = true),
            ),
            note = "预置接入点直接填模型 ID；自定义接入点（LoRA 等）才需要 ep- 开头的 ID",
        ),
        ModelProvider(
            id = "gemini",
            name = "Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            models = listOf(
                ModelPreset("gemini-4-carbon", "旗舰：复杂推理与编程最强", supportsVision = true),
                ModelPreset("gemini-4-neon", "均衡：能力接近 Carbon，便宜约 25%", supportsVision = true),
                ModelPreset("gemini-4-hydrogen", "更省：官方默认，日常够用且最快", supportsVision = true),
            ),
            note = "走 Google 的 OpenAI 兼容端点",
        ),
        ModelProvider(
            id = "ollama",
            name = "Ollama 本地",
            baseUrl = "http://localhost:11434/v1",
            note = "模型名填本地已 pull 的名字；本机地址允许 http",
        ),
        ModelProvider(
            id = CUSTOM_PROVIDER_ID,
            name = "自定义",
            baseUrl = "",
            note = "任何 OpenAI 兼容的 Chat Completions 端点",
        ),
    )

    /**
     * 曾经出现在预设里、或已被官方标成旧别名的模型名 → 同档位的当前预设。
     *
     * 只做「同档位替换」：旧旗舰换新旗舰、旧低价换新低价，不会把用户悄悄换到更贵的档。
     * 老用户把它们存进配置后不会自己改，这里负责在读取配置时升级。
     */
    val retiredModelReplacements: Map<String, String> = mapOf(
        "deepseek-chat" to "deepseek-flash",
        "deepseek-v4-flash" to "deepseek-flash",
        "gpt-5.5" to "gpt-6.2-astra",
        "gpt-5.4" to "gpt-6.2-sol",
        "gpt-5.4-mini" to "gpt-6-luna",
        "kimi-k2-5" to "kimi-k3.1-pro",
        "kimi-k2-turbo" to "kimi-k3.1-pro-highspeed",
        "moonshot-v1-32k" to "kimi-k3",
        "glm-5.2" to "glm-5.4",
        "glm-5" to "glm-5.3",
        "glm-4.7-flash" to "glm-5.3-flash",
        "qwen3-max-7" to "qwen4-max",
        "qwen3-plus-7" to "qwen3.7-plus",
        "qwen3-flash-6" to "qwen3.8-flash",
        "doubao-seed-2.1-pro" to "doubao-seed-2-1-pro-260915",
        "doubao-seed-1-6" to "doubao-seed-2-1-turbo-260628",
        "doubao-seed-1-6-flash" to "doubao-seed-2-1-lite-260915",
        "gemini-3-pro" to "gemini-4-carbon",
        "gemini-3-flash" to "gemini-4-hydrogen",
    )

    /** 旧模型名对应的当前预设；不认识、或用户自己填的其它名字返回 null。 */
    fun replacementFor(modelId: String): String? = retiredModelReplacements[modelId.trim()]

    /** 全部预设模型，跨供应商拍平。 */
    val allPresets: List<ModelPreset>
        get() = providers.flatMap { it.models }

    fun presetFor(modelId: String): ModelPreset? {
        val id = modelId.trim()
        if (id.isEmpty()) return null
        allPresets.firstOrNull { it.id.equals(id, ignoreCase = true) }?.let { return it }
        // 老用户可能还存着已下线的名字，按同档位替换后再查一次。
        val replacement = replacementFor(id) ?: return null
        return allPresets.firstOrNull { it.id.equals(replacement, ignoreCase = true) }
    }

    /**
     * 这个模型能不能读图：true / false / null（不认识，无从判断）。
     *
     * 只有明确标了 false 的预设才拦人。用户手填的名字、本地 Ollama 模型
     * 都返回 null——宁可在服务端报错后如实告诉他，也不要凭空禁用入口。
     */
    fun visionSupport(modelId: String): Boolean? = presetFor(modelId)?.supportsVision

    /** 给 UI 用的宽松判断：只要不是"确定不能看图"，就允许发图。 */
    fun canSendImages(modelId: String): Boolean = visionSupport(modelId) != false

    fun providerById(id: String): ModelProvider? = providers.firstOrNull { it.id == id }

    /**
     * 按地址识别供应商。
     * 本机地址必须连端口一起匹配——localhost 上可能同时跑着好几个服务。
     */
    fun providerFor(baseUrl: String): ModelProvider? {
        val host = hostOf(baseUrl) ?: return null
        val authority = authorityOf(baseUrl)
        val candidates = providers.filter {
            it.id != CUSTOM_PROVIDER_ID && hostOf(it.baseUrl) == host
        }
        if (candidates.isEmpty()) return null
        if (isLocalHost(host)) {
            return candidates.firstOrNull { authorityOf(it.baseUrl) == authority }
        }
        if (candidates.size == 1) return candidates.first()
        return candidates.firstOrNull { authorityOf(it.baseUrl) == authority } ?: candidates.first()
    }

    /** 返回 host[:port] 形式，已去掉 userinfo 并转小写。 */
    fun authorityOf(baseUrl: String): String? =
        AUTHORITY_REGEX.find(baseUrl.trim())
            ?.groupValues
            ?.getOrNull(1)
            ?.substringAfter('@')
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }

    fun hostOf(baseUrl: String): String? {
        val authority = authorityOf(baseUrl) ?: return null
        return if (authority.startsWith("[")) {
            authority.substringBefore(']') + "]"
        } else {
            authority.substringBefore(':')
        }
    }

    /** 语音等专用接口只允许官方 DeepSeek 主机，不能用字符串包含判断。 */
    fun isDeepSeekEndpoint(baseUrl: String): Boolean {
        val trimmed = baseUrl.trim()
        return trimmed.startsWith("https://", ignoreCase = true) &&
            hostOf(trimmed)?.equals("api.deepseek.com", ignoreCase = true) == true
    }

    fun isLocalHost(host: String): Boolean = when (host.lowercase()) {
        "localhost", "127.0.0.1", "[::1]", "::1", "10.0.2.2" -> true
        else -> false
    }

    /**
     * 校验 Base URL。返回错误文案，合法时返回 null。
     * 公网地址强制 https——否则 API Key 会以明文经过网络。
     */
    fun validateBaseUrl(baseUrl: String): String? {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) return "Base URL 不能为空"
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
            return "Base URL 需要以 https:// 开头（本机模型可用 http://）"
        }
        val host = hostOf(trimmed) ?: return "Base URL 格式不对，应该像 https://api.deepseek.com"
        if (trimmed.startsWith("http://") && !isLocalHost(host)) {
            return "公网地址必须用 https，否则 API Key 会明文传输"
        }
        return null
    }

    private val AUTHORITY_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9+.\-]*://([^/?#]+)""")
}
