package com.memi.android

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.memi.feature.chat.ChatRoute
import com.memi.feature.debug.DebugRoute
import com.memi.feature.life.LifeRoute
import com.memi.feature.memory.MemoryRoute
import com.memi.feature.onboarding.OnboardingRoute
import com.memi.feature.persona.PersonaRoute
import com.memi.feature.settings.SettingsRoute
import com.memi.domain.diagnostics.Diagnostics
import com.memi.ui.components.MemiAvatar
import com.memi.ui.components.TagPill
import com.memi.ui.motion.MemiMotion
import com.memi.ui.navigation.AppNavigationBus
import com.memi.ui.theme.LocalAssistantName
import com.memi.ui.theme.MemiDimens
import com.memi.ui.theme.MemiTint
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

private data class DrawerDestination(
    val route: String,
    val label: String,
    val hint: String,
    val icon: ImageVector,
)

private fun destinationsFor(assistantName: String) = listOf(
    DrawerDestination("chat", "对话", "继续和${assistantName}说说话", Icons.Rounded.ChatBubble),
    DrawerDestination("memory", "记忆", "${assistantName}懂的你，和一起走过的日子", Icons.Rounded.AutoAwesome),
    DrawerDestination("life", "生活", "${assistantName}替你留意的日常", Icons.Rounded.Insights),
    DrawerDestination("persona", "人格", "${assistantName}慢慢长成的样子", Icons.Rounded.Pets),
    DrawerDestination("settings", "设置", "模型接入与本地数据", Icons.Rounded.Tune),
)

@Composable
fun MemiRoot(shellViewModel: MemiShellViewModel = koinViewModel()) {
    val shell by shellViewModel.uiState.collectAsStateWithLifecycle()
    val navigationRequest by AppNavigationBus.request.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: "chat"
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    LaunchedEffect(currentRoute) {
        Diagnostics.info("nav.screen", mapOf("screen" to currentRoute))
    }

    fun navigateTo(route: String) {
        // 这里必须现查当前路由，不能读闭包里的 currentRoute：
        // 侧栏的 onNavigate 会被 Compose 当成稳定引用记住，
        // 闭包里捕获的 currentRoute 会停留在第一次组合时的 "chat"，
        // 于是点「对话」永远被判成"已经在这一页"而直接 return。
        val from = navController.currentDestination?.route
        if (route == from) return
        if (route == "chat") {
            // 回主界面必须用弹栈：navigate("chat") + popUpTo("chat") + launchSingleTop
            // 会被 NavController 判成"已经在这个页面"，整个事务直接跳过。
            if (!navController.popBackStack("chat", inclusive = false)) {
                navController.navigate("chat") { launchSingleTop = true }
            }
            return
        }
        navController.navigate(route) {
            // 侧边栏是一级入口：始终挂在对话之上，返回时回到对话。
            popUpTo("chat") { inclusive = false }
            launchSingleTop = true
        }
    }

    // 桌面小组件等外部入口的跳转请求：等引导完成后再消费，避免请求丢失。
    LaunchedEffect(navigationRequest?.id, shell.onboardingCompleted) {
        val request = navigationRequest ?: return@LaunchedEffect
        if (!shell.onboardingCompleted) return@LaunchedEffect
        navigateTo(request.page.route)
        AppNavigationBus.consume(request.id)
    }

    // 抽屉打开时，返回键先关抽屉，而不是退出页面。
    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    // 首次启动先走三步引导：宠物设定 → 功能介绍 → 权限。
    // 完成或跳过后 SettingsRepository 落盘，这里随 Shell 状态自动切到主界面。
    if (!shell.onboardingCompleted) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime)),
        ) {
            OnboardingRoute()
        }
        return
    }

    /*
     * 顶部那层暖色渐隐只在对话页出现。原来是在两种背景之间直接切换 modifier，
     * 切页的瞬间整块底色"啪"地变掉，比页面内容本身还抢眼。
     * 现在渐隐单独一层，靠 alpha 淡入淡出；alpha 在 graphicsLayer 里读，
     * 每帧只重绘这一层，不重组。
     */
    val glowAlpha by animateFloatAsState(
        targetValue = if (currentRoute == "chat") 1f else 0f,
        animationSpec = tween(MemiMotion.PageEnterMillis, easing = MemiMotion.StandardEasing),
        label = "chatGlow",
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to MaterialTheme.colorScheme.primary.copy(alpha = 0.07f),
                        0.22f to MaterialTheme.colorScheme.background,
                        1f to MaterialTheme.colorScheme.background,
                    ),
                )
                .graphicsLayer { alpha = glowAlpha },
        )

        // 宽屏用常驻导航栏：侧边栏不再是"藏起来的一层"，任何页面都能一眼切走，
        // 也就不需要"先返回对话页再打开抽屉"这条绕路。
        val wide = maxWidth >= MemiDimens.NavigationRailThreshold

        if (wide) {
            Row(modifier = Modifier.fillMaxSize()) {
                MemiNavRail(
                    state = shell,
                    currentRoute = currentRoute,
                    onNavigate = ::navigateTo,
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime)),
                ) {
                    MemiNavHost(
                        navController = navController,
                        assistantName = shell.name,
                        onOpenDrawer = null,
                        railVisible = true,
                        onNavigate = ::navigateTo,
                    )
                }
            }
        } else {
            ModalNavigationDrawer(
                drawerState = drawerState,
                // 侧栏是全局的一层，不该只在对话页能划出来。
                // 四个页面都是纯纵向滚动，右滑手势不会和内容抢方向；
                // 遮罩上的点击关闭由 ModalNavigationDrawer 自己处理，跟着这个开关一起放开。
                gesturesEnabled = true,
                drawerContent = {
                    MemiDrawer(
                        state = shell,
                        currentRoute = currentRoute,
                        onNavigate = { route ->
                            scope.launch { drawerState.close() }
                            navigateTo(route)
                        },
                    )
                },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime)),
                ) {
                    MemiNavHost(
                        navController = navController,
                        assistantName = shell.name,
                        onOpenDrawer = { scope.launch { drawerState.open() } },
                        railVisible = false,
                        onNavigate = ::navigateTo,
                    )
                }
            }
        }
    }
}

@Composable
private fun MemiNavHost(
    navController: NavHostController,
    assistantName: String,
    onOpenDrawer: (() -> Unit)?,
    railVisible: Boolean,
    onNavigate: (String) -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        CompositionLocalProvider(LocalAssistantName provides assistantName) {
        NavHost(
            navController = navController,
            startDestination = "chat",
            modifier = Modifier
                .widthIn(max = MemiDimens.ContentMaxWidth)
                .fillMaxSize(),
            /*
             * 导航库默认是 700ms 的双向淡入淡出：旧页还没淡完、新页已经开始淡入，
             * 两屏长时间叠在一起，又没有任何方向暗示，观感就是"糊了一下再出现"。
             *
             * 四个页面是平级入口，所以用 M3 的 fade-through：
             * 旧页 130ms 快速退场，新页 260ms 淡入并轻轻抬起 1/120 屏高。
             * 退场比进场快一倍——离场拖尾巴是"生硬"的主要来源。
             */
            enterTransition = {
                fadeIn(tween(MemiMotion.PageEnterMillis, easing = MemiMotion.StandardEasing)) +
                    slideInVertically(
                        animationSpec = tween(
                            MemiMotion.PageEnterMillis,
                            easing = MemiMotion.StandardEasing,
                        ),
                        initialOffsetY = { it / 120 },
                    )
            },
            exitTransition = {
                fadeOut(tween(MemiMotion.PageExitMillis, easing = MemiMotion.ExitEasing))
            },
            popEnterTransition = {
                fadeIn(tween(MemiMotion.PageEnterMillis, easing = MemiMotion.StandardEasing)) +
                    slideInVertically(
                        animationSpec = tween(
                            MemiMotion.PageEnterMillis,
                            easing = MemiMotion.StandardEasing,
                        ),
                        initialOffsetY = { -it / 120 },
                    )
            },
            popExitTransition = {
                fadeOut(tween(MemiMotion.PageExitMillis, easing = MemiMotion.ExitEasing)) +
                    slideOutVertically(
                        animationSpec = tween(
                            MemiMotion.PageExitMillis,
                            easing = MemiMotion.ExitEasing,
                        ),
                        targetOffsetY = { it / 120 },
                    )
            },
        ) {
            composable("chat") {
                ChatRoute(
                    onOpenDrawer = onOpenDrawer,
                    railVisible = railVisible,
                    onOpenSettings = { onNavigate("settings") },
                )
            }
            composable("memory") {
                MemoryRoute(onOpenDrawer = onOpenDrawer)
            }
            composable("life") {
                LifeRoute(
                    onOpenDrawer = onOpenDrawer,
                    onOpenSettings = { onNavigate("settings") },
                )
            }
            composable("persona") {
                PersonaRoute(onOpenDrawer = onOpenDrawer)
            }
            composable("settings") {
                SettingsRoute(
                    onOpenDrawer = onOpenDrawer,
                    onOpenDebug = {
                        // 不挂到一级入口：诊断页是设置里的隐藏页，返回时回设置。
                        navController.navigate("debug") { launchSingleTop = true }
                    },
                )
            }
            composable("debug") {
                DebugRoute(onBack = { navController.popBackStack() })
            }
        }
        }
    }
}

/**
 * 宽屏常驻导航。
 *
 * 和页面共用同一层底色（容器透明，让根部的暖色渐隐透下来），
 * 只用右侧一根发丝线和内容分开——否则宽屏上会出现"深色一条 + 浅色一片"的拼贴感。
 * 她的头像只留在这里：全页唯一一个，对话页头部不再重复画一颗。
 */
@Composable
private fun MemiNavRail(
    state: MemiShellUiState,
    currentRoute: String,
    onNavigate: (String) -> Unit,
) {
    Row(modifier = Modifier.fillMaxHeight()) {
        NavigationRail(
            containerColor = Color.Transparent,
            modifier = Modifier
                .width(MemiDimens.NavigationRailWidth)
                .fillMaxHeight(),
            header = {
                Column(
                    modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MemiAvatar(
                        size = 46.dp,
                        mood = state.mood,
                        avatarId = state.avatarId,
                        customAvatarPath = state.avatarImagePath,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (state.daysTogether > 0) "第 ${state.daysTogether} 天" else "刚刚认识",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        ) {
            Spacer(Modifier.weight(1f))
            destinationsFor(state.name).forEach { destination ->
                NavigationRailItem(
                    selected = currentRoute == destination.route,
                    onClick = { onNavigate(destination.route) },
                    icon = {
                        Icon(
                            imageVector = destination.icon,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    label = {
                        Text(
                            text = destination.label,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                    alwaysShowLabel = true,
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            }
            Spacer(Modifier.weight(1.4f))
        }

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(1.dp)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = MemiTint.Outline)),
        )
    }
}

@Composable
private fun MemiDrawer(
    state: MemiShellUiState,
    currentRoute: String,
    onNavigate: (String) -> Unit,
) {
    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        // 自己处理状态栏：默认的 windowInsets 会把整个内容推到状态栏下面，
        // 抽屉顶部会留出一条白色空带，把渐变切断。
        windowInsets = WindowInsets(0, 0, 0, 0),
        modifier = Modifier
            .widthIn(max = 320.dp)
            .fillMaxHeight(),
    ) {
        Column(Modifier.fillMaxHeight()) {
            // 顶部不是"菜单标题"，而是她此刻的样子。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            1f to MaterialTheme.colorScheme.surface,
                        ),
                    )
                    .statusBarsPadding()
                    .padding(horizontal = MemiDimens.ScreenGutter, vertical = 20.dp),
            ) {
                MemiAvatar(
                    size = 64.dp,
                    mood = state.mood,
                    avatarId = state.avatarId,
                    customAvatarPath = state.avatarImagePath,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = state.name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = if (state.daysTogether > 0) {
                        "相伴第 ${state.daysTogether} 天"
                    } else {
                        "刚刚认识"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TagPill(text = state.stage.label)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "亲密度 ${state.intimacy}/100",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Spacer(Modifier.height(10.dp))

            destinationsFor(state.name).forEach { destination ->
                NavigationDrawerItem(
                    label = {
                        Column {
                            Text(
                                text = destination.label,
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = destination.hint,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    icon = {
                        Icon(
                            imageVector = destination.icon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    selected = currentRoute == destination.route,
                    onClick = { onNavigate(destination.route) },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                    colors = NavigationDrawerItemDefaults.colors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurface,
                    ),
                )
            }

            Spacer(Modifier.weight(1f))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Text(
                text = "所有记忆都留在这台设备上",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(horizontal = MemiDimens.ScreenGutter, vertical = 16.dp),
            )
        }
    }
}
