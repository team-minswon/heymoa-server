package com.heymoa.agentchat.application

import org.springframework.stereotype.Service

/**
 * 승인 응답: [검증 + claim](한 트랜잭션·노트 락) → AI 재개 중계(트랜잭션 밖). 확정은 여기서 하지
 * 않는다 — 단일 출처는 스트림 이벤트(tool_approval_resolved) tee다(이중 갱신 race 제거).
 * 두 단계를 서비스에서 나눠 부르는 이유는 self-invocation이면 @Transactional 프록시가 안 걸리고,
 * 외부 HTTP 호출을 트랜잭션·노트 락 안에 넣으면 그 시간만큼 노트가 잠기기 때문이다.
 */
@Service
class ResolveToolApprovalService(private val toolApprovalResolutionHandler: ToolApprovalResolutionHandler) {
    operator fun invoke(userId: String, chatId: String, approvalId: String, decision: String) {
        toolApprovalResolutionHandler.validateAndClaim(userId, chatId, approvalId)
        toolApprovalResolutionHandler.relayDecision(chatId, approvalId, decision)
    }
}
