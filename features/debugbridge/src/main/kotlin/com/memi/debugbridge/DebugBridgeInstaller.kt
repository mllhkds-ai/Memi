package com.memi.debugbridge

import android.app.Application
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.system.Os
import android.util.Log
import com.memi.agent.planning.PolicyPlanner
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.diagnostics.LlmTraceStore
import com.memi.domain.model.LanguageModel
import com.memi.domain.model.TimeProvider
import com.memi.domain.tool.AssistantToolExecutor
import java.io.File
import java.net.BindException
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.Koin
import org.koin.dsl.module

/**
 * 调试桥的安装器：只在 debuggable 构建里启动。
 *
 * 这里刻意不碰任何业务单例的构造顺序：HTTP 命令在真正执行时才从 Koin 取依赖，
 * 因此安装本身很轻，不会拖慢冷启动，也不会提前实例化 Agent。
 */
object DebugBridgeInstaller {

    private const val TAG = "MemiDebugBridge"
    private const val TOKEN_BYTES = 32
    private const val FIRST_PORT = 28765
    private const val LAST_PORT = 28780

    private val installed = AtomicBoolean(false)

    @Volatile
    private var server: DebugHttpServer? = null

    @Volatile
    private var port: Int = -1

    fun install(application: Application, koin: Koin): Boolean {
        if (installed.get()) return true
        val debuggable = application.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable) return false
        synchronized(this) {
            if (installed.get()) return true
            return try {
                val root = File(application.filesDir, "debug_bridge").apply { mkdirs() }
                val token = ensureToken(root)
                val testMode = File(application.filesDir, TEST_MODE_MARKER).isFile
                val jobs = DebugJobRegistry()
                val mockController = MockModelController()
                runCatching {
                    val realModel = koin.get<LanguageModel>(
                        qualifier = org.koin.core.qualifier.named("realLanguageModel"),
                    )
                    val debugModel = DebugLanguageModel(
                        real = realModel,
                        controller = mockController,
                        traces = koin.get<LlmTraceStore>(),
                    )
                    koin.loadModules(
                        listOf(module { single<LanguageModel> { debugModel } }),
                        allowOverride = true,
                    )
                    mockController.installed = true
                }.onFailure {
                    Log.e(TAG, "mock model install failed", it)
                    Diagnostics.error("debugbridge.mock.failed", it)
                }
                if (testMode) {
                    runCatching {
                        val planner = PolicyPlanner(
                            stickerRoll = { 0.5f },
                            variance = { 0.5f },
                        )
                        koin.loadModules(
                            listOf(module { single<PolicyPlanner> { planner } }),
                            allowOverride = true,
                        )
                    }.onFailure {
                        Log.e(TAG, "deterministic planner install failed", it)
                    }
                }
                val toolController = ScriptedToolController(
                    testMode = testMode,
                    time = koin.get<TimeProvider>(),
                )
                runCatching {
                    val realTools = koin.get<AssistantToolExecutor>(
                        qualifier = org.koin.core.qualifier.named("realToolExecutor"),
                    )
                    val scripted = ScriptedToolExecutor(
                        real = realTools,
                        controller = toolController,
                        timerRepository = runCatching { koin.get<com.memi.domain.repository.TimerRepository>() }.getOrNull(),
                    )
                    koin.loadModules(
                        listOf(module { single<AssistantToolExecutor> { scripted } }),
                        allowOverride = true,
                    )
                    toolController.installed = true
                }.onFailure {
                    Log.e(TAG, "scripted tool executor install failed", it)
                    Diagnostics.error("debugbridge.tools.failed", it)
                }
                var activeServer: DebugHttpServer? = null
                var activePort = -1
                for (candidate in FIRST_PORT..LAST_PORT) {
                    try {
                        val context = DebugContext(
                            app = application,
                            koin = koin,
                            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                            startedAtElapsedMs = SystemClock.elapsedRealtime(),
                            startedAtWallMs = System.currentTimeMillis(),
                            testMode = testMode,
                            port = candidate,
                            jobs = jobs,
                            mock = mockController,
                            tools = toolController,
                        )
                        val router = DebugCommandRouter(
                            appCommands() +
                                chatCommands() +
                                dataCommands() +
                                diagnosticCommands() +
                                jobCommands() +
                                timeCommands() +
                                modelCommands() +
                                goalCommands() +
                                toolCommands() +
                                memoryCommands() +
                                personaCommands() +
                                proactiveCommands() +
                                cardSkillCommands() +
                                sqlCommands(),
                        )
                        val api = DebugApi(router, context)
                        val candidateServer = DebugHttpServer(candidate, token, api::handle) { line ->
                            Log.d(TAG, line)
                        }
                        candidateServer.start()
                        activeServer = candidateServer
                        activePort = candidateServer.boundPort
                        break
                    } catch (_: BindException) {
                        // 端口被占用，继续试下一个。
                    }
                }
                val runningServer = activeServer ?: run {
                    Log.e(TAG, "no free loopback port in $FIRST_PORT..$LAST_PORT")
                    Diagnostics.error(
                        "debugbridge.start.failed",
                        null,
                        mapOf("reason" to "no_port"),
                    )
                    return false
                }
                server = runningServer
                port = activePort
                runCatching { writePort(root, activePort) }
                installed.set(true)
                Log.i(TAG, "listening on 127.0.0.1:$activePort testMode=$testMode")
                Diagnostics.info(
                    "debugbridge.start",
                    mapOf(
                        "port" to activePort.toString(),
                        "testMode" to testMode.toString(),
                    ),
                )
                true
            } catch (error: Exception) {
                Log.e(TAG, "install failed", error)
                Diagnostics.error("debugbridge.start.failed", error)
                false
            }
        }
    }

    fun isRunning(): Boolean = installed.get()

    fun currentPort(): Int = port

    private fun ensureToken(root: File): String {
        val file = File(root, "token")
        val existing = runCatching { file.readText().trim() }.getOrNull()
        if (existing != null && existing.length >= 32) {
            runCatching { Os.chmod(file.absolutePath, OWNER_ONLY) }
            return existing
        }
        val random = ByteArray(TOKEN_BYTES).also { SecureRandom().nextBytes(it) }
        val token = random.joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
        val temp = File(root, "token.tmp")
        temp.writeText(token)
        runCatching { Os.chmod(temp.absolutePath, OWNER_ONLY) }
        if (!temp.renameTo(file)) {
            file.writeText(token)
            temp.delete()
        }
        runCatching { Os.chmod(file.absolutePath, OWNER_ONLY) }
        return token
    }

    private fun writePort(root: File, port: Int) {
        val file = File(root, "port")
        val temp = File(root, "port.tmp")
        temp.writeText(port.toString())
        if (!temp.renameTo(file)) {
            file.writeText(port.toString())
            temp.delete()
        }
    }

    private const val OWNER_ONLY = 384 // 0600
    private const val TEST_MODE_MARKER = ".debug_test_mode"
}
