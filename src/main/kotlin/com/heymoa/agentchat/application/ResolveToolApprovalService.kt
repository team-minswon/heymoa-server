package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ClaimedApproval
import org.springframework.stereotype.Service

/**
 * 승인 응답. **메시지 전송과 같은 모양이다** — 검증을 스트림 열기 **전에** 끝내고, 실행은
 * 컨트롤러가 던지고, 구독해 돌려준다. 헤더를 쓴 뒤에는 상태 코드로 못 알린다.
 *
 * 그래서 진입점이 둘이다([validateAndClaim] · [resume]). 이 예외를 넓히지 않는다 —
 * `RelayAgentChatMessageService` 가 같은 이유로 같은 모양이다.
 */
@Service
class ResolveToolApprovalService(
    private val toolApprovalResolutionHandler: ToolApprovalResolutionHandler,
    private val relayAgentChatMessageService: RelayAgentChatMessageService,
) {
    /**
     * ★ **스트림을 열기 전 게이트 넷.** 통과하면 claim 과 턴 되돌리기가 **한 트랜잭션**으로
     * 끝나 있고, 그 턴의 질문과 범위를 함께 돌려준다 — **본문에서 안 읽는다.**
     */
    fun validateAndClaim(userId: String, chatId: String, approvalId: String): ClaimedApproval =
        toolApprovalResolutionHandler.validateAndClaim(userId, chatId, approvalId)

    /**
     * 재개를 **같은 릴레이 함수**에 태운다. 도구 토큰 재조회와 현재 멤버십 재검증이 딸려온다 —
     * 갈라 짜면 둘을 두 번 쓰게 되고, 그 둘이 갈리는 순간이 곧 「죽은 토큰으로 실행」과
     * 「빠진 사람이 승인」이다.
     */
    fun resume(userId: String, chatId: String, approvalId: String, decision: String, claimed: ClaimedApproval) {
        relayAgentChatMessageService.relay(
            userId,
            chatId,
            claimed.turnId,
            claimed.message,
            claimed.scope,
            resumeApprovalId = approvalId,
            decision = decision,
        )
    }

    /** 재개할 자리가 없을 때만. **굳히면 답을 절반 받은 턴이 죽는다.** */
    fun releaseClaim(approvalId: String, turnId: String) =
        toolApprovalResolutionHandler.releaseClaim(approvalId, turnId)
}
