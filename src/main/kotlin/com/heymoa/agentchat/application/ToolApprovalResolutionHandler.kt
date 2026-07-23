package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.ai.AgentChatApprovalClient
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Component

/**
 * 승인 응답 조율: 존재·상태(404) → 입력자(403) → **재개 직전 현재 멤버십 재검증** → AI 재개 중계.
 * 승인은 스트림 밖 별도 HTTP 요청이라 승인 요청 생성 시점의 권한만 믿으면 그 사이 워크스페이스에서
 * 제외된 유저가 쓰기 도구를 승인할 수 있다(contracts/agent-chat-flow.md 승인 경계).
 */
@Component
class ToolApprovalResolutionHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val noteSharedChatRepository: NoteSharedChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val agentChatApprovalClient: AgentChatApprovalClient,
) {
    fun resolve(userId: String, chatId: String, approvalId: String, decision: String) {
        val approval = toolApprovalRepository.findById(approvalId)
        // 404 판정이 403보다 먼저다 — 존재하지 않는 approval에 403을 주면 존재가 새어 나간다.
        if (approval == null || approval.chatId != chatId || approval.status != ToolApprovalStatus.PENDING) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        if (approval.requestedByUserId != userId) {
            throw NotApprovalOwnerException("승인 입력자가 아닙니다: chatId=$chatId, approvalId=$approvalId")
        }
        requireCurrentAccess(userId, chatId)

        if (!agentChatApprovalClient.resolve(chatId, approvalId, decision)) {
            // AI가 모르는 approval(승인 대기 타임아웃 포함)은 재개될 수 없다 — EXPIRED로 정리하고 404.
            // detached 엔티티를 merge하면 동시 확정(resolved tee)을 덮어쓸 수 있어(lost update)
            // PENDING일 때만 전이하는 원자적 조건부 UPDATE를 쓴다.
            toolApprovalRepository.expireIfPending(approvalId)
            throw ApprovalNotFoundException("heymoa-ai에 승인 대기가 없습니다(만료): $approvalId")
        }
    }

    /**
     * chatId 하나로 개인·공유 두 종류를 구분한다 — 공유 챗 테이블에 있으면 노트 멤버십을,
     * 아니면 개인 챗의 소유권 + scope별 현재 멤버십을 확인한다(둘 다 아니면 개인 챗 404).
     */
    private fun requireCurrentAccess(userId: String, chatId: String) {
        val sharedChat = noteSharedChatRepository.findById(chatId)
        if (sharedChat != null) {
            noteAccessHandler.requireNoteMember(userId, sharedChat.noteId)
            return
        }
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
    }
}
