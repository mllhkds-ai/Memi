package com.memi.data.vector

import android.content.Context
import android.util.Log
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.memi.domain.repository.MemoryVectorIndex
import com.memi.domain.repository.VectorIndexState
import com.memi.domain.repository.VectorIndexStatus
import com.memi.domain.repository.VectorMatch
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * sqlite-vec + AndroidX BundledSQLiteDriver 的端侧向量索引。
 *
 * - 原生扩展由 jniLibs 提供，addExtension 在打开连接时加载 vec0；
 * - 向量表与业务库分文件存放，故障时自动降级到词法召回；
 * - 维度或 embedding 模型变化时自动重建向量表。
 */
class SqliteVecVectorIndex(
    private val context: Context,
    private val dimension: Int,
    private val modelName: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : MemoryVectorIndex {

    private val _status = MutableStateFlow(
        VectorIndexStatus(
            state = VectorIndexState.INITIALIZING,
            backend = BACKEND,
            dimension = dimension,
        ),
    )
    override val status: StateFlow<VectorIndexStatus> = _status.asStateFlow()

    private val mutex = Mutex()
    private var connection: SQLiteConnection? = null
    private var attempted = false

    override suspend fun initialize(): Boolean = withContext(io) {
        mutex.withLock { ensureInitializedLocked() }
    }

    override suspend fun upsert(memoryId: String, vector: FloatArray): Boolean = withContext(io) {
        if (vector.size != dimension) {
            Log.w(TAG, "ignore vector with wrong dimension ${vector.size} != $dimension")
            return@withContext false
        }
        mutex.withLock {
            if (!ensureInitializedLocked()) return@withLock false
            val conn = connection ?: return@withLock false
            runCatching {
                val rowid = ensureMapping(conn, memoryId)
                deleteVector(conn, rowid)
                conn.prepare("INSERT INTO vec_memory(rowid, embedding) VALUES (?, ?)").use { statement ->
                    statement.bindLong(1, rowid)
                    statement.bindBlob(2, vector.toBlob())
                    statement.step()
                }
                true
            }.getOrElse { error ->
                Log.e(TAG, "upsert failed for $memoryId", error)
                false
            }
        }
    }

    override suspend fun remove(memoryId: String): Unit = withContext(io) {
        mutex.withLock {
            if (!ensureInitializedLocked()) return@withLock
            val conn = connection ?: return@withLock
            runCatching {
                val rowid = mappingRowId(conn, memoryId) ?: return@runCatching
                deleteVector(conn, rowid)
                conn.prepare("DELETE FROM vec_map WHERE rowid = ?").use { statement ->
                    statement.bindLong(1, rowid)
                    statement.step()
                }
            }.onFailure { Log.e(TAG, "remove failed for $memoryId", it) }
        }
    }

    override suspend fun search(query: FloatArray, limit: Int): List<VectorMatch> = withContext(io) {
        if (query.size != dimension || limit <= 0) return@withContext emptyList()
        mutex.withLock {
            if (!ensureInitializedLocked()) return@withLock emptyList()
            val conn = connection ?: return@withLock emptyList()
            runCatching {
                val matches = mutableListOf<VectorMatch>()
                conn.prepare(
                    "SELECT rowid, distance FROM vec_memory WHERE embedding MATCH ? AND k = ? ORDER BY distance",
                ).use { statement ->
                    statement.bindBlob(1, query.toBlob())
                    statement.bindLong(2, limit.toLong())
                    while (statement.step()) {
                        val rowid = statement.getLong(0)
                        val distance = statement.getDouble(1).toFloat()
                        val memoryId = mappingMemoryId(conn, rowid) ?: continue
                        matches += VectorMatch(memoryId, distance)
                    }
                }
                Log.d(TAG, "vector search -> ${matches.size} hits")
                matches
            }.getOrElse { error ->
                Log.e(TAG, "search failed", error)
                emptyList()
            }
        }
    }

    override suspend fun clear(): Unit = withContext(io) {
        mutex.withLock {
            if (!ensureInitializedLocked()) return@withLock
            val conn = connection ?: return@withLock
            runCatching {
                conn.execSQL("DELETE FROM vec_memory")
                conn.execSQL("DELETE FROM vec_map")
            }.onFailure { Log.e(TAG, "clear failed", it) }
        }
    }

    override suspend fun count(): Int = withContext(io) {
        mutex.withLock {
            if (!ensureInitializedLocked()) return@withLock 0
            val conn = connection ?: return@withLock 0
            runCatching {
                conn.prepare("SELECT COUNT(*) FROM vec_map").use { statement ->
                    if (statement.step()) statement.getLong(0).toInt() else 0
                }
            }.getOrDefault(0)
        }
    }

    private fun ensureInitializedLocked(): Boolean {
        if (attempted) return _status.value.state == VectorIndexState.READY
        attempted = true
        return try {
            val extension = File(context.applicationInfo.nativeLibraryDir, EXTENSION_LIB)
            check(extension.exists()) { "找不到原生扩展：${extension.absolutePath}" }

            val driver = BundledSQLiteDriver()
            driver.addExtension(extension.absolutePath, EXTENSION_ENTRY_POINT)
            Log.i(TAG, "loading sqlite-vec from ${extension.absolutePath}")

            val databaseFile = context.getDatabasePath(DATABASE_NAME)
            databaseFile.parentFile?.mkdirs()
            val conn = driver.open(databaseFile.absolutePath)
            conn.execSQL("CREATE TABLE IF NOT EXISTS vec_meta(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            conn.execSQL(
                "CREATE TABLE IF NOT EXISTS vec_map(" +
                    "rowid INTEGER PRIMARY KEY AUTOINCREMENT, memory_id TEXT NOT NULL UNIQUE)",
            )

            val previousDimension = readMeta(conn, META_DIMENSION)?.toIntOrNull()
            val previousModel = readMeta(conn, META_MODEL)
            if ((previousDimension != null && previousDimension != dimension) ||
                (previousModel != null && previousModel != modelName)
            ) {
                Log.w(
                    TAG,
                    "rebuilding vector table: dim $previousDimension -> $dimension, model $previousModel -> $modelName",
                )
                conn.execSQL("DROP TABLE IF EXISTS vec_memory")
                conn.execSQL("DELETE FROM vec_map")
                conn.execSQL("DELETE FROM vec_meta")
            }

            conn.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS vec_memory " +
                    "USING vec0(embedding float[$dimension] distance_metric=cosine)",
            )
            writeMeta(conn, META_DIMENSION, dimension.toString())
            writeMeta(conn, META_MODEL, modelName)
            writeMeta(conn, META_BACKEND, BACKEND)

            connection = conn
            _status.value = VectorIndexStatus(
                state = VectorIndexState.READY,
                backend = BACKEND,
                dimension = dimension,
                detail = "vec0 · cosine · $modelName",
            )
            Log.i(TAG, "sqlite-vec ready, dim=$dimension model=$modelName")
            true
        } catch (error: Throwable) {
            Log.e(TAG, "sqlite-vec unavailable, fallback to lexical recall", error)
            _status.value = VectorIndexStatus(
                state = VectorIndexState.UNAVAILABLE,
                backend = BACKEND,
                dimension = dimension,
                detail = error.message?.take(160),
            )
            false
        }
    }

    private fun ensureMapping(conn: SQLiteConnection, memoryId: String): Long {
        conn.prepare("INSERT OR IGNORE INTO vec_map(memory_id) VALUES (?)").use { statement ->
            statement.bindText(1, memoryId)
            statement.step()
        }
        return mappingRowId(conn, memoryId)
            ?: error("vec_map 写入失败：$memoryId")
    }

    private fun mappingRowId(conn: SQLiteConnection, memoryId: String): Long? =
        conn.prepare("SELECT rowid FROM vec_map WHERE memory_id = ?").use { statement ->
            statement.bindText(1, memoryId)
            if (statement.step()) statement.getLong(0) else null
        }

    private fun mappingMemoryId(conn: SQLiteConnection, rowid: Long): String? =
        conn.prepare("SELECT memory_id FROM vec_map WHERE rowid = ?").use { statement ->
            statement.bindLong(1, rowid)
            if (statement.step()) statement.getText(0) else null
        }

    private fun deleteVector(conn: SQLiteConnection, rowid: Long) {
        conn.prepare("DELETE FROM vec_memory WHERE rowid = ?").use { statement ->
            statement.bindLong(1, rowid)
            statement.step()
        }
    }

    private fun readMeta(conn: SQLiteConnection, key: String): String? =
        conn.prepare("SELECT value FROM vec_meta WHERE key = ?").use { statement ->
            statement.bindText(1, key)
            if (statement.step()) statement.getText(0) else null
        }

    private fun writeMeta(conn: SQLiteConnection, key: String, value: String) {
        conn.prepare("INSERT OR REPLACE INTO vec_meta(key, value) VALUES (?, ?)").use { statement ->
            statement.bindText(1, key)
            statement.bindText(2, value)
            statement.step()
        }
    }

    private fun FloatArray.toBlob(): ByteArray {
        val buffer = ByteBuffer.allocate(size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    private companion object {
        const val TAG = "MemiVector"
        const val BACKEND = "sqlite-vec v0.1.9"
        const val DATABASE_NAME = "memi_vec.db"
        const val EXTENSION_LIB = "libvec0.so"
        const val EXTENSION_ENTRY_POINT = "sqlite3_vec_init"
        const val META_DIMENSION = "dimension"
        const val META_MODEL = "embedding_model"
        const val META_BACKEND = "backend"
    }
}
