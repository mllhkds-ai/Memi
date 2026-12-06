package com.memi.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.memi.data.db.MemiDatabase
import com.memi.domain.model.ChatMessage
import com.memi.domain.model.ChatSession
import com.memi.domain.model.Ids
import com.memi.domain.repository.ConversationRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class SqlConversationRepository(
    private val db: MemiDatabase,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ConversationRepository {

    override fun observeSessions(): Flow<List<ChatSession>> =
        db.chatQueries.sessions()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeMessages(sessionId: String): Flow<List<ChatMessage>> =
        db.chatQueries.messagesForSession(sessionId)
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override fun observeAllMessages(): Flow<List<ChatMessage>> =
        db.chatQueries.allMessages()
            .asFlow()
            .mapToList(dispatcher)
            .map { rows -> rows.map { it.toDomain() } }

    override suspend fun latestSession(): ChatSession? = withContext(dispatcher) {
        db.chatQueries.latestSession().executeAsOneOrNull()?.toDomain()
    }

    override suspend fun createSession(title: String, createdAt: Long): ChatSession =
        withContext(dispatcher) {
            val session = ChatSession(
                id = Ids.newId("s"),
                title = title,
                createdAt = createdAt,
                updatedAt = createdAt,
            )
            db.chatQueries.insertSession(
                id = session.id,
                title = session.title,
                created_at = session.createdAt,
                updated_at = session.updatedAt,
                consolidated_until = 0L,
            )
            session
        }

    override suspend fun appendMessage(message: ChatMessage) = withContext(dispatcher) {
        db.transaction {
            insert(message)
            db.chatQueries.updateSessionTimestamp(message.createdAt, message.sessionId)
        }
    }

    /**
     * 卡片状态回写：同 id 覆盖，不动会话时间戳，避免改一张旧卡把会话顶到列表最前。
     */
    override suspend fun updateMessage(message: ChatMessage) = withContext(dispatcher) {
        insert(message)
    }

    override suspend fun messageById(id: String): ChatMessage? = withContext(dispatcher) {
        db.chatQueries.messageById(id).executeAsOneOrNull()?.toDomain()
    }

    private fun insert(message: ChatMessage) {
        db.chatQueries.insertMessage(
            id = message.id,
            session_id = message.sessionId,
            role = message.role.name,
            content = message.content,
            created_at = message.createdAt,
            status = message.status.name,
            blocks_json = encodeBlocks(message.blocks),
            turn_id = message.turnId,
            burst_index = message.burstIndex.toLong(),
        )
    }

    override suspend fun renameSession(id: String, title: String) {
        withContext(dispatcher) { db.chatQueries.updateSessionTitle(title, id) }
    }

    override suspend fun messagesFor(sessionId: String, limit: Int): List<ChatMessage> =
        withContext(dispatcher) {
            db.chatQueries.recentMessages(sessionId, limit.toLong())
                .executeAsList()
                .map { it.toDomain() }
                .reversed()
        }

    override suspend fun messagesSince(sinceMillis: Long): List<ChatMessage> =
        withContext(dispatcher) {
            db.chatQueries.messagesSince(sinceMillis).executeAsList().map { it.toDomain() }
        }

    override suspend fun pendingMessages(sessionId: String): List<ChatMessage> =
        withContext(dispatcher) {
            db.chatQueries.pendingMessages(sessionId).executeAsList().map { it.toDomain() }
        }

    override suspend fun pendingTurnCount(sessionId: String): Int =
        withContext(dispatcher) {
            db.chatQueries.pendingTurnCount(sessionId).executeAsOne().toInt()
        }

    override suspend fun markConsolidatedUntil(sessionId: String, timestamp: Long) {
        withContext(dispatcher) { db.chatQueries.updateConsolidatedUntil(timestamp, sessionId) }
    }

    override suspend fun firstSessionAt(): Long? = withContext(dispatcher) {
        db.chatQueries.firstSessionAt().executeAsOneOrNull()
    }

    override suspend fun clearMessages() {
        withContext(dispatcher) { db.chatQueries.deleteAllMessages() }
    }

    override suspend fun clearAll() = withContext(dispatcher) {
        db.transaction {
            db.chatQueries.deleteAllMessages()
            db.chatQueries.deleteAllSessions()
        }
    }

    /**
     * 备份恢复：一次事务内整体替换。
     *
     * 不能用 createSession/appendMessage 拼：那两个接口会重新生成 id，
     * 而消息、图片路径、动作卡里的 sessionId 都指向备份里的原 id。
     */
    override suspend fun replaceAll(
        sessions: List<ChatSession>,
        messages: List<ChatMessage>,
    ) = withContext(dispatcher) {
        db.transaction {
            db.chatQueries.deleteAllMessages()
            db.chatQueries.deleteAllSessions()
            sessions.forEach { session ->
                db.chatQueries.insertSession(
                    id = session.id,
                    title = session.title,
                    created_at = session.createdAt,
                    updated_at = session.updatedAt,
                    consolidated_until = session.consolidatedUntil,
                )
            }
            messages.forEach { insert(it) }
        }
    }
}
