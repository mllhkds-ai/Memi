package com.memi.agent.routing

import com.memi.domain.model.LlmMessage
import com.memi.domain.model.LlmPrompt
import com.memi.domain.model.MessageRole
import com.memi.domain.model.PersonaDraft
import com.memi.domain.skill.SkillManifest
import kotlin.time.Instant
import kotlinx.datetime.number
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 短分类的 Prompt：只放分类需要的最小信息（技能目录 + 最近两轮 + 当前输入），
 * 不注入人格、记忆和工具结果——那些属于生成阶段，塞进来只会让分类变慢变飘。
 */
object RoutePrompt {

    fun build(
        text: String,
        recent: List<Pair<MessageRole, String>>,
        nowMillis: Long,
        skills: List<SkillManifest>,
        /** 这一轮允许选择的工具。关掉的技能对应的工具直接不出现在菜单里。 */
        allowedTools: Set<RoutedTool> = RoutedTool.entries.toSet(),
        /** 助手昵称，只用于标注历史里的助手发言。 */
        assistantName: String = PersonaDraft.DEFAULT_NAME,
    ): LlmPrompt {
        val system = buildString {
            appendLine("你是输入语义分类器。只输出一个 JSON 对象，不要解释，不要 Markdown 代码块。")
            appendLine()
            appendLine("可选 intent（只能选一个）：")
            appendLine("GREETING, QUESTION, SHARE_FEELING, MEMORY_QUERY, TASK_REQUEST, FAREWELL, SMALL_TALK")
            appendLine()
            appendLine("可用技能（skills 只能从这里选，最多 2 个，可以留空）：")
            skills.forEach { skill ->
                appendLine("- ${skill.id}（${skill.name}）：${skill.description}")
            }
            appendLine()
            if (allowedTools.isEmpty()) {
                appendLine("这一轮没有可用工具，output 里的 tool 必须为 null。")
            } else {
                appendLine("可用工具（tool 留空表示纯对话）：")
                allowedTools.forEach { tool ->
                    appendLine("- ${tool.id}：${tool.menuDescription()}")
                }
            }
            appendLine()
            appendLine("判断规则：")
            appendLine("1. 只是聊天、倾诉、问问题、打招呼，不要给 tool。")
            appendLine("2. 参数不明确时宁可不给 tool，不要猜。")
            appendLine("2.1 timer 的 time_expr 必须逐字摘自当前输入，只摘时间那一段；")
            appendLine("    不要自己换算成分钟，也不要补原文没有的日期或上午/下午。")
            appendLine("    只有「一点」「八点」这种分不清上午下午的，也照抄原文，让下游去问。")
            appendLine("3. 否定或取消（“别提醒我”“不用了”“取消”）不要给 tool。")
            appendLine("4. 只有明确要求提醒/计时/闹钟才给 timer；只有明确问日程才给 calendar.query；")
            appendLine("   只有明确要求回顾/总结今天才给 review.today；")
            appendLine("   只有明确问自己最近的状态/作息/睡眠/屏幕时间/是不是很累才给 insight.summary。")
            appendLine("   只有明确问今天通知多不多/消息好吵/哪些应用老发通知才给 notification.summary。")
            appendLine("5. 用户说的是过去发生的事（“我跑了半小时”），不是 timer。")
            appendLine("6. 拿不准是闲聊还是请求时，按闲聊处理——多说一句总比答非所问好。")
            appendLine("7. confidence 是 0 到 1 的小数，不确定就给低分。")
            appendLine()
            appendLine("输出格式：")
            appendLine(
                """{"intent":"TASK_REQUEST","skills":[],"tool":{"name":"timer","time_expr":"明天下午三点","label":"开会"},"confidence":0.86}""",
            )
        }

        val user = buildString {
            appendLine("现在时间：${formatNow(nowMillis)}")
            val context = recent.takeLast(2)
            if (context.isNotEmpty()) {
                appendLine("最近两轮：")
                context.forEach { (role, content) ->
                    val speaker = if (role == MessageRole.ASSISTANT) assistantName else "对方"
                    appendLine("- $speaker：${content.take(80)}")
                }
            }
            appendLine("当前输入：${text.take(200)}")
            append("请输出 JSON。")
        }

        return LlmPrompt(
            system = system,
            messages = listOf(LlmMessage(role = "user", content = user)),
        )
    }

    private fun formatNow(nowMillis: Long): String {
        val local = Instant.fromEpochMilliseconds(nowMillis)
            .toLocalDateTime(TimeZone.currentSystemDefault())
        val weekday = WEEKDAY_LABELS.getOrElse(local.dayOfWeek.ordinal) { "" }
        val hour = local.hour.toString().padStart(2, '0')
        val minute = local.minute.toString().padStart(2, '0')
        return "${local.month.number} 月 ${local.day} 日 $weekday $hour:$minute"
    }

    private val WEEKDAY_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
}
