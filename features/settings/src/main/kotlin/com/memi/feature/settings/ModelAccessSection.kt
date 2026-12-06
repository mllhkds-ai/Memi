package com.memi.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.memi.domain.model.ModelCatalog
import com.memi.ui.components.MemiCard
import com.memi.ui.components.MemiFieldHint
import com.memi.ui.components.MemiSwitchRow
import com.memi.ui.components.SectionTitle
import com.memi.ui.components.TagPill
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 模型接入。
 *
 * 交互上的三个改动：
 * 1. 顶部先给"当前生效"的结论，用户不用滚动确认自己接上了什么；
 * 2. 供应商与预设模型从「横向滚动的胶囊 + 一个小箭头下拉」改成换行排布的选项，
 *    所有可选项一眼可见，点一下即填入；
 * 3. 保存/测试从卡片底部的一大段末尾，提到页面底部的常驻操作条（见 SettingsScreen），
 *    并且按钮会根据「有没有改动 / 是否在请求中」自动启用或禁用。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelAccessSection(
    state: SettingsUiState,
    onProviderSelect: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onThinkingChange: (Boolean) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onTemperatureChange: (Float) -> Unit,
    onRequestClearApiKey: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val provider = ModelCatalog.providerById(state.providerId)
    val targetHost = ModelCatalog.hostOf(state.baseUrl)
    val knownProvider = ModelCatalog.providerFor(state.baseUrl) != null
    val speechSupported = ModelCatalog.isDeepSeekEndpoint(state.baseUrl)
    val keyHostMismatch = state.hasApiKey &&
        state.keyHost != null &&
        targetHost != null &&
        !state.keyHost.equals(targetHost, ignoreCase = true)

    MemiCard {
        SectionTitle(
            text = "模型接入",
            subtitle = "Key 加密保存在本机；选供应商会自动填地址。",
            trailing = { ModelStatusPill(state) },
        )

        Spacer(Modifier.height(14.dp))
        CurrentConfigStrip(state = state)

        Spacer(Modifier.height(18.dp))
        FieldLabel("供应商")
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModelCatalog.providers.forEach { item ->
                SelectChip(
                    text = item.name,
                    selected = state.providerId == item.id,
                    onClick = { onProviderSelect(item.id) },
                )
            }
        }
        provider?.note?.let { note ->
            MemiFieldHint(note)
        }

        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = state.baseUrl,
            onValueChange = onBaseUrlChange,
            label = { Text("Base URL") },
            placeholder = { Text("https://api.deepseek.com") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = state.baseUrlError != null,
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(
                onNext = { focusManager.moveFocus(FocusDirection.Down) },
            ),
        )
        when {
            state.baseUrlError != null -> MemiFieldHint(state.baseUrlError, isError = true)

            keyHostMismatch -> MemiFieldHint(
                text = "已保存的 Key 绑定在 ${state.keyHost}。换地址后需要重新填 Key，它不会跟着走。",
                isError = true,
            )

            targetHost != null && !knownProvider -> MemiFieldHint(
                text = "Key 会发往 $targetHost —— 非内置供应商，请确认你信任这个地址。",
                isError = true,
            )

            targetHost != null -> MemiFieldHint("Key 只会发往 $targetHost，公网必须走 HTTPS。")
        }

        Spacer(Modifier.height(10.dp))
        ApiKeyField(
            state = state,
            onApiKeyChange = onApiKeyChange,
            onDone = { focusManager.clearFocus() },
            onRequestClear = onRequestClearApiKey,
        )

        Spacer(Modifier.height(18.dp))
        FieldLabel("模型")
        val presets = provider?.models.orEmpty()
        if (presets.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                presets.forEach { preset ->
                    SelectChip(
                        text = preset.id,
                        selected = state.model.trim() == preset.id,
                        onClick = { onModelChange(preset.id) },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        OutlinedTextField(
            value = state.model,
            onValueChange = onModelChange,
            label = { Text("模型名称") },
            placeholder = { Text("deepseek-flash") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = state.modelError != null,
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        )
        when {
            state.modelError != null -> MemiFieldHint(state.modelError, isError = true)
            presets.isEmpty() -> MemiFieldHint("填服务商文档里的模型 ID；本地模型填已经 pull 下来的名字。")
            else -> MemiFieldHint(
                presets.firstOrNull { it.id == state.model.trim() }?.hint
                    ?: "上面的预设只是快捷填充，服务商调整后也可以直接改。",
            )
        }

        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "回复风格",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "发散程度 ${"%.1f".format(state.temperature)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        /*
         * Material3 1.5 起 value/onValueChange 重载已弃用，改用 SliderState。
         * 外部改动（切换预设、重置）要同步回滑杆；拖动时 state.value 已经是新值，
         * 这里比较后不会重复写，不会和手势抢。
         */
        val temperatureState = remember {
            SliderState(value = state.temperature, steps = 9, trackRange = 0.2f..1.2f)
        }
        LaunchedEffect(state.temperature) {
            if (temperatureState.value != state.temperature) {
                temperatureState.value = state.temperature
            }
        }
        Slider(
            state = temperatureState,
            onValueChange = onTemperatureChange,
        )
        Text(
            text = "越高越活泼，越低越克制；陪伴型人格建议 0.8 左右。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (provider?.supportsThinkingToggle == true) {
            Spacer(Modifier.height(10.dp))
            MemiSwitchRow(
                title = "思考模式",
                subtitle = "复杂问题更准，但更慢也更贵；日常聊天建议关闭。",
                checked = state.enableThinking,
                onCheckedChange = onThinkingChange,
            )
        }

        if (!speechSupported) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "语音输入与朗读只支持官方 DeepSeek 地址；换用其他供应商仍可正常聊天。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectChip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(text, style = MaterialTheme.typography.labelMedium) },
        shape = RoundedCornerShape(50),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

/**
 * 「当前生效」摘要：把"现在到底用的是哪家、哪个模型、有没有 Key"压成一行，
 * 取代过去只能靠滚动整张表单来推断自己的配置状态。
 */
@Composable
private fun CurrentConfigStrip(state: SettingsUiState) {
    val providerName = ModelCatalog.providerFor(state.savedBaseUrl)?.name
        ?: ModelCatalog.hostOf(state.savedBaseUrl)
        ?: "自定义"
    val host = ModelCatalog.hostOf(state.savedBaseUrl)
    val connected = state.hasApiKey && state.testSucceeded != false

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MemiDimens.ControlRadius),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Container),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = when {
                    state.hasUnsavedChanges -> MaterialTheme.colorScheme.tertiary
                    connected -> MaterialTheme.colorScheme.secondary
                    else -> MaterialTheme.colorScheme.outline
                },
                modifier = Modifier.size(8.dp),
            ) {}
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "${state.savedModel.ifBlank { "未配置模型" }} · $providerName",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = buildString {
                        if (host != null) append(host)
                        when {
                            state.hasUnsavedChanges -> {
                                if (host != null) append(" · ")
                                append("改动还没保存")
                            }
                            state.hasApiKey -> {
                                if (host != null) append(" · ")
                                append("Key 已保存")
                            }
                            else -> {
                                if (host != null) append(" · ")
                                append("还没有 Key，${state.personaName}还不能开口")
                            }
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
                )
            }
            if (state.hasUnsavedChanges) {
                Spacer(Modifier.width(8.dp))
                TagPill(
                    text = "未保存",
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }
    }
}

@Composable
private fun ModelStatusPill(state: SettingsUiState) {
    val (text, container, content) = when {
        state.testing -> Triple(
            "正在测试",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.testSucceeded == true -> Triple(
            "连接正常",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        state.testSucceeded == false -> Triple(
            "连接失败",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
        state.hasApiKey -> Triple(
            "已配置 Key",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
        )
        else -> Triple(
            "未接入模型",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (state.testSucceeded == true) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(14.dp),
                tint = MaterialTheme.colorScheme.secondary,
            )
        }
        TagPill(text = text, containerColor = container, contentColor = content)
    }
}

/**
 * 明文换成圆点，等价于原来的 PasswordVisualTransformation。
 * 只改"显示出来的字符"，真正的文本还在 TextFieldState 里——
 * 这一点和旧的 visualTransformation 一致，不是加密。
 */
private val PasswordMask = OutputTransformation {
    if (length > 0) {
        replace(0, length, "\u2022".repeat(length))
    }
}

@Composable
private fun ApiKeyField(
    state: SettingsUiState,
    onApiKeyChange: (String) -> Unit,
    onDone: () -> Unit,
    onRequestClear: () -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    /*
     * Compose 1.13 起 value/onValueChange 版的 OutlinedTextField 与 VisualTransformation
     * 都弃用了，掩码改用 outputTransformation。而 outputTransformation 只有 TextFieldState
     * 版本才有，所以这个字段一并迁过去。
     *
     * 与对话输入框同一套双向同步：外部（清空、粘贴、从设置回填）写进来，
     * 每次编辑再推回 ViewModel。
     */
    val keyState = rememberTextFieldState(state.apiKeyInput)
    LaunchedEffect(state.apiKeyInput) {
        if (keyState.text.toString() != state.apiKeyInput) {
            keyState.setTextAndPlaceCursorAtEnd(state.apiKeyInput)
        }
    }
    LaunchedEffect(keyState) {
        snapshotFlow { keyState.text.toString() }
            .distinctUntilChanged()
            .collect { onApiKeyChange(it) }
    }
    OutlinedTextField(
        state = keyState,
        label = { Text("API Key") },
        placeholder = {
            Text(
                if (state.hasApiKey) "已保存，留空表示不修改" else "sk-…",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        modifier = Modifier.fillMaxWidth(),
        lineLimits = TextFieldLineLimits.SingleLine,
        shape = RoundedCornerShape(MemiDimens.ControlRadius),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = ImeAction.Done,
        ),
        onKeyboardAction = KeyboardActionHandler { onDone() },
        outputTransformation = if (visible) null else PasswordMask,
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (visible) "隐藏" else "显示",
                )
            }
        },
    )
    if (state.hasApiKey) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.keyHost?.let { "已保存 · 绑定 $it" } ?: "已保存到本机",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRequestClear) {
                Text("清除 Key", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
