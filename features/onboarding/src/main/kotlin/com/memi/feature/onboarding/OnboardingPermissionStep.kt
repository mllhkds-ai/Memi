package com.memi.feature.onboarding

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.memi.ui.components.MemiCard
import com.memi.ui.components.SoftDivider
import com.memi.ui.components.TagPill
import com.memi.ui.theme.MemiTint

/**
 * 权限快照。通知/精确闹钟走系统能力查询，其余走运行时权限；
 * 页面回到前台时刷新，所以从系统设置回来后状态会立刻更新。
 */
private data class PermissionSnapshot(
    val notifications: Boolean = false,
    val exactAlarm: Boolean = false,
    val calendarRead: Boolean = false,
    val calendarWrite: Boolean = false,
    val recordAudio: Boolean = false,
) {
    val grantedCount: Int
        get() = listOf(
            notifications,
            exactAlarm,
            calendarRead,
            calendarWrite,
            recordAudio,
        ).count { it }
}

@Composable
internal fun OnboardingPermissionStep(assistantName: String) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var snapshot by remember { mutableStateOf(readPermissionSnapshot(context)) }
    var notificationRequested by remember { mutableStateOf(false) }
    var calendarRequested by remember { mutableStateOf(false) }
    var recordRequested by remember { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        notificationRequested = true
        snapshot = readPermissionSnapshot(context)
    }
    val calendarLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        calendarRequested = true
        snapshot = readPermissionSnapshot(context)
    }
    val recordLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        recordRequested = true
        snapshot = readPermissionSnapshot(context)
    }

    LaunchedEffect(Unit) {
        snapshot = readPermissionSnapshot(context)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                snapshot = readPermissionSnapshot(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun requestNotifications() {
        when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> openNotificationSettings(context)
            notificationRequested -> openNotificationSettings(context)
            else -> notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun requestCalendar() {
        if (calendarRequested) {
            openAppSettings(context)
        } else {
            calendarLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_CALENDAR,
                    Manifest.permission.WRITE_CALENDAR,
                ),
            )
        }
    }

    fun requestRecord() {
        if (recordRequested) {
            openAppSettings(context)
        } else {
            recordLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OnboardingStepHeading(
            eyebrow = "第三步 · 打声招呼",
            title = "把需要的能力交给${assistantName}",
            subtitle = "现在不授权也没关系，真正用到时还可以再来。所有权限都可以随时收回。",
        )

        PermissionSummaryCard(grantedCount = snapshot.grantedCount, total = 5)

        PermissionGroupCard(
            icon = Icons.Rounded.NotificationsActive,
            title = "提醒",
            subtitle = "计时器到点、${assistantName}主动想起你时，需要它找到你。",
        ) {
            PermissionItem(
                icon = Icons.Rounded.NotificationsActive,
                title = "通知",
                description = "到点提醒和主动问候会以通知出现",
                granted = snapshot.notifications,
                actionLabel = "去允许",
                onAction = { requestNotifications() },
            )
            SoftDivider(Modifier.padding(vertical = 2.dp))
            PermissionItem(
                icon = Icons.Rounded.Alarm,
                title = "精确提醒",
                description = "不开也能用，只是提醒可能晚几分钟",
                granted = snapshot.exactAlarm,
                actionLabel = "去设置",
                onAction = { openExactAlarmSettings(context) },
            )
        }

        PermissionGroupCard(
            icon = Icons.Rounded.CalendarMonth,
            title = "日历",
            subtitle = "只有问日程或新建日程时才会读取；写入前一定先给你确认。",
        ) {
            PermissionItem(
                icon = Icons.Rounded.CalendarMonth,
                title = "读取日程",
                description = "只读时间和标题，不读备注和参与者",
                granted = snapshot.calendarRead,
                actionLabel = "去允许",
                onAction = { requestCalendar() },
            )
            SoftDivider(Modifier.padding(vertical = 2.dp))
            PermissionItem(
                icon = Icons.Rounded.CalendarMonth,
                title = "写入日程",
                description = "只会写入你在对话里确认过的日程",
                granted = snapshot.calendarWrite,
                actionLabel = "去允许",
                onAction = { requestCalendar() },
            )
        }

        PermissionGroupCard(
            icon = Icons.Rounded.Mic,
            title = "语音",
            subtitle = "只有按住说话时才会打开麦克风。",
        ) {
            PermissionItem(
                icon = Icons.Rounded.Mic,
                title = "麦克风",
                description = "音频只用于转写，不会保存到本地",
                granted = snapshot.recordAudio,
                actionLabel = "去允许",
                onAction = { requestRecord() },
            )
        }

        MemiCard(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = MemiTint.Container),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "还差一步：接入模型",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "聊天需要你在「设置」里填入模型 API Key。记忆、人格和提醒不依赖它，" +
                    "可以先逛逛；进入首页后也会看到接入提示。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
}

@Composable
private fun PermissionSummaryCard(grantedCount: Int, total: Int) {
    MemiCard(
        containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.06f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "已开启 $grantedCount / $total 项",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "权限只用于对应功能；随时可以在系统设置里收回。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PermissionGroupCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    MemiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Chip),
                        RoundedCornerShape(11.dp),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun PermissionItem(
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val accent = if (granted) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .background(accent.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = accent,
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(7.dp))
                TagPill(
                    text = if (granted) "已允许" else "未开启",
                    containerColor = if (granted) {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MemiTint.Chip)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Chip)
                    },
                    contentColor = if (granted) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            Spacer(Modifier.height(1.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!granted) {
            Spacer(Modifier.width(6.dp))
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

private fun readPermissionSnapshot(context: Context): PermissionSnapshot = PermissionSnapshot(
    notifications = NotificationManagerCompat.from(context).areNotificationsEnabled(),
    exactAlarm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() ?: false
    } else {
        true
    },
    calendarRead = permissionGranted(context, Manifest.permission.READ_CALENDAR),
    calendarWrite = permissionGranted(context, Manifest.permission.WRITE_CALENDAR),
    recordAudio = permissionGranted(context, Manifest.permission.RECORD_AUDIO),
)

private fun permissionGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    runCatching { context.startActivity(intent) }
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val intent = Intent(
        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
        Uri.parse("package:${context.packageName}"),
    )
    runCatching { context.startActivity(intent) }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}"),
    )
    runCatching { context.startActivity(intent) }
}
