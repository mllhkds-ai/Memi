package com.memi.data

import com.memi.domain.repository.SkillSettingsRepository
import com.memi.platform.KeyValueStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 只持久化"被关闭"的技能 ID，新增技能默认开启。
 */
class DefaultSkillSettingsRepository(
    private val keyValueStore: KeyValueStore,
    allSkillIds: List<String>,
) : SkillSettingsRepository {

    private val allIds = allSkillIds.toSet()
    private val mutex = Mutex()
    private val _enabledSkillIds = MutableStateFlow(load())
    override val enabledSkillIds: StateFlow<Set<String>> = _enabledSkillIds.asStateFlow()

    override suspend fun setSkillEnabled(skillId: String, enabled: Boolean) {
        if (skillId !in allIds) return
        mutex.withLock {
            val next = if (enabled) {
                _enabledSkillIds.value + skillId
            } else {
                _enabledSkillIds.value - skillId
            }
            _enabledSkillIds.value = next
            val disabled = allIds - next
            keyValueStore.putString(KEY_DISABLED, disabled.joinToString(","))
        }
    }

    override suspend fun replaceDisabled(disabledSkillIds: Set<String>) {
        mutex.withLock {
            val disabled = disabledSkillIds.intersect(allIds)
            val next = allIds - disabled
            _enabledSkillIds.value = next
            keyValueStore.putString(KEY_DISABLED, disabled.joinToString(","))
        }
    }

    private fun load(): Set<String> {
        val disabled = keyValueStore.getString(KEY_DISABLED)
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()
        return allIds - disabled
    }

    private companion object {
        const val KEY_DISABLED = "skills.disabled"
    }
}
