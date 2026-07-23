package com.heymoa.agentchat.application

import org.springframework.stereotype.Service

/**
 * 승인 응답: 검증 후 AI 재개 중계. 성공(204)해도 row는 건드리지 않는다 — 확정의 단일 출처는
 * 스트림 이벤트(tool_approval_resolved) tee다(이중 갱신 race 제거).
 */
@Service
class ResolveToolApprovalService(private val toolApprovalResolutionHandler: ToolApprovalResolutionHandler) {
    operator fun invoke(userId: String, chatId: String, approvalId: String, decision: String) {
        toolApprovalResolutionHandler.resolve(userId, chatId, approvalId, decision)
    }
}
