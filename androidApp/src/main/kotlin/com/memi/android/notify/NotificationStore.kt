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
        createTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 把通知更新/播放通知也当成新通知写进来，计数已经被污染；
        // 这里直接重建，让升级后的统计从干净的数据开始。
        if (oldVersion < 2) {
            db.execSQL("DROP TABLE IF EXISTS notification")
            createTable(db)
        }
    }

    private fun createTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE notification (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                notification_key TEXT,
                package_name TEXT NOT NULL,
                app_label TEXT NOT NULL,
                category TEXT NOT NULL,
                title TEXT,
                posted_at INTEGER NOT NULL,
                ongoing INTEGER NOT NULL DEFAULT 0,
                clearable INTEGER NOT NULL DEFAULT 1,
                active INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_notification_posted_at ON notification(posted_at)")
        // 同一个系统通知 key 只允许有一条「还在」的记录；更新走 UPDATE，不会再加一行。
        db.execSQL(
            "CREATE UNIQUE INDEX idx_notification_active_key ON notification(notification_key) " +
                "WHERE notification_key IS NOT NULL AND active = 1",
        )
    }

    /**
     * 记录一条消息通知。
     *
     * 系统会在通知内容变化时再次回调 onNotificationPosted，系统通知 key 不变；
     * 这里按 key 更新已有记录而不是再插一行，避免聊天升级/媒体播放等重复计数。
     */
    @Synchronized
    fun record(entry: NotificationEntry) {
        val db = writableDatabase
        val key = entry.key
        val title = if (entry.category == NotificationCategory.OTP) null else entry.title
        if (key != null) {
            val updated = db.update(
                "notification",
                ContentValues().apply {
                    put("category", entry.category.name)
                    put("title", title)
                    put("ongoing", if (entry.ongoing) 1 else 0)
                    put("clearable", if (entry.clearable) 1 else 0)
                },
                "notification_key = ? AND active = 1",
                arrayOf(key),
            )
            if (updated > 0) return
        }
        val values = ContentValues().apply {
            put("notification_key", key)
            put("package_name", entry.packageName)
            put("app_label", entry.appLabel)
            put("category", entry.category.name)
            // OTP 只留类别和计数，标题不落库。
            put("title", title)
            put("posted_at", entry.postedAt)
            put("ongoing", if (entry.ongoing) 1 else 0)
            put("clearable", if (entry.clearable) 1 else 0)
            put("active", 1)
        }
        db.insert("notification", null, values)
        if (++inserts % PRUNE_EVERY == 0) prune()
    }

    /** 用户划掉/点开通知后，同一个 key 之后再出现要算成新的一条。 */
    @Synchronized
    fun markRemoved(key: String) {
        writableDatabase.update(
            "notification",
            ContentValues().apply { put("active", 0) },
            "notification_key = ? AND active = 1",
            arrayOf(key),
        )
    }

    /**
     * 服务重连时用当前仍在通知栏里的通知对账。
     *
     * 进程被杀期间被划掉的通知不会回调 onNotificationRemoved，不对账的话
     * 同一个 key 之后重新出现会被误当成更新。
     */
    @Synchronized
    fun reconcileActive(keys: Set<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("UPDATE notification SET active = 0 WHERE active = 1")
            keys.forEach { key ->
                db.execSQL(
                    "UPDATE notification SET active = 1 WHERE id = (" +
                        "SELECT id FROM notification WHERE notification_key = ? " +
                        "ORDER BY posted_at DESC, id DESC LIMIT 1)",
                    arrayOf(key),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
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
        const val VERSION = 2
        const val RETAIN_MS = 7L * 24 * 60 * 60 * 1000
        const val PRUNE_EVERY = 20
        const val MAX_ROWS = 3000
    }
}
