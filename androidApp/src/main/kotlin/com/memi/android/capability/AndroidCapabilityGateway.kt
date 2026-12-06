package com.memi.android.capability

import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationManagerCompat
import com.memi.android.shizuku.IMemiShell
import com.memi.android.shizuku.MemiShellService
import com.memi.domain.audit.AgentAuditEntry
import com.memi.domain.audit.AgentAuditType
import com.memi.domain.capability.CapabilityGateway
import com.memi.domain.capability.CapabilityId
import com.memi.domain.capability.CapabilityResult
import com.memi.domain.capability.CapabilityState
import com.memi.domain.capability.CapabilityStatus
import com.memi.domain.capability.ShizukuStatus
import com.memi.domain.model.Ids
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.AgentAuditRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 系统能力网关的 Android 实现。
 *
 * 设计原则：
 * 1. 先查真实系统 API，再决定要不要跑命令；命令跑完再查一次，退出码只用于日志。
 * 2. Shizuku 只是「加速器」：任何能力在 Shizuku 不可用时都必须返回手动路径。
 * 3. 只允许固定命令，命令里的包名只来自 context，不接受用户/模型输入。
 */
class AndroidCapabilityGateway(
    context: Context,
    private val auditRepository: AgentAuditRepository? = null,
    private val time: TimeProvider = object : TimeProvider {
        override fun nowMillis(): Long = System.currentTimeMillis()
    },
) : CapabilityGateway {

    private val appContext = context.applicationContext
    private val _shizuku = MutableStateFlow(detectShizuku())
    override val shizuku: StateFlow<ShizukuStatus> = _shizuku.asStateFlow()

    /** Shizuku UserService 的 binder；没连上时为 null。 */
    private val shellService = MutableStateFlow<IMemiShell?>(null)
    private val shellBinding = AtomicBoolean(false)

    init {
        runCatching {
            Shizuku.addBinderReceivedListener(
                object : Shizuku.OnBinderReceivedListener {
                    override fun onBinderReceived() = refreshShizuku()
                },
            )
            Shizuku.addBinderDeadListener(
                object : Shizuku.OnBinderDeadListener {
                    override fun onBinderDead() {
                        shellService.value = null
                        shellBinding.set(false)
                        refreshShizuku()
                    }
                },
            )
            Shizuku.addRequestPermissionResultListener(
                object : Shizuku.OnRequestPermissionResultListener {
                    override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                        refreshShizuku()
                    }
                },
            )
        }
    }

    override fun refreshShizuku() {
        _shizuku.value = detectShizuku()
    }

    override fun requestShizukuPermission() {
        runCatching {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
            }
        }
    }

    override suspend fun statuses(): List<CapabilityStatus> =
        CapabilityId.entries.map { status(it) }

    override suspend fun status(id: CapabilityId): CapabilityStatus = withContext(Dispatchers.IO) {
        runCatching { readStatus(id) }.getOrElse { error ->
            CapabilityStatus(
                id = id,
                state = CapabilityState.ERROR,
                detail = error.message ?: error::class.simpleName ?: "状态读取失败",
            )
        }
    }

    override suspend fun request(id: CapabilityId): CapabilityResult {
        val before = status(id)
        if (before.state == CapabilityState.GRANTED) {
            return CapabilityResult(true, "已经开启了", before)
        }
        if (before.state == CapabilityState.UNSUPPORTED) {
            return CapabilityResult(false, "${label(id)}在当前系统版本上不需要或不可用", before)
        }
        val shizuku = _shizuku.value
        if (!shizuku.ready) {
            return CapabilityResult(
                success = false,
                message = "${manualHint(id)}（${shizuku.stageLabel}，也可以先装/激活 Shizuku 再一键开）",
                status = before,
            )
        }
        val command = commandFor(id)
            ?: return CapabilityResult(false, "${label(id)}暂时没有可用的自动命令", before)
        val shell = runCatching { runShell(command) }.getOrElse { error ->
            ShellResult(false, error.message ?: "命令执行失败")
        }
        val after = status(id)
        val success = after.state == CapabilityState.GRANTED
        audit(
            id = id,
            success = success,
            detail = if (success) "shizuku:granted" else "shizuku:failed:${shell.output.take(80)}",
        )
        return CapabilityResult(
            success = success,
            message = if (success) {
                "${label(id)}已开启"
            } else {
                "自动开启没有成功：${shell.output.ifBlank { "系统没有确认授权" }}；${manualHint(id)}"
            },
            status = after,
        )
    }

    private fun readStatus(id: CapabilityId): CapabilityStatus = when (id) {
        CapabilityId.NOTIFICATIONS -> CapabilityStatus(
            id = id,
            state = if (NotificationManagerCompat.from(appContext).areNotificationsEnabled()) {
                CapabilityState.GRANTED
            } else {
                CapabilityState.MISSING
            },
        )

        CapabilityId.EXACT_ALARM -> if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            CapabilityStatus(id, CapabilityState.UNSUPPORTED, "Android 12 以下不需要精确闹钟权限")
        } else {
            val alarm = appContext.getSystemService(AlarmManager::class.java)
            CapabilityStatus(
                id = id,
                state = if (alarm?.canScheduleExactAlarms() == true) {
                    CapabilityState.GRANTED
                } else {
                    CapabilityState.MISSING
                },
            )
        }

        CapabilityId.BATTERY_UNRESTRICTED -> {
            val power = appContext.getSystemService(PowerManager::class.java)
            CapabilityStatus(
                id = id,
                state = if (power?.isIgnoringBatteryOptimizations(appContext.packageName) == true) {
                    CapabilityState.GRANTED
                } else {
                    CapabilityState.MISSING
                },
            )
        }

        CapabilityId.NOTIFICATION_ACCESS -> {
            val enabled = NotificationManagerCompat.getEnabledListenerPackages(appContext)
                .contains(appContext.packageName)
            CapabilityStatus(
                id = id,
                state = if (enabled) CapabilityState.GRANTED else CapabilityState.MISSING,
            )
        }

        CapabilityId.USAGE_ACCESS -> {
            val appOps = appContext.getSystemService(AppOpsManager::class.java)
            val mode = appOps?.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                appContext.packageName,
            )
            CapabilityStatus(
                id = id,
                state = if (mode == AppOpsManager.MODE_ALLOWED) {
                    CapabilityState.GRANTED
                } else {
                    CapabilityState.MISSING
                },
            )
        }

        CapabilityId.DND_ACCESS -> {
            val notification = appContext.getSystemService(NotificationManager::class.java)
            CapabilityStatus(
                id = id,
                state = if (notification?.isNotificationPolicyAccessGranted == true) {
                    CapabilityState.GRANTED
                } else {
                    CapabilityState.MISSING
                },
            )
        }
    }

    private fun commandFor(id: CapabilityId): String? = when (id) {
        CapabilityId.NOTIFICATIONS ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                "pm grant ${appContext.packageName} android.permission.POST_NOTIFICATIONS"
            } else {
                null
            }

        CapabilityId.EXACT_ALARM ->
            "appops set ${appContext.packageName} SCHEDULE_EXACT_ALARM allow"

        CapabilityId.BATTERY_UNRESTRICTED ->
            "cmd deviceidle whitelist +${appContext.packageName}"

        CapabilityId.NOTIFICATION_ACCESS ->
            "cmd notification allow_listener ${appContext.packageName}/" +
                "com.memi.android.notify.MemiNotificationListener"

        CapabilityId.USAGE_ACCESS ->
            "appops set ${appContext.packageName} GET_USAGE_STATS allow"

        CapabilityId.DND_ACCESS ->
            "cmd notification allow_dnd ${appContext.packageName}"
    }

    private suspend fun runShell(command: String): ShellResult = withContext(Dispatchers.IO) {
        if (!Shizuku.pingBinder()) {
            return@withContext ShellResult(false, "Shizuku 没有运行")
        }
        if (Shizuku.isPreV11() ||
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext ShellResult(false, "还没有授权 Memi 使用 Shizuku")
        }
        bindShellIfNeeded()
        val shell = withTimeoutOrNull(SHELL_CONNECT_TIMEOUT_MS) {
            shellService.filterNotNull().first()
        } ?: run {
            // 没连上就允许下一次重试，否则一次失败会把后续所有请求都卡死。
            shellBinding.set(false)
            return@withContext ShellResult(false, "Shizuku 服务没有连上")
        }
        val raw = runCatching { shell.exec(command) }.getOrElse { error ->
            return@withContext ShellResult(
                false,
                error.message ?: error::class.simpleName ?: "命令执行失败",
            )
        }
        val code = raw.substringBefore('\n').trim().toIntOrNull()
        ShellResult(
            success = code == 0,
            output = raw.substringAfter('\n').trim(),
        )
    }

    /**
     * 只绑定一次。Shizuku 的 UserService 第一次启动通常需要几百毫秒，
     * 所以 runShell 会等一小会儿；等不到就退回手动路径，不无限挂起。
     */
    private fun bindShellIfNeeded() {
        if (shellService.value != null || !shellBinding.compareAndSet(false, true)) return
        runCatching {
            val args = Shizuku.UserServiceArgs(
                ComponentName(appContext.packageName, MemiShellService::class.java.name),
            )
                .daemon(false)
                .version(1)
                .tag("memi-shell")
                .processNameSuffix("shell")
            Shizuku.bindUserService(
                args,
                object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        shellService.value = service?.let { IMemiShell.Stub.asInterface(it) }
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        shellService.value = null
                        shellBinding.set(false)
                    }
                },
            )
        }.onFailure {
            shellBinding.set(false)
        }
    }

    private fun detectShizuku(): ShizukuStatus {
        val installed = runCatching {
            appContext.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        }.isSuccess
        return runCatching {
            if (!Shizuku.pingBinder()) {
                return ShizukuStatus(
                    installed = installed,
                    message = if (installed) "Shizuku 已安装，但没有运行" else "没有检测到 Shizuku",
                )
            }
            val version = Shizuku.getVersion()
            val uid = Shizuku.getUid()
            val granted = !Shizuku.isPreV11() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            ShizukuStatus(
                installed = true,
                running = true,
                permissionGranted = granted,
                version = version,
                uid = uid,
                message = when {
                    granted && uid == 0 -> "Shizuku 已连接（root）v$version"
                    granted -> "Shizuku 已连接（shell）v$version"
                    else -> "Shizuku 正在运行，还没有授权 Memi（v$version）"
                },
            )
        }.getOrElse { error ->
            ShizukuStatus(
                installed = installed,
                message = error.message ?: "Shizuku 状态读取失败",
            )
        }
    }

    private suspend fun audit(id: CapabilityId, success: Boolean, detail: String) {
        val repository = auditRepository ?: return
        runCatching {
            repository.record(
                AgentAuditEntry(
                    id = Ids.newId("audit"),
                    type = AgentAuditType.CAPABILITY_CHANGED,
                    toolId = id.name.lowercase(),
                    detail = detail,
                    success = success,
                    createdAt = time.nowMillis(),
                ),
            )
        }
    }

    private fun label(id: CapabilityId): String = when (id) {
        CapabilityId.NOTIFICATIONS -> "通知权限"
        CapabilityId.EXACT_ALARM -> "精确提醒"
        CapabilityId.BATTERY_UNRESTRICTED -> "电池无限制"
        CapabilityId.NOTIFICATION_ACCESS -> "通知读取"
        CapabilityId.USAGE_ACCESS -> "使用情况访问"
        CapabilityId.DND_ACCESS -> "勿扰访问"
    }

    private fun manualHint(id: CapabilityId): String = when (id) {
        CapabilityId.NOTIFICATIONS -> "去系统设置里允许 Memi 发送通知"
        CapabilityId.EXACT_ALARM -> "去系统设置「闹钟和提醒」里允许 Memi"
        CapabilityId.BATTERY_UNRESTRICTED -> "去系统设置「电池」里设为不受限制"
        CapabilityId.NOTIFICATION_ACCESS -> "去系统设置「通知使用权」里允许 Memi"
        CapabilityId.USAGE_ACCESS -> "去系统设置「使用情况访问」里允许 Memi"
        CapabilityId.DND_ACCESS -> "去系统设置「勿扰权限」里允许 Memi"
    }

    private data class ShellResult(val success: Boolean, val output: String)

    private companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_REQUEST_CODE = 4210
        const val SHELL_CONNECT_TIMEOUT_MS = 5_000L
    }
}
