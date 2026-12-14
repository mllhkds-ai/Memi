package com.memi.android

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import com.memi.android.di.appModule
import com.memi.android.memory.AndroidMemoryMaintenanceScheduler
import com.memi.android.notify.DailyDigestNotifications
import com.memi.android.proactive.ProactiveNotifications
import com.memi.android.proactive.ProactiveScheduler
import com.memi.android.tool.TimerNotifications
import com.memi.android.tool.TimerScheduler
import com.memi.android.widget.MemiWidgetUpdater
import com.memi.data.MemoryVectorInitializer
import com.memi.data.diagnostics.FileDiagnosticsStore
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.diagnostics.LlmTraceStore
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.memory.MemoryMaintenanceScheduler
import com.memi.domain.notification.DigestScheduler
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.SkillSettingsRepository
import com.memi.domain.review.ReviewScheduler
import com.memi.domain.repository.TimerRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class MemiApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var diagnosticsStore: FileDiagnosticsStore
    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()

        // 诊断要先于一切：后面任何初始化崩了，文件里至少留得下现场。
        diagnosticsStore = FileDiagnosticsStore(File(filesDir, DIAGNOSTICS_DIR))
        Diagnostics.install(diagnosticsStore)
        installCrashHandler()
        Diagnostics.info(
            "app.start",
            mapOf(
                "sdk" to Build.VERSION.SDK_INT.toString(),
                "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
            ),
        )

        TimerNotifications.ensureChannel(this)
        ProactiveNotifications.ensureChannel(this)
        DailyDigestNotifications.ensureChannel(this)
        val koin = startKoin {
            androidContext(this@MemiApp)
            modules(appModule(this@MemiApp, diagnosticsStore, appScope))
        }.koin

        // debug 变体在这里启动回环调试桥；release 变体是空实现。
        startDebugBridge(this, koin)
        val testMode = DebugTestMode.isEnabled(this)
        if (testMode) {
            Diagnostics.info("app.test_mode", mapOf("marker" to DebugTestMode.MARKER))
        }

        // 生活页的两个技能由「生活」页开关统一控制；进程启动时先对齐一次，
        // 避免用户没打开过生活页时，路由仍把已关闭的能力当成可用。
        appScope.launch {
            runCatching {
                val toggles = koin.get<FeatureToggleRepository>().toggles.value
                val skills = koin.get<SkillSettingsRepository>()
                skills.setSkillEnabled("notification_brief", toggles.notificationDigest)
                skills.setSkillEnabled("life_observation", toggles.observation)
            }
        }

        // 历史日志/模型调试现场放后台读，避免拖慢冷启动。
        appScope.launch {
            try {
                diagnosticsStore.loadPersisted()
                koin.get<LlmTraceStore>().loadPersisted()
            } catch (_: Exception) {
                // 历史文件损坏时继续用本次进程的实时日志。
            }
        }

        if (!testMode) {
            appScope.launch {
                runCatching { koin.get<MemoryVectorInitializer>().ensureIndexed() }
                    .onSuccess { count ->
                        if (count > 0) {
                            Log.i("MemiVector", "backfilled $count memory vectors")
                            Diagnostics.info("vector.backfill", mapOf("count" to count.toString()))
                        }
                    }
                    .onFailure {
                        Log.e("MemiVector", "backfill failed", it)
                        Diagnostics.error("vector.backfill.failed", it)
                    }
            }

            // 进程被杀或强制停止后系统会丢掉闹钟，启动时把没响的提醒排回去。
            appScope.launch {
                runCatching {
                    val petName = koin.get<PersonaRepository>().core().name
                        .takeIf { it.isNotBlank() }
                        ?: com.memi.domain.model.PersonaDraft.DEFAULT_NAME
                    TimerScheduler.restore(this@MemiApp, koin.get<TimerRepository>(), petName)
                }.onFailure {
                    Log.e("MemiTimer", "restore on start failed", it)
                    Diagnostics.error("timer.restore.failed", it)
                }
            }

            // Koin 就绪后再启动主动扫描，确保 receiver 能取到依赖。
            ProactiveScheduler.schedule(this)

            // 开关有变化时按当前值重排/取消每晚摘要。
            runCatching { koin.get<DigestScheduler>().refresh() }
            // 周/月回顾的固定生成时间：周日/月初 21:00。
            runCatching { koin.get<ReviewScheduler>().refresh() }

            // 桌面小组件：进程起来时刷一次，之后由系统 30 分钟周期和计时器变更触发。
            MemiWidgetUpdater.updateAll(this)

            // 昵称、功能开关变化时也主动刷新桌面小组件，不等下一次 30 分钟周期。
            appScope.launch {
                runCatching {
                    koin.get<PersonaRepository>().observeCore().collect {
                        MemiWidgetUpdater.updateAll(this@MemiApp)
                    }
                }
            }
            appScope.launch {
                runCatching {
                    koin.get<FeatureToggleRepository>().toggles.collect {
                        MemiWidgetUpdater.updateAll(this@MemiApp)
                    }
                }
            }

            // 记忆整理的时机全部交给后台：静默一段时间、退到后台、冷启动补跑。
            runCatching { installMemoryMaintenance(koin.get<MemoryMaintenanceScheduler>()) }
                .onFailure { Log.e("MemiMemory", "install maintenance failed", it) }
        }
    }

    /**
     * 整理记忆是用户看不见的事，所以它不该发生在用户正盯着屏幕的时候。
     *
     * - 冷启动延迟一点补跑：上一进程可能被杀在整理之前；
     * - 所有 Activity 都 stop 才 flush：切到别的 App 再回来，中间那段就是整理窗口；
     * - 与启动阶段的其他初始化错开，别在最卡的头几秒抢 IO。
     */
    private fun installMemoryMaintenance(scheduler: MemoryMaintenanceScheduler) {
        val concrete = scheduler as? AndroidMemoryMaintenanceScheduler
        appScope.launch {
            delay(MAINTENANCE_CATCH_UP_DELAY_MS)
            concrete?.catchUp()
        }
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) scheduler.flush()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /**
     * 崩溃写盘必须同步：进程随时会死，不能交给后台队列。
     * 写完仍交还给系统默认处理器，该弹"应用停止"就弹。
     */
    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                Diagnostics.crash(error, mapOf("thread" to thread.name))
            } catch (_: Exception) {
                // 崩溃处理本身不能再抛。
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                Process.killProcess(Process.myPid())
            }
        }
    }

    private companion object {
        const val DIAGNOSTICS_DIR = "diagnostics"

        /** 启动后先让别的初始化跑完，再补整理上一段没整理完的对话。 */
        const val MAINTENANCE_CATCH_UP_DELAY_MS = 25_000L
    }
}
