package com.memi.platform

import com.memi.domain.model.SystemTimeProvider
import com.memi.domain.model.TimeProvider

/**
 * 可调时钟：调试 CLI 用它把记忆衰减、主动提醒窗口、成长天数挪到任意时间点。
 *
 * 默认行为与 [SystemTimeProvider] 完全一致；只有显式 set/advance 才偏离系统时间。
 * 放在 androidMain 是因为 `nowMillis()` 需要线程可见的字段，而 commonMain 不引入
 * 额外的原子类型依赖。
 */
class MutableTimeProvider(
    private val base: TimeProvider = SystemTimeProvider,
) : TimeProvider {

    @Volatile
    private var fixedAt: Long? = null

    @Volatile
    private var offsetMs: Long = 0L

    override fun nowMillis(): Long {
        fixedAt?.let { return it }
        return base.nowMillis() + offsetMs
    }

    fun setFixed(atMillis: Long?) {
        fixedAt = atMillis
        if (atMillis != null) offsetMs = 0L
    }

    fun setOffset(offset: Long) {
        fixedAt = null
        offsetMs = offset
    }

    fun advance(byMillis: Long) {
        synchronized(this) {
            val current = fixedAt ?: (base.nowMillis() + offsetMs)
            fixedAt = current + byMillis
            offsetMs = 0L
        }
    }

    fun reset() {
        fixedAt = null
        offsetMs = 0L
    }

    fun mode(): String = when {
        fixedAt != null -> "fixed"
        offsetMs != 0L -> "offset"
        else -> "system"
    }

    fun fixedAtMillis(): Long? = fixedAt

    fun offsetMillis(): Long = offsetMs
}
