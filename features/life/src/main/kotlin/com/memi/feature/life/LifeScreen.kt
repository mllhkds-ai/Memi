package com.memi.feature.life

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memi.domain.health.HealthAccess
import com.memi.domain.health.HealthSnapshot
import com.memi.ui.components.MemiCard
import com.memi.ui.components.MemiHeader
import com.memi.ui.components.SectionTitle
import com.memi.ui.theme.LocalAssistantName
import com.memi.ui.theme.MemiDimens
import kotlinx.coroutines.delay
import org.koin.androidx.compose.koinViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** 首次进入至少让骨架停这么久；数据都就绪后再淡入内容。 */
private const val SKELETON_MIN_MS = 350L
private const val SKELETON_CROSSFADE_MS = 180

@Composable
fun LifeRoute(
    onOpenDrawer: (() -> Unit)? = null,
    onOpenSettings: () -> Unit = {},
    viewModel: LifeViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.onResume()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LifeScreen(
        state = state,
        onSelectReview = viewModel::selectReview,
        onAnalyze = viewModel::analyzeLife,
        onOpenDrawer = onOpenDrawer,
        onOpenSettings = onOpenSettings,
        onDismissHint = viewModel::dismissMissingHints,
        onClearDismissedHint = viewModel::clearDismissedHints,
    )
}

@Composable
fun LifeScreen(
    state: LifeUiState,
    onSelectReview: (Boolean) -> Unit,
    onAnalyze: () -> Unit,
    onOpenDrawer: (() -> Unit)? = null,
    onOpenSettings: () -> Unit = {},
    onDismissHint: (String) -> Unit = {},
    onClearDismissedHint: () -> Unit = {},
) {
    val assistantName = LocalAssistantName.current
    val missing = if (state.initializing) {
        emptyList()
    } else {
        buildList<Pair<String, String>> {
            if (!state.toggles.notificationDigest) {
                add("notification_digest" to "替你收通知还没打开")
            } else if (!state.notificationAccess) {
                add("notification_access" to "还差一个看通知的允许")
            }
            if (!state.toggles.observation) {
                add("observation" to "留意你的生活还没打开")
            } else if (!state.usageAccess) {
                add("usage_access" to "还差一个看手机使用情况的允许")
            }
            if (!state.toggles.healthData) {
                add("health_data" to "运动与健康还没打开")
            } else if (state.healthAccess == HealthAccess.PROVIDER_UNAVAILABLE) {
                add("health_provider" to "这台手机还没有系统健康连接")
            } else if (state.healthAccess == HealthAccess.PERMISSION_REQUIRED) {
                add("health_permission" to "还差一个看运动健康的允许")
            }
            if (!state.toggles.weeklyReview) {
                add("weekly_review" to "一起回看还没打开")
            }
        }
    }
    val missingSignature = missing.joinToString("|") { it.first }
    val missingItems = missing.joinToString("、") { it.second }
    val dismissedKeys = state.dismissedHintSignature
        ?.split("|")
        ?.filter { it.isNotBlank() }
        ?.toSet()
        .orEmpty()
    // 关掉过的同一批提醒不再反复弹；只有出现新的未开启项才重新显示。
    val showMissingHint = missing.any { it.first !in dismissedKeys }

    LaunchedEffect(state.initializing, missing.isEmpty()) {
        // 初始化阶段 missing 还是空的，不代表真的没有未开启项；此时不能清掉已关闭记录。
        if (!state.initializing && missing.isEmpty()) onClearDismissedHint()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.background) {
            MemiHeader(
                title = "生活",
                subtitle = "${assistantName}替你留意的小事，慢慢收在这里",
                onOpenDrawer = onOpenDrawer,
            )
        }
        // 首次进入时让骨架多停一会儿，再淡入内容；已有缓存内容则直接显示。
        var minSkeletonDone by remember { mutableStateOf(state.hasContent) }
        LaunchedEffect(Unit) {
            if (!minSkeletonDone) {
                delay(SKELETON_MIN_MS)
                minSkeletonDone = true
            }
        }
        // 数据没全就绪（或最短骨架还没走完）就继续显示骨架；全部就绪后一次性淡入。
        val showSkeleton = !state.firstLoadFinished || !minSkeletonDone

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MemiDimens.ScreenGutter),
        ) {
            Crossfade(
                targetState = showSkeleton,
                animationSpec = tween(SKELETON_CROSSFADE_MS),
                label = "lifeContent",
            ) { skeleton ->
                Column(verticalArrangement = Arrangement.spacedBy(MemiDimens.SectionGap)) {
                    Spacer(Modifier.height(2.dp))
                    if (skeleton) {
                        LifeSkeleton()
                    } else {
                        if (showMissingHint) {
                            EmptyHintCard(
                                title = "还有几件事没准备好",
                                body = missingItems +
                                    "。可以在「设置 → 能力与开关」里调整；这里先只给你看已经能看到的部分。",
                                onDismiss = { onDismissHint(missingSignature) },
                            )
                        }

                        TodayNotificationsCard(state = state)
                        RecentDaysCard(state = state)
                        HealthCard(state = state, onOpenSettings = onOpenSettings)
                        if (state.analysisAvailable) {
                            LifeAnalysisCard(state = state, onAnalyze = onAnalyze)
                        }
                        ReviewCard(state = state, onSelectReview = onSelectReview)
                        PrivacyFooter()
                    }
                }
            }
            Spacer(Modifier.height(MemiDimens.ActionBarClearance))
        }
    }
}

@Composable
private fun LifeSkeleton() {
    repeat(3) {
        MemiCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = CircleShape,
                        ),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SkeletonBar(widthFraction = 0.42f, height = 16.dp)
                    Spacer(Modifier.height(6.dp))
                    SkeletonBar(widthFraction = 0.78f, height = 10.dp)
                }
            }
            Spacer(Modifier.height(12.dp))
            SkeletonBar(widthFraction = 0.92f, height = 10.dp)
            Spacer(Modifier.height(6.dp))
            SkeletonBar(widthFraction = 0.64f, height = 10.dp)
        }
    }
}

@Composable
private fun SkeletonBar(widthFraction: Float, height: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .fillMaxWidth(widthFraction)
            .height(height)
            .background(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(6.dp),
            ),
    )
}

@Composable
private fun TodayNotificationsCard(state: LifeUiState) {
    val assistantName = LocalAssistantName.current
    MemiCard {
        SectionTitle(
            text = "今天替你收着的通知",
            subtitle = "只数消息通知，通知更新和播放不会重复算",
        )
        Spacer(Modifier.height(8.dp))
        val digestText = state.notificationDigestText
        when {
            state.initializing -> LoadingRow("正在数今天的通知…")
            !state.toggles.notificationDigest -> QuietNote("还没开始替你收通知。")
            !state.notificationAccess -> QuietNote("需要让${assistantName}看看通知，才能替你收着。")
            digestText != null -> {
                Text(
                    text = digestText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            state.notificationDigestLoading -> LoadingRow("正在数今天的通知…")
            else -> QuietNote("今天还没有消息通知。")
        }
    }
}

@Composable
private fun RecentDaysCard(state: LifeUiState) {
    val assistantName = LocalAssistantName.current
    MemiCard {
        SectionTitle(
            text = "最近的日子",
            subtitle = "${assistantName}留意到的作息、屏幕时间和吵不吵",
        )
        Spacer(Modifier.height(8.dp))
        val observationText = state.observationText
        when {
            state.initializing -> LoadingRow("正在回想最近这几天…")
            !state.toggles.observation -> QuietNote("还没开始留意你的日子。")
            !state.usageAccess -> QuietNote("需要让${assistantName}看看手机使用情况，才能留意到这些。")
            observationText != null -> Text(
                text = observationText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            state.observationLoading -> LoadingRow("正在回想最近这几天…")
            else -> QuietNote("最近的日子挺平静的。")
        }
    }
}

@Composable
private fun HealthCard(
    state: LifeUiState,
    onOpenSettings: () -> Unit,
) {
    MemiCard {
        SectionTitle(
            text = "运动和身体",
            subtitle = "步数、运动、心率和睡眠；手表/手环同步到健康连接就会汇总到这里",
        )
        Spacer(Modifier.height(8.dp))
        val snapshot = state.healthSnapshot
        when {
            state.initializing -> LoadingRow("正在看看今天的运动…")
            !state.toggles.healthData -> QuietNoteWithAction(
                text = "还没开始记录运动和健康。",
                actionText = "去设置打开",
                onAction = onOpenSettings,
            )

            state.healthAccess == HealthAccess.PROVIDER_UNAVAILABLE -> QuietNoteWithAction(
                text = "这台手机还没有系统健康连接。装好并把手表数据同步过来，就能在这里看到。",
                actionText = "去设置",
                onAction = onOpenSettings,
            )

            state.healthAccess == HealthAccess.PERMISSION_REQUIRED -> QuietNoteWithAction(
                text = "需要允许读取步数、运动、心率等数据。",
                actionText = "去设置允许",
                onAction = onOpenSettings,
            )

            state.healthAccess == null || state.healthLoading -> LoadingRow("正在读今天的运动…")
            snapshot == null || !snapshot.available -> QuietNote("暂时读不到运动与健康数据，稍后再试试。")
            !snapshot.hasData -> QuietNote("今天还没有运动数据。手表同步后这里会出现。")
            else -> HealthContent(snapshot)
        }
    }
}

@Composable
private fun HealthContent(snapshot: HealthSnapshot) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (snapshot.stepsToday > 0) {
            Text(
                text = "今天走了 ${snapshot.stepsToday} 步",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (snapshot.stepsWeek > 0) {
            Text(
                text = if (snapshot.stepsToday > 0) {
                    "本周累计 ${snapshot.stepsWeek} 步"
                } else {
                    "本周走了 ${snapshot.stepsWeek} 步"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val stats = buildList {
            if (snapshot.distanceTodayMeters > 0.0) {
                add("距离 ${formatHealthDistance(snapshot.distanceTodayMeters)}")
            }
            if (snapshot.activeCaloriesToday > 0.0) {
                add("活动消耗 ${snapshot.activeCaloriesToday.roundToInt()} 千卡")
            }
            snapshot.averageHeartRateToday?.let { add("平均心率 $it 次/分") }
            snapshot.restingHeartRate?.let { add("静息心率 $it 次/分") }
            snapshot.sleepMinutesLastNight?.let { add("昨晚睡了 ${formatHealthMinutes(it)}") }
        }
        stats.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { text ->
                    Text(
                        text = "· $text",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (snapshot.workoutMinutesWeek > 0) {
            Text(
                text = "本周运动 ${snapshot.workoutMinutesWeek} 分钟",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        snapshot.workouts.take(3).forEach { workout ->
            val suffix = workout.source?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            Text(
                text = "· ${workout.label} ${workout.minutes} 分钟 · " +
                    "${formatWorkoutTime(workout.startAt)}$suffix",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        val origin = buildList {
            if (snapshot.devices.isNotEmpty()) add("设备：${snapshot.devices.joinToString("、")}")
            if (snapshot.sources.isNotEmpty()) add("数据来自：${snapshot.sources.joinToString("、")}")
        }.joinToString("；")
        if (origin.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = origin,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuietNoteWithAction(
    text: String,
    actionText: String,
    onAction: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = CircleShape,
                ),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onAction) {
            Text(actionText, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun LifeAnalysisCard(
    state: LifeUiState,
    onAnalyze: () -> Unit,
) {
    val assistantName = LocalAssistantName.current
    MemiCard {
        SectionTitle(
            text = "${assistantName}怎么看",
            subtitle = "把今天的数字串成一句人话，不是报表",
        )
        Spacer(Modifier.height(8.dp))
        when {
            state.analysisLoading -> LoadingRow("${assistantName}正在想…")
            state.analysisText != null -> {
                Text(
                    text = state.analysisText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onAnalyze) {
                    Text("再说一句", style = MaterialTheme.typography.labelMedium)
                }
            }

            else -> {
                Text(
                    text = "${assistantName}已经看到了上面的数字，要不要听听${assistantName}怎么想？",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(2.dp))
                TextButton(onClick = onAnalyze) {
                    Text("让${assistantName}说说看", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ReviewCard(
    state: LifeUiState,
    onSelectReview: (Boolean) -> Unit,
) {
    MemiCard {
        SectionTitle(
            text = if (state.monthlyReview) "这个月" else "这一周",
            subtitle = "一起回看，不急着给它下结论",
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !state.monthlyReview,
                onClick = { onSelectReview(false) },
                label = { Text("这周") },
            )
            FilterChip(
                selected = state.monthlyReview,
                onClick = { onSelectReview(true) },
                label = { Text("这个月") },
            )
        }
        Spacer(Modifier.height(8.dp))
        val reviewText = state.periodicReviewText
        when {
            state.initializing -> LoadingRow("正在把这几天收成一封信…")
            !state.toggles.weeklyReview -> QuietNote("还没开始一起回看。")
            reviewText != null -> Text(
                text = reviewText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            state.periodicReviewLoading -> LoadingRow("正在把这几天收成一封信…")
            else -> QuietNote(
                if (state.monthlyReview) {
                    "这个月的信还没写，每月 1 日晚上会写。"
                } else {
                    "这周的信还没写，周日晚上会写。"
                },
            )
        }
    }
}

@Composable
private fun EmptyHintCard(title: String, body: String, onDismiss: () -> Unit) {
    MemiCard {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = Icons.Rounded.Spa,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "关闭提示",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun QuietNote(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    shape = CircleShape,
                ),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadingRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PrivacyFooter() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = Icons.Rounded.Lock,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "通知只留 7 天、只数消息通知，验证码不记内容；手机使用只留汇总，不存原始记录；" +
                "运动健康只读汇总；都不进备份。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatHealthDistance(meters: Double): String =
    if (meters >= 1000.0) {
        String.format(Locale.CHINA, "%.2f 公里", meters / 1000.0)
    } else {
        "${meters.roundToInt()} 米"
    }

private fun formatHealthMinutes(minutes: Int): String {
    if (minutes < 60) return "$minutes 分钟"
    val hours = minutes / 60
    val rest = minutes % 60
    return if (rest == 0) "$hours 小时" else "$hours 小时 $rest 分钟"
}

private val WORKOUT_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm", Locale.CHINA)
private val WORKOUT_DATE_FORMAT = DateTimeFormatter.ofPattern("M月d日 HH:mm", Locale.CHINA)

private fun formatWorkoutTime(millis: Long): String = runCatching {
    val zone = ZoneId.systemDefault()
    val time = Instant.ofEpochMilli(millis).atZone(zone)
    val today = LocalDate.now(zone)
    when (time.toLocalDate()) {
        today -> "今天 ${time.format(WORKOUT_TIME_FORMAT)}"
        today.minusDays(1) -> "昨天 ${time.format(WORKOUT_TIME_FORMAT)}"
        else -> time.format(WORKOUT_DATE_FORMAT)
    }
}.getOrDefault("")
