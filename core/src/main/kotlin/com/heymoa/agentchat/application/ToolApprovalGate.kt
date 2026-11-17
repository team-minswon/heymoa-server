package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus

object ToolApprovalGate {
    enum class Verdict { OK, NOT_FOUND, NOT_OWNER }

    sealed interface TurnVerdict {
        data class Live(val turnId: String) : TurnVerdict

        data object NoTurn : TurnVerdict

        data object NotLive : TurnVerdict
    }

    fun checkApproval(approval: ToolApproval?, chatId: String, userId: String): Verdict = when {
        approval == null || approval.chatId != chatId || approval.status != ToolApprovalStatus.PENDING ->
            Verdict.NOT_FOUND

        approval.requestedByUserId != userId -> Verdict.NOT_OWNER

        else -> Verdict.OK
    }

    fun checkTurn(approvalTurnId: String?, liveTurnId: String?): TurnVerdict = when {
        approvalTurnId == null -> TurnVerdict.NoTurn
        liveTurnId != approvalTurnId -> TurnVerdict.NotLive
        else -> TurnVerdict.Live(approvalTurnId)
    }
}
