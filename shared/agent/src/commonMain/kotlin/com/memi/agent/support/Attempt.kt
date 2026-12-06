package com.memi.agent.support

/**
 * [runCatching] 的「结果不需要」版本。
 *
 * 整理链路上很多步骤都是「尽力而为」：写失败、读失败都不该打断整轮，
 * 但直接写 `runCatching { ... }` 会被 Kotlin 报「返回值未使用」，
 * 而这个告警在仓库里已经够多了。这里显式把结果丢掉，意图更清楚。
 */
internal inline fun <T> attempt(block: () -> T): T? = runCatching(block).getOrNull()
