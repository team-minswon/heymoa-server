package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.ai.AgentChatApprovalClient
import org.springframework.stereotype.Service

/**
 * 승인 응답: 검증 후 AI 재개 중계. 성공(204)해도 row는 건드리지 않는다 — 확정의 단일 출처는
 * 스트림 이벤트(tool_approval_resolved) tee다(이중 갱신 race 제거).
 */
@Service
class ResolveToolApprovalService(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatApprovalClient: AgentChatApprovalClient,
) {
    operator fun invoke(userId: String, chatId: String, approvalId: String, decision: String) {
        val approval = toolApprovalRepository.findById(approvalId)
        // 404 판정이 403보다 먼저다 — 존재하지 않는 approval에 403을 주면 존재가 새어 나간다.
        if (approval == null || approval.chatId != chatId || approval.status != ToolApprovalStatus.PENDING) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        if (approval.requestedByUserId != userId) {
            throw NotApprovalOwnerException("승인 입력자가 아닙니다: chatId=$chatId, approvalId=$approvalId")
        }
        if (!agentChatApprovalClient.resolve(chatId, approvalId, decision)) {
            // AI가 모르는 approval(승인 대기 타임아웃 포함)은 재개될 수 없다 — EXPIRED로 정리하고 404.
            // detached 엔티티를 merge하면 동시 확정(resolved tee)을 덮어쓸 수 있어(lost update)
            // PENDING일 때만 전이하는 원자적 조건부 UPDATE를 쓴다.
            toolApprovalRepository.expireIfPending(approvalId)
            throw ApprovalNotFoundException("heymoa-ai에 승인 대기가 없습니다(만료): $approvalId")
        }
    }
}
