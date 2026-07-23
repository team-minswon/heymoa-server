package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.NoteSharedChatQueryDao
import com.heymoa.agentchat.application.dto.NoteSharedChatMessageProjection
import com.heymoa.agentchat.application.dto.PendingToolApprovalResult
import com.heymoa.agentchat.application.dto.QNoteSharedChatMessageProjection
import com.heymoa.agentchat.application.dto.QPendingToolApprovalResult
import com.heymoa.agentchat.domain.QNoteSharedChatMessage.Companion.noteSharedChatMessage
import com.heymoa.agentchat.domain.QToolApproval.Companion.toolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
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

    // 정상 흐름에선 PENDING이 동시에 1건이지만 방어적으로 최신 1건만 가져온다.
    // createdAt 동률에도 결정적으로 고르도록 id를 보조 정렬로 쓴다(표시 전용이지만 폴링 간 흔들림 방지).
    override fun findPendingApproval(chatId: String): PendingToolApprovalResult? = queryFactory
        .select(QPendingToolApprovalResult(toolApproval.id, toolApproval.tool, toolApproval.summary))
        .from(toolApproval)
        .where(toolApproval.chatId.eq(chatId), toolApproval.status.eq(ToolApprovalStatus.PENDING))
        .orderBy(toolApproval.createdAt.desc(), toolApproval.id.desc())
        .limit(1)
        .fetchOne()
}
