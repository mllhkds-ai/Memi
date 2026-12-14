package com.memi.feature.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.memi.domain.skill.SkillCategory
import com.memi.domain.skill.SkillManifest
import com.memi.domain.skill.SkillRisk
import com.memi.ui.components.MemiCard
import com.memi.ui.components.SectionTitle
import com.memi.ui.components.SoftDivider
import com.memi.ui.components.TagPill
import com.memi.ui.theme.MemiTint

@Composable
internal fun OnboardingFeatureStep(skills: List<SkillManifest>, assistantName: String) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OnboardingStepHeading(
            eyebrow = "第二步 · ${assistantName}能做什么",
            title = "不只是聊天",
            subtitle = "这些技能会在合适的时候自己出现，不用记口令；也能在设置里随时关掉。",
        )

        if (skills.isEmpty()) {
            MemiCard {
                Text(
                    text = "技能列表暂时不可用，进入后在设置里还能看到。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            skills.forEach { skill ->
                SkillCard(skill)
            }
        }

        CoreAbilitiesCard(assistantName = assistantName)

        Text(
            text = "技能随时可以在「设置 · 技能」里开关。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
        )
    }
}

@Composable
private fun SkillCard(skill: SkillManifest) {
    val accent = categoryColor(skill.category)
    MemiCard {
        Row(verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(accent.copy(alpha = 0.14f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = categoryIcon(skill.category),
                    contentDescription = null,
                    modifier = Modifier.size(21.dp),
                    tint = accent,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = skill.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(8.dp))
                    RiskTag(skill.risk)
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = skill.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (skill.triggers.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = "可以这样说：${skill.triggers.take(3).joinToString("、")}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (skill.permissions.isNotEmpty()) {
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "需要 ${skill.permissions.joinToString("、") { permissionLabel(it) }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RiskTag(risk: SkillRisk) {
    val (label, container, content) = when (risk) {
        SkillRisk.LOW -> Triple(
            "日常技能",
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = MemiTint.Chip),
            MaterialTheme.colorScheme.onSecondaryContainer,
        )

        SkillRisk.MEDIUM -> Triple(
            "写入前确认",
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = MemiTint.Chip),
            MaterialTheme.colorScheme.onTertiaryContainer,
        )

        SkillRisk.HIGH -> Triple(
            "需要确认",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
    }
    TagPill(text = label, containerColor = container, contentColor = content)
}

@Composable
private fun CoreAbilitiesCard(assistantName: String) {
    MemiCard(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.045f)) {
        SectionTitle(
            text = "${assistantName}的底子",
            subtitle = "这些不是开关，是${assistantName}一直会做的事。",
        )
        Spacer(Modifier.height(6.dp))
        AbilityRow(
            icon = Icons.Rounded.AutoAwesome,
            title = "记住你随口提的小事",
            subtitle = "偏好、惯例和约定会慢慢沉淀，不只是一次性聊天。",
        )
        SoftDivider(Modifier.padding(vertical = 4.dp))
        AbilityRow(
            icon = Icons.Rounded.Pets,
            title = "有自己的样子",
            subtitle = "人格是慢变量，每次变化都会留下版本，不会突然变成另一个人。",
        )
        SoftDivider(Modifier.padding(vertical = 4.dp))
        AbilityRow(
            icon = Icons.Rounded.NotificationsActive,
            title = "在合适的时候找你",
            subtitle = "日程临近或约定到期，${assistantName}会轻轻提醒一句。",
        )
        SoftDivider(Modifier.padding(vertical = 4.dp))
        AbilityRow(
            icon = Icons.Rounded.Mic,
            title = "按住说话就能发",
            subtitle = "转写完成后直接进入对话，不用再点一次发送。",
        )
    }
}

@Composable
private fun AbilityRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(17.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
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
}

@Composable
private fun categoryColor(category: SkillCategory): Color = when (category) {
    SkillCategory.DAILY -> MaterialTheme.colorScheme.tertiary
    SkillCategory.CALENDAR -> MaterialTheme.colorScheme.secondary
    SkillCategory.MEMORY -> MaterialTheme.colorScheme.primary
    SkillCategory.HEALTH -> MaterialTheme.colorScheme.error
    SkillCategory.DEVICE -> MaterialTheme.colorScheme.onSurfaceVariant
    SkillCategory.CONTENT -> MaterialTheme.colorScheme.tertiary
}

private fun categoryIcon(category: SkillCategory): ImageVector = when (category) {
    SkillCategory.DAILY -> Icons.Rounded.Today
    SkillCategory.CALENDAR -> Icons.Rounded.CalendarMonth
    SkillCategory.MEMORY -> Icons.Rounded.AutoAwesome
    SkillCategory.HEALTH -> Icons.Rounded.Favorite
    SkillCategory.DEVICE -> Icons.Rounded.Smartphone
    SkillCategory.CONTENT -> Icons.AutoMirrored.Rounded.Article
}

private fun permissionLabel(permission: String): String = when (permission) {
    "READ_CALENDAR" -> "读取日历"
    "WRITE_CALENDAR" -> "写入日历"
    "POST_NOTIFICATIONS" -> "通知"
    "RECORD_AUDIO" -> "麦克风"
    else -> permission
}
