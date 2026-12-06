package com.memi.agent.skill

import com.memi.domain.skill.SkillCategory
import com.memi.domain.skill.SkillManifest
import com.memi.domain.skill.SkillRisk

object BuiltInSkills {
    val dailyReview = SkillManifest(
        id = "daily_review",
        name = "每日回顾",
        description = "回顾今天聊过的事和她记住的小事",
        triggers = listOf("回顾", "总结今天", "今天过得", "这周过得", "睡前", "review today"),
        category = SkillCategory.DAILY,
        risk = SkillRisk.LOW,
        toolIds = listOf("review.today"),
        // 没有素材时不许假装回顾：技能命中只代表"可能想回顾"，
        // 真正拿到今日素材（tool 执行成功）才写回顾，否则就把这句话当普通聊天接住。
        instructions = "如果这一轮拿到了【今天可以回顾的素材】，用你自己的口吻写 3 到 4 句：" +
            "先肯定今天，再提一两件被记住的小事，最后留一个轻问题。" +
            "没有素材时不要装作做了回顾，也不要罗列数据，就正常接话。",
    )

    val calendarAssistant = SkillManifest(
        id = "calendar_assistant",
        name = "日程管家",
        description = "查看和讨论你的日程安排",
        triggers = listOf("日程", "安排", "会议", "日历", "schedule", "calendar", "agenda"),
        category = SkillCategory.CALENDAR,
        risk = SkillRisk.LOW,
        toolIds = listOf("calendar.query"),
        permissions = listOf("READ_CALENDAR"),
        instructions = "日程问题必须基于本轮查询结果回答；没有结果就说没有。" +
            "用户要求创建或修改日程时，明确说明目前还不会写入，不要假装完成。",
    )

    val calendarWrite = SkillManifest(
        id = "calendar_write",
        name = "写入日历",
        description = "创建新日程，写入前一定先让你确认",
        triggers = listOf(
            "帮我约", "帮我安排", "新建日程", "创建日程", "加个日程",
            "添加到日历", "schedule a", "book a", "create event",
        ),
        category = SkillCategory.CALENDAR,
        risk = SkillRisk.MEDIUM,
        toolIds = listOf("calendar.write"),
        permissions = listOf("READ_CALENDAR", "WRITE_CALENDAR"),
        instructions = "只在用户明确要求新建日程时使用；先给出事件摘要并等待确认，绝不直接写入。" +
            "缺少时间或事项时先追问。",
    )

    val memoryCompanion = SkillManifest(
        id = "memory_companion",
        name = "记忆陪伴",
        description = "自然引用记得的片段，陪你一起回忆",
        triggers = listOf("记得", "记忆", "以前", "上次", "我们聊过", "remember"),
        category = SkillCategory.MEMORY,
        risk = SkillRisk.LOW,
        // 记忆召回不是可路由的工具，它是每轮都会跑的上下文装配。
        // 以前这里写着 "memory.recall"，但执行层根本没有这个工具——声明了用不到的工具，
        // 以后按 toolIds 做权限校验时会直接踩空。
        toolIds = emptyList(),
        instructions = "自然引用记得的片段，最多两条；不要逐条复述，也不要说“根据记忆库”。" +
            "不确定时用“我记得好像”。",
    )

    val lifeObservation = SkillManifest(
        id = "life_observation",
        name = "生活观察",
        description = "看看最近的作息、屏幕时间和通知量",
        triggers = listOf(
            "我最近", "我的状态", "这周", "作息", "屏幕时间", "是不是很累", "睡得好吗",
        ),
        category = SkillCategory.DEVICE,
        risk = SkillRisk.LOW,
        toolIds = listOf("insight.summary"),
        instructions = "只引用本轮拿到的生活观察，最多说两条；用关心而不是评判；" +
            "没有观察素材就直说看不到，不要编造数字。",
    )

    val notificationBrief = SkillManifest(
        id = "notification_brief",
        name = "通知摘要",
        description = "把今天的通知收成一段话",
        triggers = listOf("通知", "消息", "好吵", "打扰", "静音", "notification"),
        category = SkillCategory.DEVICE,
        risk = SkillRisk.LOW,
        toolIds = listOf("notification.summary"),
        instructions = "只引用本轮拿到的通知统计，不要逐条猜内容；如果通知很多，先接住" +
            "「难怪会觉得吵」，再给一个轻建议。",
    )

    val all: List<SkillManifest> = listOf(
        dailyReview,
        calendarWrite,
        calendarAssistant,
        memoryCompanion,
        lifeObservation,
        notificationBrief,
    )
}
