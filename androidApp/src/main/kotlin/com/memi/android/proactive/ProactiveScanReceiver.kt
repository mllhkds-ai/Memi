package com.memi.android.proactive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.memi.agent.proactive.ProactiveEngine
import com.memi.domain.diagnostics.Diagnostics
import com.memi.domain.model.ProactiveStatus
import com.memi.domain.model.TimeProvider
import com.memi.domain.repository.PersonaRepository
import com.memi.domain.repository.ProactiveRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/** 周期扫描近期日程，产出主动建议；到点的发通知并标记已展示。 */
class ProactiveScanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        scope.launch {
            try {
                val koin = runCatching { GlobalContext.get() }.getOrNull() ?: return@launch
                val engine = runCatching { koin.get<ProactiveEngine>() }.getOrNull() ?: return@launch
                val repository = runCatching { koin.get<ProactiveRepository>() }.getOrNull() ?: return@launch
                val personaRepository = runCatching { koin.get<PersonaRepository>() }.getOrNull()
                engine.scanCalendar()
                engine.scanGoals()

                val petName = runCatching { personaRepository?.core()?.name }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: com.memi.domain.model.PersonaDraft.DEFAULT_NAME
                val now = runCatching { koin.get<TimeProvider>().nowMillis() }
                    .getOrDefault(System.currentTimeMillis())
                val visible = repository.pending()
                    .filter { it.triggerAt <= now && it.level.ordinal <= it.maxLevel.ordinal }
                visible.forEach { suggestion ->
                    ProactiveNotifications.show(context.applicationContext, suggestion, petName)
                    repository.setStatus(suggestion.id, ProactiveStatus.SHOWN)
                }
                Diagnostics.info(
                    "proactive.scan",
                    mapOf("visible" to visible.size.toString()),
                )
            } catch (e: Exception) {
                Log.w(TAG, "proactive scan failed", e)
                Diagnostics.error("proactive.scan.failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "MemiProactive"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
