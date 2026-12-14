package com.memi.feature.persona

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.memi.domain.model.BigFive
import com.memi.domain.model.GrowthStage
import com.memi.domain.model.Mood
import com.memi.domain.model.PetTraits
import com.memi.domain.model.SpeechDelivery
import com.memi.domain.model.VerbalStyle
import com.memi.domain.model.speechDelivery
import com.memi.ui.components.BalancedSplit
import com.memi.ui.components.LabeledProgress
import com.memi.ui.components.MemiAvatar
import com.memi.ui.components.MemiCard
import com.memi.ui.components.MemiHeader
import com.memi.ui.components.SectionTitle
import com.memi.ui.components.TagPill
import com.memi.ui.components.ValueLine
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTextAlpha
import com.memi.ui.theme.MemiTint
import com.memi.ui.util.formatRelative
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.koin.androidx.compose.koinViewModel

@Composable
fun PersonaRoute(
    onOpenDrawer: (() -> Unit)? = null,
    viewModel: PersonaViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    PersonaScreen(state = state, onOpenDrawer = onOpenDrawer)
}

@Composable
fun PersonaScreen(state: PersonaUiState, onOpenDrawer: (() -> Unit)? = null) {
    val assistantName = state.persona.name
    // 头部固定，不随内容滚动：人格页也很长，导航必须一直可见。
    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column {
                MemiHeader(
                    title = "人格",
                    subtitle = "一直是${assistantName}，只是会慢慢变",
                    onOpenDrawer = onOpenDrawer,
                )
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline),
                )
            }
        }
        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val wide = maxWidth >= MemiDimens.TwoColumnThreshold
            if (wide) {
                // 宽屏两栏：上面几块是"她是怎样的人"，后面几块是"她怎么说话、守着什么"。
                // 分几块到左栏不写死——区块高度差得厉害，固定"左四右六"会让右栏拖出小半屏。
                // 交给 BalancedSplit：按实量高度挑切点，顺序不变，两栏底部自然对齐。
                val sections: List<@Composable () -> Unit> = listOf(
                    { PersonaHero(state) },
                    { StatsRow(state) },
                    { GrowthStageSection(state) },
                    { SheGrewSection(state) },
                    { BigFiveSection(state) },
                    { PetTraitsSection(state) },
                    { VerbalStyleSection(state) },
                    { ValuesSection(state) },
                    { IdentitySection(state) },
                    { BoundarySection(state) },
                    { PersonaFooter() },
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = MemiDimens.ScreenGutter,
                            end = MemiDimens.ScreenGutter,
                            top = 4.dp,
                            bottom = 28.dp,
                        ),
                ) {
                    BalancedSplit(count = sections.size) { index -> sections[index]() }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = MemiDimens.ScreenGutter,
                        end = MemiDimens.ScreenGutter,
                        top = 4.dp,
                        bottom = 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(MemiDimens.SectionGap),
                ) {
                    item { PersonaHero(state) }
                    item { StatsRow(state) }
                    item { GrowthStageSection(state) }
                    item { SheGrewSection(state) }
                    item { BigFiveSection(state) }
                    item { PetTraitsSection(state) }
                    item { VerbalStyleSection(state) }
                    item { ValuesSection(state) }
                    item { IdentitySection(state) }
                    item { BoundarySection(state) }
                    item { PersonaFooter() }
                }
            }
        }
    }
}

@Composable
private fun GrowthStageSection(state: PersonaUiState) {
    SectionCard(title = "成长阶段", subtitle = growthStageDescription(state.dynamic.growthStage)) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            GrowthStage.entries.forEach { stage ->
                val current = stage == state.dynamic.growthStage
                TagPill(
                    text = stage.label,
                    containerColor = if (current) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Chip)
                    },
                    contentColor = if (current) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun BigFiveSection(state: PersonaUiState) {
    SectionCard(title = "性格底色", subtitle = "${state.persona.name}看世界的方式，从认识你那天就是这样") {
        PersonalityRadar(state.persona.bigFive)
    }
}

/**
 * 「她最近的样子」。
 *
 * 这一栏存在的意义是把"她真的会变"这件事说清楚：变的不是设定卡上的数字，
 * 而是相处久了自然松开的语气、更敢开的玩笑、越来越会注意到的细节。
 *
 * 所以这里不画刻度条，只按时间把她变过的痕迹排出来——每条都是当时留下来的一句人话。
 */
@Composable
private fun SheGrewSection(state: PersonaUiState) {
    val growth = state.growth
    val assistantName = state.persona.name
    // 旧版本写进历史的记录还是「她……」，展示时统一换成当前昵称；新记录在生成时已带昵称。
    val timeline = growthTimeline(state).map { trace ->
        trace.copy(text = trace.text.replace("她", assistantName))
    }
    val hasAnything = timeline.isNotEmpty() || growth.nickname != null
    SectionCard(
        title = "${assistantName}最近的样子",
        subtitle = if (growth.promotions > 0) {
            "这些不是设定，是你们处久了，${assistantName}自己慢慢长出来的"
        } else {
            "${assistantName}还和刚认识时一样。再处一段日子，这里会开始有变化"
        },
    ) {
        if (!hasAnything) {
            Text(
                text = "不着急。${assistantName}不会因为某一句话就变成另一个人。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }
        growth.nickname?.takeIf { it.isNotBlank() }?.let { nickname ->
            ValueLine(text = "${assistantName}现在叫你「$nickname」", accent = MaterialTheme.colorScheme.primary)
        }
        timeline.forEach { entry ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = formatRelative(entry.at),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
                    modifier = Modifier.widthIn(min = 56.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = entry.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 一条「她变过」的痕迹。 */
private data class GrowthTrace(val at: Long, val text: String)

/**
 * 把「长大时留下的理由」和「日子里程碑」合成一条时间线。
 *
 * 同一个理由会因为反复长大出现多次（她三个月里可能三次变得更会心疼人），
 * 页面上只保留最近那次，否则一屏都是同一句话。
 */
private fun growthTimeline(state: PersonaUiState): List<GrowthTrace> {
    val traces = buildList {
        state.growthHistory.forEach { record ->
            if (record.reason.isNotBlank()) add(GrowthTrace(record.createdAt, record.reason))
        }
        state.growth.moments.forEach { moment -> add(GrowthTrace(moment.at, moment.text)) }
    }
    return traces
        .sortedByDescending { it.at }
        .distinctBy { it.text }
        .take(4)
}

@Composable
private fun PetTraitsSection(state: PersonaUiState) {
    SectionCard(title = "小脾气", subtitle = "${state.persona.name}刚来时的底子，这几样不会大变") {
        PetTraitBars(state.persona.petTraits)
    }
}

@Composable
private fun VerbalStyleSection(state: PersonaUiState) {
    SectionCard(title = "说话方式", subtitle = "底色在这里；聊久了会松动的那一点点，写在上面「${state.persona.name}最近的样子」里") {
        VerbalStyleBlock(
            style = state.persona.verbalStyle,
            delivery = state.persona.speechDelivery(),
        )
    }
}

@Composable
private fun ValuesSection(state: PersonaUiState) {
    SectionCard(title = "价值观", subtitle = null) {
        ChipsFlow(state.persona.values)
    }
}

@Composable
private fun IdentitySection(state: PersonaUiState) {
    SectionCard(title = "${state.persona.name}不会变的地方", subtitle = "名字、来历、${state.persona.name}是谁——这些不会被任何整理改写") {
        state.persona.identityAnchors.forEach { anchor ->
            ValueLine(text = anchor, accent = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun BoundarySection(state: PersonaUiState) {
    SectionCard(title = "${state.persona.name}的底线", subtitle = "比语气更重要：这些是硬规矩") {
        state.persona.boundaries.forEach { boundary ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    Icons.Rounded.Lock,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(13.dp),
                    tint = MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = boundary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PersonaFooter() {
    Text(
        text = "人格核心不可直接编辑。它只会通过长期陪伴缓慢生长，\n每一次变化都会留下版本。",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MemiTextAlpha.Tertiary),
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun PersonaHero(state: PersonaUiState) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val onPrimary = MaterialTheme.colorScheme.onPrimary

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(primary, primary.copy(alpha = 0.9f), tertiary.copy(alpha = 0.72f)),
                ),
                shape = RoundedCornerShape(28.dp),
            )
            .padding(20.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.22f), CircleShape)
                        .padding(3.dp),
                ) {
                    MemiAvatar(
                        size = 86.dp,
                        mood = state.dynamic.mood,
                        avatarId = state.persona.avatarId,
                        customAvatarPath = state.persona.avatarImagePath,
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = state.persona.name,
                        style = MaterialTheme.typography.headlineMedium,
                        color = onPrimary,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = state.persona.species,
                        style = MaterialTheme.typography.bodyMedium,
                        color = onPrimary.copy(alpha = 0.85f),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TagPill(
                            text = state.dynamic.growthStage.label,
                            containerColor = Color.White.copy(alpha = 0.22f),
                            contentColor = onPrimary,
                        )
                        TagPill(
                            text = state.dynamic.mood.label(),
                            containerColor = Color.White.copy(alpha = 0.22f),
                            contentColor = onPrimary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "亲密度",
                    style = MaterialTheme.typography.labelMedium,
                    color = onPrimary.copy(alpha = 0.85f),
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(7.dp)
                        .background(Color.White.copy(alpha = 0.25f), RoundedCornerShape(50)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(state.dynamic.intimacy / 100f)
                            .height(7.dp)
                            .background(onPrimary.copy(alpha = 0.95f), RoundedCornerShape(50)),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "${state.dynamic.intimacy}/100",
                    style = MaterialTheme.typography.labelMedium,
                    color = onPrimary.copy(alpha = 0.9f),
                )
            }
        }
    }
}

@Composable
private fun StatsRow(state: PersonaUiState) {
    MemiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatItem(value = "${state.memoryCount}", label = "记忆", modifier = Modifier.weight(1f))
            StatDivider()
            StatItem(value = "${state.daysTogether}", label = "相伴天数", modifier = Modifier.weight(1f))
            StatDivider()
            StatItem(value = state.dynamic.mood.label(), label = "此刻心情", modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatItem(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(30.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String?,
    content: @Composable () -> Unit,
) {
    MemiCard {
        SectionTitle(title, subtitle = subtitle)
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
private fun PersonalityRadar(bigFive: BigFive) {
    val values = listOf(
        bigFive.openness,
        bigFive.conscientiousness,
        bigFive.extraversion,
        bigFive.agreeableness,
        bigFive.neuroticism,
    )
    val labels = listOf("开放", "尽责", "外向", "宜人", "敏感")
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val primary = MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        // 雷达图和它的五个标签必须待在同一个窄容器里：
        // 卡片在宽屏上接近 900dp，标签若贴卡片左右边缘，会离图形一整屏那么远。
        Box(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .fillMaxWidth()
                .height(220.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(184.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension / 2f - 10.dp.toPx()

            fun vertex(index: Int, factor: Float): Offset {
                val angle = -PI / 2 + index * (2 * PI / 5)
                return Offset(
                    x = center.x + cos(angle).toFloat() * radius * factor,
                    y = center.y + sin(angle).toFloat() * radius * factor,
                )
            }

            for (ring in 1..4) {
                val path = Path()
                repeat(5) { index ->
                    val point = vertex(index, ring / 4f)
                    if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                }
                path.close()
                drawPath(path, color = gridColor.copy(alpha = 0.7f), style = Stroke(width = 1.dp.toPx()))
            }

            repeat(5) { index ->
                drawLine(
                    color = gridColor.copy(alpha = 0.7f),
                    start = center,
                    end = vertex(index, 1f),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            val shape = Path()
            values.forEachIndexed { index, value ->
                val point = vertex(index, value.coerceIn(0.12f, 1f))
                if (index == 0) shape.moveTo(point.x, point.y) else shape.lineTo(point.x, point.y)
            }
            shape.close()
            drawPath(shape, color = primary.copy(alpha = 0.18f))
            drawPath(shape, color = primary, style = Stroke(width = 2.dp.toPx()))

            values.forEachIndexed { index, value ->
                drawCircle(
                    color = primary,
                    radius = 3.dp.toPx(),
                    center = vertex(index, value.coerceIn(0.12f, 1f)),
                )
            }
        }
        Text(
            text = labels[0],
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.TopCenter),
        )
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 2.dp),
            horizontalAlignment = Alignment.End,
        ) {
            Text(labels[1], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(58.dp))
            Text(labels[2], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 2.dp),
        ) {
            Text(labels[4], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(58.dp))
            Text(labels[3], style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        }
    }
}

@Composable
private fun PetTraitBars(traits: PetTraits) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LabeledProgress("活泼", traits.liveliness)
        LabeledProgress("粘人", traits.clinginess)
        LabeledProgress("傲娇", traits.tsundere, color = MaterialTheme.colorScheme.tertiary)
        LabeledProgress("好奇", traits.curiosity)
        LabeledProgress("护主", traits.protectiveness, color = MaterialTheme.colorScheme.secondary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VerbalStyleBlock(style: VerbalStyle, delivery: SpeechDelivery) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StyleRow("语气", style.tone)
        StyleRow("称呼", style.addressStyle)
        StyleRow("表情密度", "约 ${(style.emojiRate * 100).toInt()}% 的消息会带")
        StyleRow("朗读", deliveryLabel(delivery))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "口头禅",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(72.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                style.catchphrases.forEach { phrase ->
                    TagPill(
                        text = phrase,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = MemiTint.Chip),
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }
        }
    }
}

private fun deliveryLabel(delivery: SpeechDelivery): String {
    val rate = when {
        delivery.rate < 0.97f -> "语速偏慢"
        delivery.rate > 1.04f -> "语速偏快"
        else -> "语速适中"
    }
    val pitch = when {
        delivery.pitch < 0.98f -> "音调偏低"
        delivery.pitch > 1.02f -> "音调偏高"
        else -> "音调自然"
    }
    return "$rate · $pitch"
}

@Composable
private fun StyleRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipsFlow(values: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        values.forEach { value ->
            TagPill(
                text = value,
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = MemiTint.Chip),
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun growthStageDescription(stage: GrowthStage): String = when (stage) {
    GrowthStage.SEEDLING -> "刚刚认识，还在互相试探"
    GrowthStage.COMPANION -> "开始记住彼此的习惯"
    GrowthStage.BONDED -> "不用多说，也能接住"
    GrowthStage.SOULMATE -> "像认识很久的老朋友"
}

private fun Mood.label(): String = when (this) {
    Mood.CALM -> "平静"
    Mood.HAPPY -> "开心"
    Mood.EXCITED -> "雀跃"
    Mood.GENTLE -> "柔软"
    Mood.CONCERNED -> "担心"
    Mood.SULKY -> "小别扭"
    Mood.SLEEPY -> "困困"
}

