package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class NoteSharedChatResult(
    val chatId: String,
    val locked: Boolean,
    val lockedBy: String?,
    val pendingApproval: PendingToolApprovalResult?,
    val messages: List<NoteSharedChatMessageResult>,
)

/**
 * 승인 대기 중이면 관전자 표시용 정보 — "OO님이"는 lockedBy가 제공한다.
 * QueryDao가 바로 채우므로 필드가 동일한 별도 Projection을 두지 않는다.
 */
data class PendingToolApprovalResult @QueryProjection constructor(
    val approvalId: String,
    val tool: String,
    val summary: String?,
)

data class NoteSharedChatMessageResult(
    val messageId: String,
    val role: NoteSharedChatMessageRole,
    val authorName: String?,
    val content: String,
    val toolEvent: ToolEventResult?,
    val createdAt: Instant,
) {
    companion object {
        fun from(projection: NoteSharedChatMessageProjection): NoteSharedChatMessageResult =
            NoteSharedChatMessageResult(
                messageId = projection.messageId,
                role = projection.role,
                authorName = projection.authorName,
                content = projection.content,
                toolEvent = if (projection.role == NoteSharedChatMessageRole.TOOL) {
                    ToolEventResult(
                        // TOOL 메시지는 toolName 필수 — 도메인(NoteSharedChatMessage init)이 보장한다.
                        tool = requireNotNull(projection.toolName),
                        decision = projection.toolDecision,
                        status = projection.toolStatus,
                        url = projection.toolUrl,
                    )
                } else {
                    null
                },
                createdAt = projection.createdAt,
            )
    }
}
