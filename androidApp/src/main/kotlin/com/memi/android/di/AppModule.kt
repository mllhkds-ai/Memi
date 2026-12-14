package com.memi.android.di

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.StatFs
import com.memi.android.MemiShellViewModel
import com.memi.android.capability.AndroidCapabilityGateway
import com.memi.android.health.AndroidHealthDataSource
import com.memi.android.insight.AndroidUsageStatsSource
import com.memi.android.notify.AndroidDigestScheduler
import com.memi.android.notify.AndroidNotificationDigestSource
import com.memi.android.notify.NotificationStore
import com.memi.android.review.AndroidReviewScheduler
import com.memi.android.tool.AndroidToolExecutor
import com.memi.agent.core.DefaultAgentFacade
import com.memi.agent.card.ActionCardService
import com.memi.agent.embedding.HashingEmbeddingModel
import com.memi.agent.generation.PromptBuilder
import com.memi.agent.generation.PromptCacheMeter
import com.memi.agent.goal.GoalDueParser
import com.memi.agent.goal.GoalMiner
import com.memi.agent.goal.GoalSanitizer
import com.memi.agent.intention.IntentionMiner
import com.memi.agent.insight.LifeAnalysisService
import com.memi.agent.proactive.ProactiveEngine
import com.memi.agent.recollection.RecollectionWriter
import com.memi.agent.review.PeriodicReviewService
import com.memi.agent.routing.SemanticRouter
import com.memi.agent.memory.MemoryCandidateExtractor
import com.memi.agent.memory.MemoryDecay
import com.memi.agent.memory.MemoryGateway
import com.memi.agent.memory.MemoryMaintenance
import com.memi.agent.memory.MemoryWriter
import com.memi.agent.memory.SessionConsolidator
import com.memi.agent.core.RelationshipDynamics
import com.memi.agent.persona.PersonaGrowthEngine
import com.memi.agent.perception.PerceptionEngine
import com.memi.agent.perception.RuleBasedPerceptionEngine
import com.memi.agent.skill.BuiltInSkills
import com.memi.agent.skill.DailyReviewService
import com.memi.agent.skill.SkillRouter
import com.memi.agent.planning.PolicyPlanner
import com.memi.agent.validation.PersonaValidator
import com.memi.android.voice.AndroidAudioPlayer
import com.memi.android.voice.AndroidAudioRecorder
import com.memi.android.voice.FileTtsCache
import com.memi.android.telemetry.AndroidModelTelemetry
import com.memi.data.DefaultAgentAuditRepository
import com.memi.data.DefaultFeatureToggleRepository
import com.memi.data.DefaultLifeHintRepository
import com.memi.data.DefaultLocalDataEvents
import com.memi.data.DefaultReviewRepository
import com.memi.data.DefaultSettingsRepository
import com.memi.data.DefaultSkillSettingsRepository
import com.memi.data.backup.AndroidUserDataBackupGateway
import com.memi.data.diagnostics.FileLlmTraceStore
import com.memi.data.SqlGoalRepository
import com.memi.data.SqlIntentionRepository
import com.memi.data.SqlProactiveRepository
import com.memi.data.SqlRecollectionRepository
import com.memi.data.MemoryVectorInitializer
import com.memi.data.SqlConversationRepository
import com.memi.data.SqlMemoryRepository
import com.memi.data.SqlPersonaRepository
import com.memi.data.SqlTimerRepository
import com.memi.data.createMemiDatabase
import com.memi.data.vector.SqliteVecVectorIndex
import com.memi.domain.agent.AgentFacade
import com.memi.domain.backup.LocalDataEvents
import com.memi.domain.backup.UserDataBackupGateway
import com.memi.domain.capability.CapabilityGateway
import com.memi.domain.diagnostics.DebugEnvironment
import com.memi.domain.diagnostics.DiagnosticsStore
import com.memi.domain.diagnostics.LlmTraceStore
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.feature.LifeHintRepository
import com.memi.domain.health.HealthDataSource
import com.memi.domain.insight.LifeAnalysisSource
import com.memi.domain.insight.PeriodicReviewSource
import com.memi.domain.insight.UsageStatsSource
import com.memi.domain.memory.MemoryMaintenanceScheduler
import com.memi.domain.model.EmbeddingModel
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.TimeProvider
import com.memi.domain.notification.DigestScheduler
import com.memi.domain.notification.NotificationDigestSource
import com.memi.domain.review.ReviewGenerator
import com.memi.domain.review.ReviewRepository
import com.memi.domain.review.ReviewScheduler
import com.memi.domain.skill.SkillCategory
import com.memi.domain.speech.AudioPlayer
import com.memi.domain.speech.AudioRecorder
import com.memi.domain.speech.SpeechToText
import com.memi.domain.speech.TextToSpeech
import com.memi.domain.speech.TtsCache
import com.memi.domain.telemetry.LlmUsageSink
import com.memi.domain.repository.ConversationRepository
import com.memi.domain.repository.AgentAuditRepository
import com.memi.domain.repository.GoalRepository
import com.memi.domain.repository.IntentionRepository
import com.memi.domain.repository.MemoryRepository
import com.memi.domain.repository.ProactiveRepository
import com.memi.domain.repository.MemoryVectorIndex
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.RecollectionRepository
import com.memi.domain.repository.SettingsRepository
import com.memi.domain.repository.TimerRepository
import com.memi.domain.repository.SkillSettingsRepository
import com.memi.domain.tool.AssistantToolExecutor
import com.memi.feature.backup.AutoSnapshotStore
import com.memi.feature.backup.BackupDocumentStore
import com.memi.feature.backup.BackupViewModel
import com.memi.feature.chat.ChatViewModel
import com.memi.feature.debug.DebugViewModel
import com.memi.feature.life.LifeViewModel
import com.memi.feature.memory.MemoryViewModel
import com.memi.feature.onboarding.OnboardingViewModel
import com.memi.feature.persona.PersonaViewModel
import com.memi.feature.settings.SettingsViewModel
import com.memi.network.DeepSeekSpeechGateway
import com.memi.network.OpenAiCompatibleLanguageModel
import com.memi.network.createMemiHttpClient
import com.memi.platform.AndroidKeyValueStore
import com.memi.platform.AndroidSecureStorage
import com.memi.platform.KeyValueStore
import com.memi.platform.MutableTimeProvider
import com.memi.platform.SecureStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import java.io.File
import java.util.Locale
import java.util.TimeZone

fun appModule(
    context: Context,
    diagnosticsStore: DiagnosticsStore,
    appScope: CoroutineScope,
) = module {
    single<KeyValueStore> { AndroidKeyValueStore(context) }
    single<SecureStorage> { AndroidSecureStorage(context) }
    single<DiagnosticsStore> { diagnosticsStore }
    single<LlmTraceStore> { FileLlmTraceStore(File(context.filesDir, "debug")) }
    single { debugEnvironment(context) }

    // 本地数据整体替换的通知总线：设置页恢复完，Chat/Shell 需要重新对账。
    single<LocalDataEvents> { DefaultLocalDataEvents() }

    single<TimeProvider> { MutableTimeProvider() }
    single { createMemiDatabase(context) }
    single<ConversationRepository> { SqlConversationRepository(get(), Dispatchers.IO) }
    single<EmbeddingModel> { HashingEmbeddingModel() }
    single<MemoryVectorIndex> {
        SqliteVecVectorIndex(
            context = context,
            dimension = get<EmbeddingModel>().dimension,
            modelName = get<EmbeddingModel>().name,
        )
    }
    single<MemoryRepository> { SqlMemoryRepository(get(), Dispatchers.IO, get(), get()) }
    single { MemoryVectorInitializer(get(), get(), get()) }
    single<SkillSettingsRepository> {
        DefaultSkillSettingsRepository(
            keyValueStore = get(),
            allSkillIds = BuiltInSkills.all.map { it.id },
        )
    }
    single<AgentAuditRepository> { DefaultAgentAuditRepository(get()) }
    single<FeatureToggleRepository> { DefaultFeatureToggleRepository(get()) }
    single<LifeHintRepository> { DefaultLifeHintRepository(get()) }
    single<CapabilityGateway> { AndroidCapabilityGateway(context, get(), get()) }
    single<UsageStatsSource> { AndroidUsageStatsSource(context, get()) }
    single<HealthDataSource> { AndroidHealthDataSource(context, get()) }
    single<ReviewRepository> { DefaultReviewRepository(get()) }
    single {
        PeriodicReviewService(
            conversationRepository = get(),
            memoryRepository = get(),
            time = get(),
            languageModel = get(),
            usageStatsSource = get(),
            notificationDigestSource = get(),
            reviewRepository = get(),
            healthDataSource = get(),
            personaRepository = get(),
        )
    }
    single<PeriodicReviewSource> { get<PeriodicReviewService>() }
    single<ReviewGenerator> { get<PeriodicReviewService>() }
    single<ReviewScheduler> { AndroidReviewScheduler(context, get()) }
    single<LifeAnalysisSource> {
        LifeAnalysisService(
            languageModel = get(),
            personaRepository = get(),
        )
    }
    single { NotificationStore(context) }
    single<NotificationDigestSource> { AndroidNotificationDigestSource(get()) }
    single<DigestScheduler> { AndroidDigestScheduler(context, get()) }
    single<IntentionRepository> { SqlIntentionRepository(get(), Dispatchers.IO) }
    single<GoalRepository> { SqlGoalRepository(get(), Dispatchers.IO) }
    single<ProactiveRepository> { SqlProactiveRepository(get(), Dispatchers.IO) }
    single<RecollectionRepository> { SqlRecollectionRepository(get(), Dispatchers.IO) }
    single<PersonaRepository> { SqlPersonaRepository(get(), Dispatchers.IO) }
    single<TimerRepository> { SqlTimerRepository(get(), Dispatchers.IO) }
    single<SettingsRepository> { DefaultSettingsRepository(get(), get()) }

    single { BackupDocumentStore(context) }
    single { AutoSnapshotStore(context, get(), get()) }
    single<UserDataBackupGateway> {
        AndroidUserDataBackupGateway(
            filesDir = context.filesDir,
            appVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull().orEmpty(),
            allSkillIds = BuiltInSkills.all.map { it.id },
            conversationRepository = get(),
            personaRepository = get(),
            memoryRepository = get(),
            intentionRepository = get(),
            goalRepository = get(),
            recollectionRepository = get(),
            proactiveRepository = get(),
            settingsRepository = get(),
            skillSettingsRepository = get(),
            auditRepository = get(),
        )
    }

    single { createMemiHttpClient() }
    single { com.memi.feature.chat.ChatImageStore(context) }
    single { AndroidModelTelemetry() }
    single<LlmUsageSink> { get<AndroidModelTelemetry>() }
    single { PromptCacheMeter(onReport = get<AndroidModelTelemetry>()::onPromptCacheReport) }
    single {
        SemanticRouter(
            languageModel = get(),
            onDecision = get<AndroidModelTelemetry>()::onRouteDecision,
        )
    }
    single<LanguageModel>(qualifier = org.koin.core.qualifier.named("realLanguageModel")) {
        OpenAiCompatibleLanguageModel(get(), get(), get())
    }
    single<LanguageModel> {
        get<LanguageModel>(org.koin.core.qualifier.named("realLanguageModel"))
    }
    single { DeepSeekSpeechGateway(get(), get()) }
    single<SpeechToText> { get<DeepSeekSpeechGateway>() }
    single<TextToSpeech> { get<DeepSeekSpeechGateway>() }
    single<AudioRecorder> { AndroidAudioRecorder(context) }
    single<AudioPlayer> { AndroidAudioPlayer() }
    // 播报音频缓存放 cacheDir：被系统清掉只是退回重新请求，不影响正确性。
    single<TtsCache> { FileTtsCache(File(context.cacheDir, "tts")) }

    single<AssistantToolExecutor>(qualifier = org.koin.core.qualifier.named("realToolExecutor")) {
        AndroidToolExecutor(context, get(), get(), get(), get(), get())
    }
    single<AssistantToolExecutor> {
        get<AssistantToolExecutor>(org.koin.core.qualifier.named("realToolExecutor"))
    }
    single { SkillRouter(embeddingModel = get(), skills = BuiltInSkills.all) }
    single { DailyReviewService(get(), get(), get()) }
    single<PerceptionEngine> { RuleBasedPerceptionEngine() }
    single { MemoryGateway(get(), get(), get(), get()) }
    single { PolicyPlanner() }
    single { PromptBuilder() }
    single { PersonaValidator() }
    single { MemoryCandidateExtractor() }
    single { MemoryWriter(get(), get()) }
    single { MemoryDecay(get(), get()) }
    single { PersonaGrowthEngine(get()) }
    single { RelationshipDynamics(get()) }
    single { IntentionMiner(get(), get(), get()) }
    single { GoalDueParser(get()) }
    single { GoalMiner(get(), get(), get(), get()) }
    single { GoalSanitizer(get(), get(), get()) }
    single { ProactiveEngine(get(), get(), get(), goalRepository = get()) }
    single { RecollectionWriter(get(), get(), get(), get(), get(), personaRepository = get()) }
    single {
        SessionConsolidator(
            conversationRepository = get(),
            memoryRepository = get(),
            languageModel = get(),
            promptBuilder = get(),
            extractor = get(),
            memoryWriter = get(),
            time = get(),
            intentionMiner = get(),
            goalMiner = get(),
            personaRepository = get(),
            decay = get(),
        )
    }
    single {
        MemoryMaintenance(
            conversationRepository = get(),
            personaRepository = get(),
            memoryRepository = get(),
            consolidator = get(),
            recollectionWriter = get(),
            growthEngine = get(),
            time = get(),
        )
    }
    single<MemoryMaintenanceScheduler> {
        com.memi.android.memory.AndroidMemoryMaintenanceScheduler(appScope, get())
    }
    single<AgentFacade> {
        DefaultAgentFacade(
            conversationRepository = get(),
            personaRepository = get(),
            languageModel = get(),
            perceptionEngine = get(),
            memoryGateway = get(),
            policyPlanner = get(),
            promptBuilder = get(),
            validator = get(),
            extractor = get(),
            memoryWriter = get(),
            consolidator = get(),
            time = get(),
            toolExecutor = get(),
            skillRouter = get(),
            dailyReviewService = get(),
            skillSettingsRepository = get(),
            auditRepository = get(),
            intentionMiner = get(),
            promptCacheMeter = get(),
            semanticRouter = get(),
            relationship = get(),
        )
    }
    // 卡片状态机与动作执行：聊天页、事件页共用同一份，不再各写一套。
    single {
        ActionCardService(
            conversationRepository = get(),
            agentFacade = get(),
            timerRepository = get(),
            auditRepository = get(),
            time = get(),
        )
    }

    viewModel {
        ChatViewModel(
            conversationRepository = get(),
            personaRepository = get(),
            settingsRepository = get(),
            agentFacade = get(),
            speechToText = get(),
            textToSpeech = get(),
            audioRecorder = get(),
            audioPlayer = get(),
            ttsCache = get(),
            proactiveRepository = get(),
            goalRepository = get(),
            imageStore = get(),
            cardService = get(),
            localDataEvents = get(),
            maintenanceScheduler = get(),
        )
    }
    viewModel { MemiShellViewModel(get(), get(), get(), get()) }
    viewModel { BackupViewModel(get(), get(), get(), get()) }
    viewModel {
        DebugViewModel(
            context = context,
            environment = get(),
            diagnostics = get(),
            traces = get(),
            settingsRepository = get(),
            conversationRepository = get(),
            memoryRepository = get(),
            intentionRepository = get(),
            goalRepository = get(),
            recollectionRepository = get(),
            proactiveRepository = get(),
            auditRepository = get(),
            personaRepository = get(),
            vectorIndex = get(),
            vectorInitializer = get(),
            languageModel = get(),
        )
    }
    viewModel {
        OnboardingViewModel(
            personaRepository = get(),
            settingsRepository = get(),
            allSkills = BuiltInSkills.all.filter { it.category != SkillCategory.DEVICE },
        )
    }
    viewModel {
        LifeViewModel(
            featureToggleRepository = get(),
            capabilityGateway = get(),
            notificationDigestSource = get(),
            usageStatsSource = get(),
            healthDataSource = get(),
            reviewRepository = get(),
            analysisSource = get(),
            lifeHintRepository = get(),
        )
    }
    viewModel {
        MemoryViewModel(
            memoryRepository = get(),
            conversationRepository = get(),
            agentFacade = get(),
            vectorIndex = get(),
            intentionRepository = get(),
            goalRepository = get(),
            recollectionRepository = get(),
            recollectionWriter = get(),
            personaRepository = get(),
            maintenance = get(),
            goalSanitizer = get(),
        )
    }
    viewModel {
        PersonaViewModel(
            personaRepository = get(),
            memoryRepository = get(),
            conversationRepository = get(),
        )
    }
    viewModel {
        SettingsViewModel(
            settingsRepository = get(),
            personaRepository = get(),
            languageModel = get(),
            conversationRepository = get(),
            memoryRepository = get(),
            allSkills = BuiltInSkills.all.filter { it.category != SkillCategory.DEVICE },
            skillSettingsRepository = get(),
            auditRepository = get(),
            intentionRepository = get(),
            goalRepository = get(),
            recollectionRepository = get(),
            localDataEvents = get(),
            diagnosticsStore = get(),
            autoSnapshotStore = get(),
            capabilityGateway = get(),
            featureToggleRepository = get(),
            digestScheduler = get(),
            reviewScheduler = get(),
        )
    }
}

/** 诊断页/诊断包用的环境快照；只读系统与构建信息，不碰用户数据。 */
private fun debugEnvironment(context: Context): DebugEnvironment {
    val packageInfo = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0)
    }.getOrNull()
    val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        packageInfo?.longVersionCode ?: 0L
    } else {
        @Suppress("DEPRECATION")
        packageInfo?.versionCode?.toLong() ?: 0L
    }
    val metrics = context.resources.displayMetrics
    val storage = runCatching { StatFs(context.filesDir.path) }.getOrNull()
    val debuggable = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    return DebugEnvironment(
        appVersion = packageInfo?.versionName.orEmpty(),
        versionCode = versionCode,
        buildType = if (debuggable) "debug" else "release",
        packageName = context.packageName,
        androidVersion = Build.VERSION.RELEASE,
        sdkInt = Build.VERSION.SDK_INT,
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
        locale = Locale.getDefault().toLanguageTag(),
        timeZone = TimeZone.getDefault().id,
        screen = "${metrics.widthPixels}x${metrics.heightPixels}@${metrics.density}",
        storageFreeBytes = storage?.availableBytes ?: 0L,
        storageTotalBytes = storage?.totalBytes ?: 0L,
    )
}
