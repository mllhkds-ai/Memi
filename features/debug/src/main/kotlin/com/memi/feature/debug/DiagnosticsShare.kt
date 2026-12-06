package com.memi.feature.debug

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * 分享诊断包。用系统分享而不是 SMTP：
 * 不在 APK 里存邮箱授权码，也把"发给谁"交给用户自己确认。
 */
internal fun shareDiagnostics(context: Context, path: String) {
    val file = File(path)
    if (!file.isFile) return
    val uri = runCatching {
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }.getOrNull() ?: return
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "Memi 诊断反馈")
        putExtra(
            Intent.EXTRA_TEXT,
            "这是 Memi 的诊断包。默认只含运行日志与设备信息，" +
                "如果勾选了对话原文会额外包含 llm-traces.jsonl，请确认后再发送。",
        )
        if (FEEDBACK_EMAIL.isNotBlank()) {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(FEEDBACK_EMAIL))
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "发送诊断包"))
    } catch (_: Exception) {
        // 没有可分享的应用时安静失败，诊断包仍留在缓存里。
    }
}

/**
 * 预填的收件邮箱。留空则不预填，用户自己选联系人。
 * 这是一人开发的自用反馈入口，直接写常量即可；不要在这里放密码/授权码。
 */
private const val FEEDBACK_EMAIL = "mllhkds@gmail.com"
