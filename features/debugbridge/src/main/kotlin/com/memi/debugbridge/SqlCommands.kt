package com.memi.debugbridge

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File

/**
 * 只读 SQL：给场景断言和排障用，永远不经过仓库层。
 *
 * 双重保险：SQL 文本只允许 SELECT/WITH/EXPLAIN，且显式拒绝写关键字；
 * 数据库连接也以 OPEN_READONLY 打开。表名/列名来自真实 SQLite，不做缓存。
 */
internal fun sqlCommands(): List<DebugCommandSpec> = listOf(
    DebugCommandSpec(
        name = "sql.query",
        summary = "只读 SQL（SELECT/WITH/EXPLAIN）",
        args = listOf(
            DebugArgSpec("sql", "string", required = true),
            DebugArgSpec("params", "string[]", description = "按 ? 顺序绑定"),
            DebugArgSpec("limit", "int", description = "默认 200，最大 1000"),
        ),
    ) { context, args ->
        val sql = args.stringArg("sql")
            ?: throw DebugCommandException("BAD_REQUEST", "sql 不能为空", httpStatus = 400)
        val params = args.stringListArg("params")
        val limit = (args.intArg("limit") ?: 200).coerceIn(1, 1000)
        executeReadOnly(context, sql, params, limit)
    },

    DebugCommandSpec(
        name = "sql.tables",
        summary = "列出业务表",
    ) { context, _ ->
        executeReadOnly(
            context,
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name",
            null,
            1000,
        )
    },

    DebugCommandSpec(
        name = "sql.schema",
        summary = "查看一张表的列定义",
        args = listOf(DebugArgSpec("table", "string", required = true)),
    ) { context, args ->
        val table = args.stringArg("table")
            ?.takeIf { it.matches(TABLE_NAME) }
            ?: throw DebugCommandException(
                "BAD_REQUEST",
                "table 只能包含字母/数字/下划线",
                httpStatus = 400,
            )
        executeReadOnly(
            context,
            "SELECT * FROM pragma_table_info('$table')",
            null,
            1000,
        )
    },
)

private fun executeReadOnly(
    context: DebugContext,
    rawSql: String,
    params: List<String>?,
    limit: Int,
): JsonObject {
    val sql = validateReadOnly(rawSql)
    val path = context.app.getDatabasePath(DB_NAME).absolutePath
    val file = File(path)
    if (!file.isFile) {
        throw DebugCommandException(
            "NOT_FOUND",
            "数据库不存在：$path",
            hint = "先启动 App 完成建库",
            httpStatus = 404,
        )
    }
    val database = try {
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY)
    } catch (error: Exception) {
        throw DebugCommandException(
            "APP_STATE",
            "只读打开数据库失败：${error.message ?: error::class.simpleName}",
            hint = "重试；如果 App 正在写，稍等一次",
        )
    }
    try {
        database.rawQuery(sql, params?.toTypedArray()).use { cursor ->
            val columns = cursor.columnNames.toList()
            val rows = mutableListOf<JsonObject>()
            var truncated = false
            while (cursor.moveToNext()) {
                if (rows.size >= limit) {
                    truncated = true
                    break
                }
                rows += buildJsonObject {
                    columns.forEachIndexed { index, name ->
                        put(name, cursorValue(cursor, index))
                    }
                }
            }
            return buildJsonObject {
                put("columns", buildJsonArrayOfStrings(columns))
                putJsonArray("rows") { rows.forEach { add(it) } }
                put("rowCount", rows.size)
                put("truncated", truncated)
            }
        }
    } finally {
        runCatching { database.close() }
    }
}

private fun validateReadOnly(rawSql: String): String {
    val sql = rawSql.trim().removeSuffix(";").trim()
    if (sql.isEmpty()) {
        throw DebugCommandException("BAD_REQUEST", "SQL 不能为空", httpStatus = 400)
    }
    if (sql.contains(";")) {
        throw DebugCommandException(
            "BAD_REQUEST",
            "一次只允许一条 SQL",
            hint = "多条语句请分开调用",
            httpStatus = 400,
        )
    }
    val upper = sql.uppercase()
    val allowedStart = upper.startsWith("SELECT") ||
        upper.startsWith("WITH") ||
        upper.startsWith("EXPLAIN")
    if (!allowedStart) {
        throw DebugCommandException(
            "BAD_REQUEST",
            "只允许 SELECT/WITH/EXPLAIN",
            hint = "需要看 schema 用 sql.schema",
            httpStatus = 400,
        )
    }
    if (WRITE_KEYWORDS.containsMatchIn(upper)) {
        throw DebugCommandException(
            "BAD_REQUEST",
            "只读 SQL 里不能出现写关键字",
            httpStatus = 400,
        )
    }
    return sql
}

private fun cursorValue(cursor: Cursor, index: Int): JsonElement = when (cursor.getType(index)) {
    Cursor.FIELD_TYPE_NULL -> JsonNull
    Cursor.FIELD_TYPE_INTEGER -> kotlinx.serialization.json.JsonPrimitive(cursor.getLong(index))
    Cursor.FIELD_TYPE_FLOAT -> kotlinx.serialization.json.JsonPrimitive(cursor.getDouble(index))
    Cursor.FIELD_TYPE_STRING -> kotlinx.serialization.json.JsonPrimitive(cursor.getString(index))
    Cursor.FIELD_TYPE_BLOB -> {
        val bytes = cursor.getBlob(index)
        kotlinx.serialization.json.JsonPrimitive(
            "base64:" + Base64.encodeToString(bytes, Base64.NO_WRAP),
        )
    }
    else -> JsonNull
}

private fun buildJsonArrayOfStrings(values: List<String>): JsonArray =
    kotlinx.serialization.json.buildJsonArray { values.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }

private const val DB_NAME = "memi.db"
private val TABLE_NAME = Regex("[A-Za-z0-9_]+")
private val WRITE_KEYWORDS = Regex(
    "\\b(INSERT|UPDATE|DELETE|REPLACE|CREATE|DROP|ALTER|ATTACH|DETACH|VACUUM|REINDEX|TRUNCATE|BEGIN|COMMIT|ROLLBACK|SAVEPOINT|PRAGMA|ANALYZE)\\b",
)
