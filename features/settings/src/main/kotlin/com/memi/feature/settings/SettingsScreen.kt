package com.memi.feature.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.audit.AgentAuditType
import com.memi.domain.capability.CapabilityId
import com.memi.domain.capability.CapabilityState
import com.memi.domain.capability.CapabilityStatus
import com.memi.domain.capability.ShizukuStatus
import com.memi.domain.health.HealthPermissions
import com.memi.domain.skill.SkillCategory
import com.memi.feature.backup.SettingsBackupCard
import com.memi.ui.components.BalancedSplit
import com.memi.ui.components.MemiCard
import com.memi.ui.components.MemiHeader
import com.memi.ui.components.MemiSwitchRow
import com.memi.ui.components.SectionTitle
import com.memi.ui.components.SoftDivider
import com.memi.ui.components.TagPill
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import com.memi.ui.util.formatRelative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingsRoute(
    onOpenDrawer: (() -> Unit)? = null,
    onOpenDebug: () -> Unit = {},
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(
        state = state,
        onOpenDrawer = onOpenDrawer,
        onOpenDebug = onOpenDebug,
        onProviderSelect = viewModel::onProviderSelect,
        onBaseUrlChange = viewModel::onBaseUrlChange,
        onModelChange = viewModel::onModelChange,
        onThinkingChange = viewModel::onThinkingChange,
        onApiKeyChange = viewModel::onApiKeyChange,
        onTemperatureChange = viewModel::onTemperatureChange,
        onAutoPlayTtsChange = viewModel::setAutoPlayTts,
        onSave = viewModel::save,
        onTestConnection = viewModel::testConnection,
        onRequestClearApiKey = viewModel::requestClearApiKey,
        onDismissClearApiKey = viewModel::dismissClearApiKey,
        onConfirmClearApiKey = viewModel::confirmClearApiKey,
        onRequestClearChat = viewModel::requestClearChat,
        onDismissClearChat = viewModel::dismissClearChat,
        onConfirmClearChat = viewModel::confirmClearChat,
        onRequestClearMemory = viewModel::requestClearMemory,
        onDismissClearMemory = viewModel::dismissClearMemory,
        onConfirmClearMemory = viewModel::confirmClearMemory,
        onDismissNotice = viewModel::dismissNotice,
        onDismissError = viewModel::dismissError,
        onSkillToggle = viewModel::setSkillEnabled,
        onRequestClearAudit = viewModel::requestClearAudit,
        onDismissClearAudit = viewModel::dismissClearAudit,
        onConfirmClearAudit = viewModel::confirmClearAudit,
        onRefreshCapabilities = viewModel::refreshCapabilities,
        onRequestCapability = viewModel::requestCapability,
        onRequestShizukuPermission = viewModel::requestShizukuPermission,
        onNotificationDigestToggle = viewModel::setNotificationDigest,
        onAutoDigestToggle = viewModel::setAutoDigest,
        onObservationToggle = viewModel::setObservation,
        onHealthToggle = viewModel::setHealthData,
        onWeeklyReviewToggle = viewModel::setWeeklyReview,
    )
}

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onProviderSelect: (String) -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onThinkingChange: (Boolean) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onTemperatureChange: (Float) -> Unit,
    onAutoPlayTtsChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onTestConnection: () -> Unit,
    onRequestClearApiKey: () -> Unit,
    onDismissClearApiKey: () -> Unit,
    onConfirmClearApiKey: () -> Unit,
    onRequestClearChat: () -> Unit,
    onDismissClearChat: () -> Unit,
    onConfirmClearChat: () -> Unit,
    onRequestClearMemory: () -> Unit,
    onDismissClearMemory: () -> Unit,
    onConfirmClearMemory: () -> Unit,
    onDismissNotice: () -> Unit,
    onDismissError: () -> Unit,
    onSkillToggle: (String, Boolean) -> Unit,
    onRequestClearAudit: () -> Unit,
    onDismissClearAudit: () -> Unit,
    onConfirmClearAudit: () -> Unit,
    onRefreshCapabilities: () -> Unit = {},
    onRequestCapability: (CapabilityId) -> Unit = {},
    onRequestShizukuPermission: () -> Unit = {},
    onNotificationDigestToggle: (Boolean) -> Unit = {},
    onAutoDigestToggle: (Boolean) -> Unit = {},
    onObservationToggle: (Boolean) -> Unit = {},
    onHealthToggle: (Boolean) -> Unit = {},
    onWeeklyReviewToggle: (Boolean) -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null,
    onOpenDebug: () -> Unit = {},
) {
    LaunchedEffect(state.notice) {
        if (state.notice != null) {
            delay(3200)
            onDismissNotice()
        }
    }
    LaunchedEffect(state.error) {
        if (state.error != null) {
            delay(5000)
            onDismissError()
        }
    }
    // 设置页每次进来都重查一次系统能力：用户可能刚从系统设置回来。
    LaunchedEffect(Unit) { onRefreshCapabilities() }

    // 头部固定在顶部：设置页很长，之前标题和返回键会跟着列表滚出屏幕，
    // 车机上没有系统返回键，滚下去就真的回不去了。
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column {
                MemiHeader(
                    title = "设置",
                    subtitle = "能力、权限与本地数据",
                    onOpenDrawer = onOpenDrawer,
                )
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
                )
            }
        }

        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val oneRowBar = maxWidth >= 560.dp
            // 宽屏（车机 1260dp、平板）走双栏：单栏 960dp 时表单会被拉得又长又空。
            val twoColumn = maxWidth >= 840.dp
            Box(Modifier.fillMaxSize()) {
                if (twoColumn) {
                    // 左栏原来固定放"模型 / 技能 / 声音"，右栏固定放"审计 / 数据 / 权限 / 关于"，
                    // 但两边块数和高度都差得多，右栏会拖出一大截空白。
                    // 改成按实量高度挑切点：顺序不变，只是前面几块放左栏、后面几块放右栏。
                    val sections: List<@Composable () -> Unit> = listOf(
                        {
                            ModelAccessSection(
                                state = state,
                                onProviderSelect = onProviderSelect,
                                onBaseUrlChange = onBaseUrlChange,
                                onModelChange = onModelChange,
                                onThinkingChange = onThinkingChange,
                                onApiKeyChange = onApiKeyChange,
                                onTemperatureChange = onTemperatureChange,
                                onRequestClearApiKey = onRequestClearApiKey,
                            )
                        },
                        { AbilitiesCard(
                            state = state,
                            onToggleSkill = onSkillToggle,
                            onNotificationDigestToggle = onNotificationDigestToggle,
                            onAutoDigestToggle = onAutoDigestToggle,
                            onObservationToggle = onObservationToggle,
                            onHealthToggle = onHealthToggle,
                            onWeeklyReviewToggle = onWeeklyReviewToggle,
                            onRequestCapability = onRequestCapability,
                            autoPlayTts = state.autoPlayTts,
                            hasApiKey = state.hasApiKey,
                            onAutoPlayTtsChange = onAutoPlayTtsChange,
                        ) },
                        {
                            PermissionNotificationCard(
                                state = state,
                                onRequestCapability = onRequestCapability,
                                onRequestShizukuPermission = onRequestShizukuPermission,
                                onRefresh = onRefreshCapabilities,
                            )
                        },
                        { AuditCard(audits = state.audits, onRequestClear = onRequestClearAudit) },
                        { SettingsBackupCard() },
                        { LocalDataCard(onRequestClearChat, onRequestClearMemory) },
                        { AboutCard(hasCrash = state.hasCrash, onOpenDebug = onOpenDebug) },
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = MemiDimens.ScreenGutter,
                                end = MemiDimens.ScreenGutter,
                                top = 6.dp,
                            ),
                    ) {
                        BalancedSplit(
                            count = sections.size,
                            // 这一页两栏之间一直留的是页面边距，比区块间距宽，别改。
                            horizontalGap = MemiDimens.ScreenGutter,
                        ) { index -> sections[index]() }
                        Spacer(Modifier.height(MemiDimens.ActionBarClearance))
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = MemiDimens.ActionBarClearance,
                        ),
                        verticalArrangement = Arrangement.spacedBy(MemiDimens.SectionGap),
                    ) {
                        item {
                            Section {
                                ModelAccessSection(
                                    state = state,
                                    onProviderSelect = onProviderSelect,
                                    onBaseUrlChange = onBaseUrlChange,
                                    onModelChange = onModelChange,
                                    onThinkingChange = onThinkingChange,
                                    onApiKeyChange = onApiKeyChange,
                                    onTemperatureChange = onTemperatureChange,
                                    onRequestClearApiKey = onRequestClearApiKey,
                                )
                            }
                        }

                        item {
                            Section {
                                AbilitiesCard(
                                    state = state,
                                    onToggleSkill = onSkillToggle,
                                    onNotificationDigestToggle = onNotificationDigestToggle,
                                    onAutoDigestToggle = onAutoDigestToggle,
                                    onObservationToggle = onObservationToggle,
                                    onHealthToggle = onHealthToggle,
                                    onWeeklyReviewToggle = onWeeklyReviewToggle,
                                    onRequestCapability = onRequestCapability,
                                    autoPlayTts = state.autoPlayTts,
                                    hasApiKey = state.hasApiKey,
                                    onAutoPlayTtsChange = onAutoPlayTtsChange,
                                )
                            }
                        }

                        item {
                            Section {
                                PermissionNotificationCard(
                                    state = state,
                                    onRequestCapability = onRequestCapability,
                                    onRequestShizukuPermission = onRequestShizukuPermission,
                                    onRefresh = onRefreshCapabilities,
                                )
                            }
                        }

                        item {
                            Section { AuditCard(audits = state.audits, onRequestClear = onRequestClearAudit) }
                        }

                        item { Section { SettingsBackupCard() } }

                        item {
                            Section { LocalDataCard(onRequestClearChat, onRequestClearMemory) }
                        }

                        item {
                            Section {
                                AboutCard(hasCrash = state.hasCrash, onOpenDebug = onOpenDebug)
                            }
                        }
                    }
                }

                SettingsActionBar(
                    state = state,
                    oneRow = oneRowBar,
                    onSave = onSave,
                    onTest = onTestConnection,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    if (state.showClearApiKeyConfirm) {
        AlertDialog(
            onDismissRequest = onDismissClearApiKey,
            title = { Text("清除 API Key？") },
            text = { Text("清除后${state.personaName}将无法回复，直到你重新填入 Key。") },
            confirmButton = {
                TextButton(onClick = onConfirmClearApiKey) {
                    Text("清除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = onDismissClearApiKey) { Text("取消") } },
        )
    }
    if (state.showClearChatConfirm) {
        AlertDialog(
            onDismissRequest = onDismissClearChat,
            title = { Text("清空对话记录？") },
            text = { Text("聊天消息会被删除，${state.personaName}已经记住的小事不受影响。") },
            confirmButton = {
                TextButton(onClick = onConfirmClearChat) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = onDismissClearChat) { Text("取消") } },
        )
    }
    if (state.showClearMemoryConfirm) {
        AlertDialog(
            onDismissRequest = onDismissClearMemory,
            title = { Text("清空全部记忆？") },
            text = { Text("${state.personaName}会忘记所有记住的小事。这一步无法撤销。") },
            confirmButton = {
                TextButton(onClick = onConfirmClearMemory) {
                    Text("全部清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = onDismissClearMemory) { Text("取消") } },
        )
    }
    if (state.showClearAuditConfirm) {
        AlertDialog(
            onDismissRequest = onDismissClearAudit,
            title = { Text("清空技能审计？") },
            text = { Text("只会删除本机的技能/工具调用记录，不影响技能开关和聊天。") },
            confirmButton = {
                TextButton(onClick = onConfirmClearAudit) {
                    Text("清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = onDismissClearAudit) { Text("取消") } },
        )
    }
}

/** 页面统一左右边距；卡片自己不再各自补 padding。 */
@Composable
private fun Section(content: @Composable () -> Unit) {
    Box(Modifier.padding(horizontal = MemiDimens.ScreenGutter)) {
        content()
    }
}

/**
 * 常驻底部操作条。
 *
 * 之前「保存配置 / 测试连接」压在模型卡片最底部，车机 503dp 的高度下要滚过一整屏才能点到，
 * 而且保存成功后没有任何持续的状态提示。现在它固定在页面底部，
 * 左边的状态行会依次显示：报错 → 保存提示 → 测试结果 → 当前配置。
 */
@Composable
private fun SettingsActionBar(
    state: SettingsUiState,
    oneRow: Boolean,
    onSave: () -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (statusText, statusColor) = when {
        state.error != null -> state.error to MaterialTheme.colorScheme.error
        state.notice != null -> state.notice to MaterialTheme.colorScheme.secondary
        state.testMessage != null -> state.testMessage to if (state.testSucceeded == true) {
            MaterialTheme.colorScheme.secondary
        } else {
            MaterialTheme.colorScheme.error
        }
        state.hasUnsavedChanges -> "有改动还没保存" to MaterialTheme.colorScheme.tertiary
        state.hasApiKey -> "模型配置已保存" to MaterialTheme.colorScheme.onSurfaceVariant
        else -> "还没接入模型，${state.personaName}还不能聊天" to MaterialTheme.colorScheme.onSurfaceVariant
    }

    val saveEnabled = state.hasUnsavedChanges && !state.saving && !state.testing
    val testEnabled = !state.testing && !state.saving

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 12.dp,
    ) {
        Column {
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
            )
            if (oneRow) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MemiDimens.ScreenGutter, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusLine(text = statusText, color = statusColor, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    BarButtons(
                        state = state,
                        saveEnabled = saveEnabled,
                        testEnabled = testEnabled,
                        onSave = onSave,
                        onTest = onTest,
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MemiDimens.ScreenGutter, vertical = 10.dp),
                ) {
                    StatusLine(text = statusText, color = statusColor)
                    Spacer(Modifier.height(10.dp))
                    BarButtons(
                        state = state,
                        saveEnabled = saveEnabled,
                        testEnabled = testEnabled,
                        onSave = onSave,
                        onTest = onTest,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(color, CircleShape),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = color,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BarButtons(
    state: SettingsUiState,
    saveEnabled: Boolean,
    testEnabled: Boolean,
    onSave: () -> Unit,
    onTest: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = onTest,
            enabled = testEnabled,
            modifier = Modifier.height(42.dp),
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
            contentPadding = PaddingValues(horizontal = 16.dp),
        ) {
            if (state.testing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text("测试中", style = MaterialTheme.typography.labelMedium)
            } else {
                Text(
                    // 测试会先落盘，按钮名直接说清楚，避免"只想测一下"却改了配置的意外。
                    text = if (state.hasUnsavedChanges) "保存并测试" else "测试连接",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Button(
            onClick = onSave,
            enabled = saveEnabled,
            modifier = Modifier.height(42.dp),
            shape = RoundedCornerShape(MemiDimens.ControlRadius),
            contentPadding = PaddingValues(horizontal = 18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            if (state.saving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = if (state.hasUnsavedChanges) "保存配置" else "已保存",
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun AbilitiesCard(
    state: SettingsUiState,
    onToggleSkill: (String, Boolean) -> Unit,
    onNotificationDigestToggle: (Boolean) -> Unit,
    onAutoDigestToggle: (Boolean) -> Unit,
    onObservationToggle: (Boolean) -> Unit,
    onHealthToggle: (Boolean) -> Unit,
    onWeeklyReviewToggle: (Boolean) -> Unit,
    onRequestCapability: (CapabilityId) -> Unit,
    autoPlayTts: Boolean,
    hasApiKey: Boolean,
    onAutoPlayTtsChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val notificationAccess = state.capabilities.granted(CapabilityId.NOTIFICATION_ACCESS)
    val usageAccess = state.capabilities.granted(CapabilityId.USAGE_ACCESS)
    MemiCard {
        SectionTitle(
            text = "能力与开关",
            subtitle = "生活、对话和声音的开关都在这里；「生活」页只展示结果。",
        )
        Spacer(Modifier.height(8.dp))
        GroupLabel("生活")
        MemiSwitchRow(
            title = "替你收着通知",
            checked = state.featureToggles.notificationDigest,
            onCheckedChange = onNotificationDigestToggle,
            subtitle = "把今天的通知收成一段话；验证码只报数量",
        )
        PermissionActionRow(
            label = "看通知",
            granted = notificationAccess,
            shizukuReady = state.shizuku.ready,
            busy = state.capabilityBusy == CapabilityId.NOTIFICATION_ACCESS,
            onAction = {
                if (state.shizuku.ready) {
                    onRequestCapability(CapabilityId.NOTIFICATION_ACCESS)
                } else {
                    openCapabilitySettings(context, CapabilityId.NOTIFICATION_ACCESS)
                }
            },
        )
        Spacer(Modifier.height(4.dp))
        MemiSwitchRow(
            title = "每晚 22:00 自动发一条",
            checked = state.featureToggles.autoDigest,
            onCheckedChange = onAutoDigestToggle,
            subtitle = if (state.featureToggles.notificationDigest) {
                "只在你打开通知摘要时有效"
            } else {
                "先打开上面的「替你收着通知」"
            },
            enabled = state.featureToggles.notificationDigest,
        )
        Spacer(Modifier.height(6.dp))
        MemiSwitchRow(
            title = "留意你的生活",
            checked = state.featureToggles.observation,
            onCheckedChange = onObservationToggle,
            subtitle = "看看最近的作息、屏幕时间和吵不吵",
        )
        PermissionActionRow(
            label = "看手机使用情况",
            granted = usageAccess,
            shizukuReady = state.shizuku.ready,
            busy = state.capabilityBusy == CapabilityId.USAGE_ACCESS,
            onAction = {
                if (state.shizuku.ready) {
                    onRequestCapability(CapabilityId.USAGE_ACCESS)
                } else {
                    openCapabilitySettings(context, CapabilityId.USAGE_ACCESS)
                }
            },
        )
        Spacer(Modifier.height(6.dp))
        MemiSwitchRow(
            title = "运动与健康",
            checked = state.featureToggles.healthData,
            onCheckedChange = onHealthToggle,
            subtitle = "读步数、运动、心率和睡眠；手表/手环同步到健康连接即可",
        )
        HealthPermissionSection()
        Spacer(Modifier.height(6.dp))
        MemiSwitchRow(
            title = "陪你回顾",
            checked = state.featureToggles.weeklyReview,
            onCheckedChange = onWeeklyReviewToggle,
            subtitle = "用聊过的事和记住的小事，写一封这周/这个月的信",
        )

        Spacer(Modifier.height(10.dp))
        SoftDivider()
        Spacer(Modifier.height(8.dp))
        GroupLabel("对话")
        state.skillToggles.forEachIndexed { index, toggle ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = toggle.manifest.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.width(6.dp))
                        TagPill(
                            text = categoryLabel(toggle.manifest.category),
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Chip),
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = toggle.manifest.description,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    skillDetail(toggle.manifest.id, state.personaName)?.let { detail ->
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = toggle.enabled,
                    onCheckedChange = { enabled -> onToggleSkill(toggle.manifest.id, enabled) },
                )
            }
            if (index < state.skillToggles.lastIndex) {
                SoftDivider(Modifier.padding(vertical = 2.dp))
            }
        }

        Spacer(Modifier.height(10.dp))
        SoftDivider()
        Spacer(Modifier.height(8.dp))
        GroupLabel("声音")
        MemiSwitchRow(
            title = "自动朗读回复",
            subtitle = if (hasApiKey) {
                "关闭后仍可以点回复下方的喇叭手动朗读。"
            } else {
                "接入 DeepSeek 并配置 Key 后生效；没有 Key 时不会出声。"
            },
            checked = autoPlayTts,
            onCheckedChange = onAutoPlayTtsChange,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "音色固定为海星（stella）；语速和音高会随人格设定变化，朗读会消耗语音额度。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
    )
    Spacer(Modifier.height(2.dp))
}

@Composable
private fun PermissionActionRow(
    label: String,
    granted: Boolean,
    shizukuReady: Boolean,
    busy: Boolean,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(
                    color = if (granted) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.tertiary
                    },
                    shape = CircleShape,
                ),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (granted) "$label：已允许" else "$label：未允许",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (!granted) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            } else {
                TextButton(onClick = onAction) {
                    Text(
                        text = if (shizukuReady) "一键允许" else "去设置",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

private fun List<CapabilityStatus>.granted(id: CapabilityId): Boolean =
    firstOrNull { it.id == id }?.state == CapabilityState.GRANTED

/** 这个技能到底会动什么。写人话，不显示工具 id。 */
private fun skillDetail(skillId: String, personaName: String): String? = when (skillId) {
    "daily_review" -> "会读今天的对话和记住的小事，写一段回顾；没有素材时不会硬凑"
    "calendar_assistant" -> "只读系统日历，回答今天/明天的安排"
    "calendar_write" -> "会请求写入系统日历，每次都要你点确认"
    "memory_companion" -> "不调用工具，只是提醒${personaName}多用记得的事"
    else -> null
}

@Composable
private fun AuditCard(
    audits: List<AgentAuditEntry>,
    onRequestClear: () -> Unit,
) {
    MemiCard {
        SectionTitle(
            text = "技能审计",
            subtitle = "最近 8 条，仅保存在本机；不记录用户原文和日程内容。",
            trailing = {
                if (audits.isNotEmpty()) {
                    TextButton(onClick = onRequestClear) {
                        Text("清空", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
        )
        Spacer(Modifier.height(6.dp))
        if (audits.isEmpty()) {
            Text(
                text = "还没有技能或工具调用记录。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            audits.forEachIndexed { index, entry ->
                AuditRow(entry)
                if (index < audits.lastIndex) {
                    SoftDivider(Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}

@Composable
private fun AuditRow(entry: AgentAuditEntry) {
    val title = when (entry.type) {
        AgentAuditType.SKILL_ACTIVATED -> entry.skillName ?: entry.skillId ?: "技能"
        AgentAuditType.TOOL_EXECUTED -> toolLabel(entry.toolId)
        AgentAuditType.CARD_STATE -> "回执卡"
        AgentAuditType.CAPABILITY_CHANGED -> capabilityLabel(entry.toolId)
        AgentAuditType.ACTION_REQUESTED,
        AgentAuditType.ACTION_CONFIRMED,
        AgentAuditType.ACTION_CANCELLED,
        -> toolLabel(entry.toolId)
    }
    val subtitle = when (entry.type) {
        AgentAuditType.SKILL_ACTIVATED -> "技能命中" + (entry.detail?.let { " · $it" } ?: "")
        AgentAuditType.TOOL_EXECUTED -> "工具执行 · " + if (entry.success) "成功" else "失败"
        AgentAuditType.ACTION_REQUESTED -> "动作请求 · 等待确认"
        AgentAuditType.ACTION_CONFIRMED -> "动作确认 · " + if (entry.success) "已写入" else "写入失败"
        AgentAuditType.ACTION_CANCELLED -> "动作取消 · 已取消"
        AgentAuditType.CARD_STATE -> "卡片 · " + cardAuditLabel(entry.detail, entry.success)
        AgentAuditType.CAPABILITY_CHANGED ->
            "系统能力 · " + if (entry.success) "已开启" else "未成功"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(
                    color = if (entry.success) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    shape = CircleShape,
                ),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = formatRelative(entry.createdAt),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        )
    }
}

/** 卡片审计的 detail 形如 "calendar_write:confirm"，翻成一句人话。 */
private fun cardAuditLabel(detail: String?, success: Boolean): String {
    val kind = when (detail?.substringBefore(':')) {
        "calendar_write" -> "日程"
        "timer" -> "提醒"
        "goal_done" -> "约定"
        else -> "卡片"
    }
    val action = when (detail?.substringAfter(':', "")) {
        "confirm" -> "确认写入"
        "retry" -> "重试写入"
        "cancel" -> "取消"
        "expired" -> "已过期"
        "fired" -> "已响过"
        else -> ""
    }
    return when {
        action == "已过期" || action == "已响过" -> "$kind $action"
        action.isEmpty() -> kind
        success -> "$kind $action · 成功"
        else -> "$kind $action · 失败"
    }
}

private fun categoryLabel(category: SkillCategory): String = when (category) {
    SkillCategory.DAILY -> "日常"
    SkillCategory.CALENDAR -> "日程"
    SkillCategory.MEMORY -> "记忆"
    SkillCategory.HEALTH -> "健康"
    SkillCategory.DEVICE -> "设备"
    SkillCategory.CONTENT -> "内容"
}

private fun toolLabel(toolId: String?): String = when (toolId) {
    "timer" -> "计时器"
    "calendar.query" -> "日历查询"
    "review.today" -> "每日回顾"
    "calendar.write" -> "日历写入"
    else -> toolId ?: "工具"
}

private fun capabilityLabel(id: String?): String = when (id) {
    "notifications" -> "通知权限"
    "exact_alarm" -> "精确提醒"
    "battery_unrestricted" -> "电池无限制"
    "notification_access" -> "通知读取"
    "usage_access" -> "使用情况访问"
    "dnd_access" -> "勿扰访问"
    else -> "系统能力"
}

@Composable
private fun LocalDataCard(
    onRequestClearChat: () -> Unit,
    onRequestClearMemory: () -> Unit,
) {
    MemiCard {
        SectionTitle("本地数据")
        Spacer(Modifier.height(6.dp))
        DataRow(
            icon = Icons.Rounded.Memory,
            title = "清空全部记忆",
            subtitle = "默认只保存在这台设备上，删除后无法恢复",
            onClick = onRequestClearMemory,
        )
        SoftDivider(Modifier.padding(vertical = 4.dp))
        DataRow(
            icon = Icons.Rounded.DeleteOutline,
            title = "清空对话记录",
            subtitle = "只删除聊天消息，已经整理出的记忆会保留",
            onClick = onRequestClearChat,
        )
    }
}

@Composable
private fun AboutCard(hasCrash: Boolean, onOpenDebug: () -> Unit) {
    // 版本号只从安装包读，不在代码里写死：改 versionName 就够，不会再出现
    // 「关于页停在上一版」这种事。读不到时给个占位，不崩也不显示 0.0。
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "—"
    }
    var taps by remember { mutableIntStateOf(0) }
    // 这是隐藏手势，不是按钮：不要水波纹，否则每点一次都像在暗示"再点我"。
    val interactionSource = remember { MutableInteractionSource() }
    MemiCard(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Track)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                ) {
                    taps += 1
                    if (taps >= ABOUT_TAPS_TO_DEBUG) {
                        taps = 0
                        onOpenDebug()
                    }
                },  
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Info,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "关于 Memi",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = "版本 $versionName · Apache 2.0 开源\n" +
                "Agent、记忆与人格运行在端侧；sqlite-vec 负责向量召回，日历与计时器走端侧工具。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (taps in 4 until ABOUT_TAPS_TO_DEBUG) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "再点 ${ABOUT_TAPS_TO_DEBUG - taps} 次打开诊断",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (hasCrash) {
            Spacer(Modifier.height(8.dp))
            SoftDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenDebug)
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "上次异常退出",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = "有崩溃记录可以查看和导出",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onOpenDebug) {
                    Text("查看诊断", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

private const val ABOUT_TAPS_TO_DEBUG = 7

@Composable
private fun PermissionNotificationCard(
    state: SettingsUiState,
    onRequestCapability: (CapabilityId) -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val rows = state.capabilities.filter { it.id in RELIABILITY_CAPABILITIES }
    MemiCard {
        SectionTitle(
            text = "权限与通知",
            subtitle = "通知、精确提醒、电池和日历权限；Shizuku 可选。",
        )
        Spacer(Modifier.height(8.dp))
        ShizukuRow(
            shizuku = state.shizuku,
            onRequestPermission = onRequestShizukuPermission,
        )
        SoftDivider(Modifier.padding(vertical = 6.dp))
        if (rows.isEmpty()) {
            Text(
                text = "正在检查…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            rows.forEachIndexed { index, status ->
                CapabilityRow(
                    status = status,
                    shizukuReady = state.shizuku.ready,
                    busy = state.capabilityBusy == status.id,
                    onRequest = { onRequestCapability(status.id) },
                    onOpenSettings = { openCapabilitySettings(context, status.id) },
                )
                if (index < rows.lastIndex) {
                    SoftDivider(Modifier.padding(vertical = 2.dp))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "自启动/后台限制没有统一 API，需要按机型在系统设置里手动开。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        SoftDivider()
        Spacer(Modifier.height(8.dp))
        GroupLabel("日历")
        CalendarPermissionSection()
        val notice = state.capabilityNotice
        if (notice != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onRefresh) {
                Text("重新检测", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

private val RELIABILITY_CAPABILITIES = setOf(
    CapabilityId.NOTIFICATIONS,
    CapabilityId.EXACT_ALARM,
    CapabilityId.BATTERY_UNRESTRICTED,
)

@Composable
private fun ShizukuRow(
    shizuku: ShizukuStatus,
    onRequestPermission: () -> Unit,
) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "Shizuku（可选）",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = shizuku.message,
                style = MaterialTheme.typography.labelSmall,
                color = if (shizuku.ready) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        when {
            !shizuku.running -> TextButton(onClick = { openShizukuGuide(context) }) {
                Text("怎么开", style = MaterialTheme.typography.labelMedium)
            }

            !shizuku.permissionGranted -> TextButton(onClick = onRequestPermission) {
                Text("授权", style = MaterialTheme.typography.labelMedium)
            }

            else -> Text(
                text = "已连接",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}

@Composable
private fun CapabilityRow(
    status: CapabilityStatus,
    shizukuReady: Boolean,
    busy: Boolean,
    onRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = capabilityTitle(status.id),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = capabilityStatusText(status),
                style = MaterialTheme.typography.labelSmall,
                color = when (status.state) {
                    CapabilityState.GRANTED -> MaterialTheme.colorScheme.secondary
                    CapabilityState.ERROR -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
            )
        } else if (!status.granted) {
            TextButton(onClick = if (shizukuReady) onRequest else onOpenSettings) {
                Text(
                    text = if (shizukuReady) "一键开启" else "去设置",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

private fun capabilityTitle(id: CapabilityId): String = when (id) {
    CapabilityId.NOTIFICATIONS -> "通知权限"
    CapabilityId.EXACT_ALARM -> "精确提醒"
    CapabilityId.BATTERY_UNRESTRICTED -> "电池无限制"
    CapabilityId.NOTIFICATION_ACCESS -> "通知读取"
    CapabilityId.USAGE_ACCESS -> "使用情况访问"
    CapabilityId.DND_ACCESS -> "勿扰访问"
}

private fun capabilityStatusText(status: CapabilityStatus): String = when (status.state) {
    CapabilityState.GRANTED -> "已开启"
    CapabilityState.UNSUPPORTED -> status.detail ?: "当前系统不需要"
    CapabilityState.ERROR -> "读取失败" + (status.detail?.let { "：$it" } ?: "")
    CapabilityState.MISSING -> status.detail ?: "未开启"
}

private fun openCapabilitySettings(context: Context, id: CapabilityId) {
    val intent: Intent? = when (id) {
        CapabilityId.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

        CapabilityId.EXACT_ALARM -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(
                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                Uri.parse("package:${context.packageName}"),
            )
        } else {
            null
        }

        CapabilityId.BATTERY_UNRESTRICTED ->
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}"),
            )

        CapabilityId.NOTIFICATION_ACCESS ->
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

        CapabilityId.USAGE_ACCESS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        CapabilityId.DND_ACCESS -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
    }
    if (intent != null) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

private fun openShizukuGuide(context: Context) {
    runCatching {
        context.startActivity(
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://shizuku.rikka.app/guide/setup/"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

/**
 * 运动与健康权限。
 *
 * Health Connect 的读权限是运行时授权，不走系统设置里的特殊访问，
 * 所以单独用 ActivityResultContract 发请求；关掉开关不会撤销系统里已经给的授权。
 */
@Composable
private fun HealthPermissionSection() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var providerStatus by remember { mutableStateOf<Int?>(null) }
    var granted by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun refresh() {
        scope.launch {
            val (sdk, permissions) = withContext(Dispatchers.IO) {
                val sdkStatus = runCatching { HealthConnectClient.getSdkStatus(context) }
                    .getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)
                val grantedPermissions = if (sdkStatus == HealthConnectClient.SDK_AVAILABLE) {
                    runCatching {
                        HealthConnectClient.getOrCreate(context)
                            .permissionController
                            .getGrantedPermissions()
                    }.getOrDefault(emptySet())
                } else {
                    emptySet()
                }
                sdkStatus to grantedPermissions
            }
            providerStatus = sdk
            granted = permissions
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { result ->
        granted = result
        refresh()
    }

    LaunchedEffect(Unit) { refresh() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val requested = HealthPermissions.READ_ALL
    val status = providerStatus
    when {
        status == null -> PermissionRow(
            title = "读取运动与健康",
            allowed = false,
            statusText = "正在检查…",
            actionText = null,
            onAction = {},
        )

        status != HealthConnectClient.SDK_AVAILABLE -> PermissionRow(
            title = "读取运动与健康",
            allowed = false,
            statusText = if (status == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
                "需要更新系统健康连接"
            } else {
                "需要先安装系统健康连接"
            },
            actionText = if (status == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
                "去更新"
            } else {
                "去安装"
            },
            onAction = { openHealthConnectInstall(context) },
        )

        else -> {
            val grantedCount = granted.count { it in requested }
            val allGranted = granted.containsAll(requested)
            PermissionRow(
                title = "读取运动与健康",
                allowed = allGranted,
                statusText = if (grantedCount == 0) {
                    "未允许"
                } else {
                    "已允许 $grantedCount/${requested.size} 项"
                },
                actionText = if (allGranted) null else if (grantedCount == 0) "去允许" else "补充允许",
                onAction = {
                    // 个别 ROM 上健康连接的授权页可能缺失，启动失败时退回系统设置，不要点了没反应。
                    runCatching { permissionLauncher.launch(requested) }
                        .onFailure { openHealthConnectFallback(context) }
                },
            )
        }
    }
    Spacer(Modifier.height(2.dp))
    Text(
        text = "会读取步数、距离、活动消耗、运动、心率、静息心率和睡眠；只在本机汇总，不上传。",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun openHealthConnectInstall(context: Context) {
    val candidates = listOf(
        Intent(
            Intent.ACTION_VIEW,
            Uri.parse("market://details?id=com.google.android.apps.healthdata"),
        ),
        Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata"),
        ),
    )
    if (!startFirstIntent(context, candidates)) openHealthConnectFallback(context)
}

/** 健康连接不可用 / 授权页启动失败时的兜底：先试健康设置，再退回系统设置。 */
private fun openHealthConnectFallback(context: Context) {
    val candidates = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            add(Intent("android.health.connect.action.HEALTH_HOME_SETTINGS"))
        }
        add(Intent("androidx.health.ACTION_HEALTH_CONNECT_SETTINGS"))
        add(Intent(Settings.ACTION_SETTINGS))
    }
    startFirstIntent(context, candidates)
}

private fun startFirstIntent(context: Context, intents: List<Intent>): Boolean {
    intents.forEach { intent ->
        if (runCatching {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
        ) {
            return true
        }
    }
    return false
}

@Composable
private fun CalendarPermissionSection() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var readGranted by remember { mutableStateOf(false) }
    var writeGranted by remember { mutableStateOf(false) }

    fun refresh() {
        readGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR,
        ) == PackageManager.PERMISSION_GRANTED
        writeGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CALENDAR,
        ) == PackageManager.PERMISSION_GRANTED
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { refresh() }

    fun requestCalendarPermissions() {
        permissionLauncher.launch(
            arrayOf(
                Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR,
            ),
        )
    }

    LaunchedEffect(Unit) { refresh() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    PermissionRow(
        title = "读取日程",
        allowed = readGranted,
        actionText = if (!readGranted) "去授权" else null,
        onAction = { requestCalendarPermissions() },
    )
    SoftDivider(Modifier.padding(vertical = 4.dp))
    PermissionRow(
        title = "写入日程",
        allowed = writeGranted,
        actionText = if (!writeGranted) "去授权" else null,
        onAction = { requestCalendarPermissions() },
    )
    Spacer(Modifier.height(2.dp))
    Text(
        text = "查询只读时间和标题；写入只会在你确认后执行。",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PermissionRow(
    title: String,
    allowed: Boolean,
    actionText: String?,
    onAction: () -> Unit,
    statusText: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = statusText ?: if (allowed) "已允许" else "未允许",
                style = MaterialTheme.typography.labelSmall,
                color = when {
                    allowed -> MaterialTheme.colorScheme.secondary
                    statusText == null -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        if (actionText != null) {
            TextButton(onClick = onAction) {
                Text(actionText, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun DataRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
