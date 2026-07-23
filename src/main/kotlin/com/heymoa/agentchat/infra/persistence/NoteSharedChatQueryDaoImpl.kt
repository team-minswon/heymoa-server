package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.NoteSharedChatQueryDao
import com.heymoa.agentchat.application.dto.NoteSharedChatMessageProjection
import com.heymoa.agentchat.application.dto.PendingToolApprovalResult
import com.heymoa.agentchat.application.dto.QNoteSharedChatMessageProjection
import com.heymoa.agentchat.application.dto.QPendingToolApprovalResult
import com.heymoa.agentchat.domain.QNoteSharedChatMessage.Companion.noteSharedChatMessage
import com.heymoa.agentchat.domain.QToolApproval.Companion.toolApproval
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.user.domain.QUser.Companion.user
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Clock

@Repository
class NoteSharedChatQueryDaoImpl(private val queryFactory: JPAQueryFactory, private val clock: Clock) :
    NoteSharedChatQueryDao {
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
    // 대기 상한(300초)을 넘긴 PENDING은 제외한다 — 프로세스가 죽어 relay의 정리가 돌지 못한 row는
    // 스케줄러가 EXPIRED로 치울 때까지 PENDING인데, 재개할 스트림이 없어 승인해도 해소되지 않는다.
    // RESOLVING(승인 중계 진행 중)도 노출하지 않는다 — 승인을 누른 순간 카드가 사라지고 곧 resolved가
    // 와서 TOOL 메시지로 바뀌는 게 자연스럽다. 남겨 두면 이미 눌린 카드를 다시 누를 수 있게 된다.
    override fun findPendingApproval(chatId: String): PendingToolApprovalResult? = queryFactory
        .select(QPendingToolApprovalResult(toolApproval.id, toolApproval.tool, toolApproval.summary))
        .from(toolApproval)
        .where(
            toolApproval.chatId.eq(chatId),
            toolApproval.status.eq(ToolApprovalStatus.PENDING),
            toolApproval.createdAt.gt(clock.instant().minus(ToolApproval.WAIT_TIMEOUT)),
        )
        .orderBy(toolApproval.createdAt.desc(), toolApproval.id.desc())
        .limit(1)
        .fetchOne()
}
