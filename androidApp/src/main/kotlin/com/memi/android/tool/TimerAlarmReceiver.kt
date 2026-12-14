package com.memi.android.tool

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.memi.android.widget.MemiWidgetUpdater
import com.memi.domain.repository.TimerRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * 倒计时到点的落点。
 *
 * 闹钟是组件定向的 PendingIntent 唤起来的，不需要 intent-filter；
 * 开机重建在 [BootCompletedReceiver] 里做，两个职责不混在一起。
 */
class TimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 1)
        val label = intent.getStringExtra(EXTRA_LABEL)
        val minutes = intent.getIntExtra(EXTRA_MINUTES, 0)
        val petName = intent.getStringExtra(EXTRA_PET_NAME)?.takeIf { it.isNotBlank() }
            ?: com.memi.domain.model.PersonaDraft.DEFAULT_NAME
        Log.i(TAG, "alarm fired, label=$label, minutes=$minutes, id=$notificationId")
        // 通知要立刻发出去，不能等协程调度——广播返回后再发就可能被系统掐掉。
        TimerNotifications.showTimer(
            context = context,
            notificationId = notificationId,
            label = label,
            minutes = minutes,
            petName = petName,
        )
        clearRecordInBackground(notificationId)
        // 下一个提醒变了，桌面小组件跟着刷新。
        MemiWidgetUpdater.updateAll(context)
    }

    /** 响过就删掉记录，否则下次启动会把这条当成"错过的提醒"再响一遍。 */
    private fun clearRecordInBackground(notificationId: Int) {
        val pending = goAsync()
        scope.launch {
            try {
                val koin = runCatching { GlobalContext.get() }.getOrNull() ?: return@launch
                val repository = runCatching { koin.get<TimerRepository>() }.getOrNull() ?: return@launch
                repository.remove(notificationId)
            } catch (e: Exception) {
                Log.w(TAG, "clear timer record failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "MemiTimer"
        const val EXTRA_LABEL = "label"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
        const val EXTRA_PET_NAME = "pet_name"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
