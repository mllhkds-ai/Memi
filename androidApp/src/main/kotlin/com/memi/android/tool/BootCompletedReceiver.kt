package com.memi.android.tool

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.memi.android.proactive.ProactiveScheduler
import com.memi.domain.notification.DigestScheduler
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.review.ReviewScheduler
import com.memi.domain.repository.TimerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * 开机 / 应用更新后，把所有"活在系统里"的东西重新排回去。
 *
 * 关机重启会把 AlarmManager 里的闹钟清空，周期扫描也一样——
 * 系统不记得我们排过什么，只有库里记着。
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in RESTORE_ACTIONS) return
        val appContext = context.applicationContext
        val pending = goAsync()
        scope.launch {
            try {
                // 周期扫描不依赖数据库，先排上，免得后面失败把它一起带走。
                runCatching { ProactiveScheduler.schedule(appContext) }

                val koin = runCatching { GlobalContext.get() }.getOrNull() ?: return@launch
                runCatching { koin.get<DigestScheduler>().refresh() }
                runCatching { koin.get<ReviewScheduler>().refresh() }
                val repository = runCatching { koin.get<TimerRepository>() }.getOrNull() ?: return@launch
                val petName = runCatching { koin.get<PersonaRepository>().core().name }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: com.memi.domain.model.PersonaDraft.DEFAULT_NAME
                TimerScheduler.restore(appContext, repository, petName)
            } catch (e: Exception) {
                Log.w(TAG, "boot restore failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "MemiBoot"

        /** 部分国产 ROM 用的是自己的开机广播，一并接住。 */
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT = "com.htc.intent.action.QUICKBOOT_POWERON"

        val RESTORE_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            ACTION_QUICKBOOT_POWERON,
            ACTION_HTC_QUICKBOOT,
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
