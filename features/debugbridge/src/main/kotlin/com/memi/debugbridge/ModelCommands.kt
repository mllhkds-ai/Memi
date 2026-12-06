package com.memi.debugbridge

internal fun modelCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "model.mock",
        summary = "配置脚本化模型（按 Prompt label 排队）",
        args = listOf(
            DebugArgSpec("enabled", "bool", description = "开关 Mock"),
            DebugArgSpec("strict", "bool", description = "未配置的 label 是否直接失败"),
            DebugArgSpec("queues", "object", description = "label -> 响应数组"),
        ),
    ) { context, args ->
        val enabled = args.boolArg("enabled")
        if (enabled == true && !context.mock.installed) {
            throw DebugCommandException(
                code = "INTERNAL",
                message = "Mock 模型没有安装成功",
                hint = "检查 logcat 的 MemiDebugBridge；调试桥仍可用，但 model.mock 不会生效",
            )
        }
        context.mock.load(args)
        context.mock.stateJson()
    },

    DebugCommandSpec(
        name = "model.requests",
        summary = "查看 Mock 捕获的模型调用",
        args = listOf(DebugArgSpec("limit", "int", description = "默认 50")),
    ) { context, args ->
        context.mock.requestsJson(args.intArg("limit") ?: 50)
    },

    DebugCommandSpec(
        name = "model.state",
        summary = "Mock 当前状态",
    ) { context, _ ->
        context.mock.stateJson()
    },

    DebugCommandSpec(
        name = "model.reset",
        summary = "清空 Mock 脚本与捕获",
    ) { context, _ ->
        context.mock.reset()
        context.mock.stateJson()
    },
)
