package com.memi.android.notify

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.memi.domain.notification.NotificationCategory
import com.memi.domain.notification.NotificationEntry

/**
 * 通知摘要的本地库。
 *
 * 刻意独立于主库：
 * - 通知内容可能包含验证码/账单/私聊，不该跟着主库一起备份或导出；
 * - 主库的 schema 迁移和备份格式都不需要为它改动。
 *
 * 只在用户打开「通知摘要」后才写入；保留 7 天，OTP 不存标题。
 */
class NotificationStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, VERSION) {

    private var inserts = 0

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE notification (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                package_name TEXT NOT NULL,
                app_label TEXT NOT NULL,
                category TEXT NOT NULL,
                title TEXT,
                posted_at INTEGER NOT NULL,
                ongoing INTEGER NOT NULL DEFAULT 0,
                clearable INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_notification_posted_at ON notification(posted_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 没有历史版本；以后升级在这里做迁移，不改主库。
    }

    fun record(entry: NotificationEntry) {
        val values = ContentValues().apply {
            put("package_name", entry.packageName)
            put("app_label", entry.appLabel)
            put("category", entry.category.name)
            // OTP 只留类别和计数，标题不落库。
            put("title", if (entry.category == NotificationCategory.OTP) null else entry.title)
            put("posted_at", entry.postedAt)
            put("ongoing", if (entry.ongoing) 1 else 0)
            put("clearable", if (entry.clearable) 1 else 0)
        }
        writableDatabase.insert("notification", null, values)
        if (++inserts % PRUNE_EVERY == 0) prune()
    }

    fun entriesSince(since: Long): List<NotificationEntry> =
        entries("posted_at >= ?", arrayOf(since.toString()))

    fun entriesBetween(start: Long, end: Long): List<NotificationEntry> =
        entries(
            "posted_at >= ? AND posted_at < ?",
            arrayOf(start.toString(), end.toString()),
        )

    private fun entries(selection: String, args: Array<String>): List<NotificationEntry> {
        val result = mutableListOf<NotificationEntry>()
        readableDatabase.query(
            "notification",
            arrayOf("package_name", "app_label", "category", "title", "posted_at", "ongoing", "clearable"),
            selection,
            args,
            null,
            null,
            "posted_at ASC",
        ).use { cursor ->
            val packageIndex = cursor.getColumnIndexOrThrow("package_name")
            val labelIndex = cursor.getColumnIndexOrThrow("app_label")
            val categoryIndex = cursor.getColumnIndexOrThrow("category")
            val titleIndex = cursor.getColumnIndexOrThrow("title")
            val postedIndex = cursor.getColumnIndexOrThrow("posted_at")
            val ongoingIndex = cursor.getColumnIndexOrThrow("ongoing")
            val clearableIndex = cursor.getColumnIndexOrThrow("clearable")
            while (cursor.moveToNext()) {
                val category = runCatching {
                    NotificationCategory.valueOf(cursor.getString(categoryIndex))
                }.getOrDefault(NotificationCategory.OTHER)
                result += NotificationEntry(
                    packageName = cursor.getString(packageIndex),
                    appLabel = cursor.getString(labelIndex),
                    category = category,
                    title = if (cursor.isNull(titleIndex)) null else cursor.getString(titleIndex),
                    postedAt = cursor.getLong(postedIndex),
                    ongoing = cursor.getInt(ongoingIndex) != 0,
                    clearable = cursor.getInt(clearableIndex) != 0,
                )
            }
        }
        return result
    }

    fun clear() {
        writableDatabase.delete("notification", null, null)
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - RETAIN_MS
        writableDatabase.delete("notification", "posted_at < ?", arrayOf(cutoff.toString()))
        // 兜底：极端情况下（通知风暴）限制总行数，避免库无限长。
        writableDatabase.execSQL(
            "DELETE FROM notification WHERE id NOT IN " +
                "(SELECT id FROM notification ORDER BY posted_at DESC LIMIT $MAX_ROWS)",
        )
    }

    private companion object {
        const val DB_NAME = "memi_notifications.db"
        const val VERSION = 1
        const val RETAIN_MS = 7L * 24 * 60 * 60 * 1000
        const val PRUNE_EVERY = 20
        const val MAX_ROWS = 3000
    }
}
