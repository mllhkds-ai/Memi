package com.memi.android.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.memi.android.notify.DailyDigestNotifications
import com.memi.domain.capability.CapabilityGateway
import com.memi.domain.capability.CapabilityId
import com.memi.domain.insight.ObservationEngine
import com.memi.domain.insight.UsageStatsSource
import com.memi.domain.notification.DigestScheduler
import com.memi.domain.notification.NotificationDigestBuilder
import com.memi.domain.notification.NotificationDigestSource
import com.memi.domain.review.ReviewGenerator
import com.memi.domain.review.ReviewPeriod
import com.memi.domain.review.ReviewRepository
import com.memi.feature.life.LifeViewModel
import com.memi.feature.settings.SettingsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

/**
 * 调试包专用的能力/观察测试入口。
 *
 * 用法：
 * adb shell am broadcast -n com.memi.android/.debug.MemiDebugReceiver --es action status
 * adb shell am broadcast -n com.memi.android/.debug.MemiDebugReceiver --es action digest
 * adb shell am broadcast -n com.memi.android/.debug.MemiDebugReceiver --es action observations
 * adb shell am broadcast -n com.memi.android/.debug.MemiDebugReceiver --es action request --es id exact_alarm
 *
 * 只存在于 debug 变体；release 包里没有这个类，也没有这条广播入口。
 */
class MemiDebugReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.getStringExtra("action") ?: "status"
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val koin = GlobalContext.get()
                when (action) {
                    "status" -> {
                        val gateway = koin.get<CapabilityGateway>()
                        gateway.refreshShizuku()
                        Log.i(TAG, "shizuku=${gateway.shizuku.value}")
                        gateway.statuses().forEach {
                            Log.i(TAG, "capability ${it.id}: ${it.state} ${it.detail.orEmpty()}")
                        }
                    }

                    "request" -> {
                        val raw = intent.getStringExtra("id").orEmpty()
                        val id = runCatching {
                            CapabilityId.valueOf(raw.trim().uppercase())
                        }.getOrNull()
                        if (id == null) {
                            Log.e(TAG, "unknown capability id: $raw")
                        } else {
                            val result = koin.get<CapabilityGateway>().request(id)
                            Log.i(TAG, "request $id success=${result.success} message=${result.message}")
                        }
                    }

                    "shizuku" -> {
                        koin.get<CapabilityGateway>().requestShizukuPermission()
                        Log.i(TAG, "requested Shizuku permission")
                    }

                    "digest" -> {
                        val digest = koin.get<NotificationDigestSource>().today()
                        Log.i(TAG, "digest: ${NotificationDigestBuilder.render(digest)}")
                    }

                    "digestNow" -> {
                        val digest = koin.get<NotificationDigestSource>().today()
                        if (digest.isEmpty) {
                            Log.i(TAG, "digestNow: empty, skip")
                        } else {
                            DailyDigestNotifications.show(
                                context = context,
                                text = NotificationDigestBuilder.render(digest),
                            )
                            Log.i(TAG, "digestNow: posted")
                        }
                    }

                    "schedule" -> {
                        koin.get<DigestScheduler>().refresh()
                        Log.i(TAG, "digest schedule refreshed")
                    }

                    "life" -> {
                        val viewModel = koin.get<LifeViewModel>()
                        kotlinx.coroutines.delay(700)
                        Log.i(TAG, "life view model state: ${viewModel.uiState.value}")
                    }

                    "analyze" -> {
                        val viewModel = koin.get<LifeViewModel>()
                        kotlinx.coroutines.delay(500)
                        viewModel.analyzeLife()
                        kotlinx.coroutines.delay(5000)
                        Log.i(TAG, "life analysis: ${viewModel.uiState.value.analysisText}")
                    }

                    "review" -> {
                        val stored = koin.get<ReviewGenerator>().generate(ReviewPeriod.WEEK)
                        Log.i(TAG, "weekly review generated: ${stored?.text}")
                        Log.i(
                            TAG,
                            "weekly review stored: ${koin.get<ReviewRepository>().latest(ReviewPeriod.WEEK)?.text}",
                        )
                    }

                    "settings" -> {
                        val viewModel = koin.get<SettingsViewModel>()
                        kotlinx.coroutines.delay(500)
                        Log.i(TAG, "settings view model state: ${viewModel.uiState.value}")
                    }

                    "observations" -> {
                        val usage = koin.get<UsageStatsSource>().snapshot(7)
                        val digest = koin.get<NotificationDigestSource>().today()
                        val observations = ObservationEngine.observe(usage, digest)
                        Log.i(TAG, "usage=$usage")
                        Log.i(TAG, "observations: ${ObservationEngine.render(observations)}")
                    }

                    else -> Log.w(TAG, "unknown action: $action")
                }
            } catch (error: Throwable) {
                Log.e(TAG, "debug action failed: $action", error)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "MemiDebug"
    }
}
