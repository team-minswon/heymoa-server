package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus

/**
 * 승인 게이트의 순수 판정. DB 를 부르는 멤버십 확인은 이 둘 사이에 끼므로 여기 없다 —
 * 호출 순서는 [ToolApprovalResolutionHandler.validateAndClaim] 이 정한다.
 */
object ToolApprovalGate {
    enum class Verdict { OK, NOT_FOUND, NOT_OWNER }

    sealed interface TurnVerdict {
        data class Live(val turnId: String) : TurnVerdict

        data object NoTurn : TurnVerdict

        data object NotLive : TurnVerdict
    }

    /** 404 가 403 보다 먼저다 — 없는 승인에 403 을 주면 존재가 새어 나간다. */
    fun checkApproval(approval: ToolApproval?, chatId: String, userId: String): Verdict = when {
        approval == null || approval.chatId != chatId || approval.status != ToolApprovalStatus.PENDING ->
            Verdict.NOT_FOUND

        approval.requestedByUserId != userId -> Verdict.NOT_OWNER

        else -> Verdict.OK
    }

    /** [approvalTurnId] 가 지금 도는 턴 [liveTurnId] 인가. 턴이 비어 있는 옛 승인은 되돌아갈 자리를 모른다. */
    fun checkTurn(approvalTurnId: String?, liveTurnId: String?): TurnVerdict = when {
        approvalTurnId == null -> TurnVerdict.NoTurn
        liveTurnId != approvalTurnId -> TurnVerdict.NotLive
        else -> TurnVerdict.Live(approvalTurnId)
    }
}
