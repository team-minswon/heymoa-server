package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.NoteSharedChatQueryDao
import com.heymoa.agentchat.application.dto.NoteSharedChatMessageProjection
import com.heymoa.agentchat.application.dto.QNoteSharedChatMessageProjection
import com.heymoa.agentchat.domain.QNoteSharedChatMessage.Companion.noteSharedChatMessage
import com.heymoa.user.domain.QUser.Companion.user
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class NoteSharedChatQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NoteSharedChatQueryDao {
    // ASSISTANT 메시지는 authorUserId가 없으므로 left join이어야 한다(inner join이면 사라진다).
    override fun findMessagesByChatId(chatId: String): List<NoteSharedChatMessageProjection> = queryFactory
        .select(
            QNoteSharedChatMessageProjection(
                noteSharedChatMessage.id,
                noteSharedChatMessage.role,
                user.name,
                noteSharedChatMessage.content,
                noteSharedChatMessage.toolName,
                noteSharedChatMessage.toolDecision,
                noteSharedChatMessage.toolStatus,
                noteSharedChatMessage.toolUrl,
                noteSharedChatMessage.createdAt,
            ),
        )
        .from(noteSharedChatMessage)
        .leftJoin(user).on(user.id.eq(noteSharedChatMessage.authorUserId))
        .where(noteSharedChatMessage.chatId.eq(chatId))
        .orderBy(noteSharedChatMessage.createdAt.asc(), noteSharedChatMessage.id.asc())
        .fetch()
}
