package com.memi.android.review

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.memi.domain.feature.FeatureToggleRepository
import com.memi.domain.review.ReviewGenerator
import com.memi.domain.review.ReviewPeriod
import com.memi.domain.review.ReviewScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.GlobalContext

/**
 * 周/月回顾到点生成。模型调用限制在广播的 10 秒窗口内；
 * 超时/失败不阻塞，下一次启动或下一个周期会再写。
 */
class ReviewGenerationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val period = runCatching {
            ReviewPeriod.valueOf(intent.getStringExtra(ReviewGenerationScheduler.EXTRA_PERIOD).orEmpty())
        }.getOrNull() ?: return
        if (period == ReviewPeriod.DAY) return
        val pending = goAsync()
        scope.launch {
            try {
                val koin = runCatching { GlobalContext.get() }.getOrNull() ?: return@launch
                val enabled = runCatching {
                    koin.get<FeatureToggleRepository>().toggles.value.weeklyReview
                }.getOrDefault(false)
                if (!enabled) return@launch
                val generator = runCatching { koin.get<ReviewGenerator>() }.getOrNull() ?: return@launch
                val stored = withTimeoutOrNull(TIMEOUT_MS) { generator.generate(period) }
                Log.i(TAG, "generate $period -> ${if (stored == null) "skipped" else "ok"}")
            } catch (error: Throwable) {
                Log.w(TAG, "generate $period failed", error)
            } finally {
                runCatching { GlobalContext.get().get<ReviewScheduler>().refresh() }
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "MemiReview"
        const val TIMEOUT_MS = 9_000L
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
