package com.memi.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.memi.android.tool.TimerNotifications
import com.memi.android.widget.MemiWidgetUpdater
import com.memi.feature.chat.ChatUiBus
import com.memi.feature.chat.SharedTextBus
import com.memi.ui.navigation.AppNavigationBus
import com.memi.ui.navigation.AppPage
import com.memi.ui.theme.MemiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShare(intent)
        handleWidgetNavigation(intent)
        TimerNotifications.ensureChannel(this)
        setContent {
            MemiTheme {
                MemiRoot()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 用户可能刚在生活页/设置里更新了健康、通知或开关，回到桌面时组件跟着刷新。
        MemiWidgetUpdater.updateAll(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
        handleWidgetNavigation(intent)
    }

    /** 其他应用分享文本过来：放进输入框，不替用户直接发送。 */
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        SharedTextBus.publish(text)
    }

    /** 桌面小组件按区域跳转到对话 / 生活等页面；消费一次后擦掉 extra，避免重建时重复跳。 */
    private fun handleWidgetNavigation(intent: Intent?) {
        val route = intent?.getStringExtra(EXTRA_WIDGET_DESTINATION) ?: return
        val page = AppPage.entries.firstOrNull { it.route == route } ?: AppPage.CHAT
        if (intent.getBooleanExtra(EXTRA_WIDGET_OPEN_CARDS, false)) {
            ChatUiBus.requestOpenCards()
        }
        AppNavigationBus.navigate(page)
        intent.removeExtra(EXTRA_WIDGET_DESTINATION)
        intent.removeExtra(EXTRA_WIDGET_OPEN_CARDS)
    }

    companion object {
        const val EXTRA_WIDGET_DESTINATION = "memi.widget.destination"
        const val EXTRA_WIDGET_OPEN_CARDS = "memi.widget.open_cards"
    }
}
