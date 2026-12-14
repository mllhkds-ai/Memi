package com.memi.data

import com.memi.domain.feature.LifeHintRepository
import com.memi.platform.KeyValueStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DefaultLifeHintRepository(
    private val keyValueStore: KeyValueStore,
) : LifeHintRepository {

    private val _dismissedSignature = MutableStateFlow(keyValueStore.getString(KEY_DISMISSED_HINT))
    override val dismissedSignature: StateFlow<String?> = _dismissedSignature.asStateFlow()

    override suspend fun dismiss(signature: String) {
        keyValueStore.putString(KEY_DISMISSED_HINT, signature)
        _dismissedSignature.value = signature
    }

    override suspend fun clear() {
        keyValueStore.remove(KEY_DISMISSED_HINT)
        _dismissedSignature.value = null
    }

    private companion object {
        const val KEY_DISMISSED_HINT = "life.hint.dismissed"
    }
}
