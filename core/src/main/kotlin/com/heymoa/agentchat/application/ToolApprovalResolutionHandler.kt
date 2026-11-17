package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ClaimedApproval
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class ToolApprovalResolutionHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val agentChatRepository: AgentChatRepository,
    private val turnRepository: AgentChatTurnRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val clock: Clock,
    private val hints: UserEventHints,
) {
    @Transactional
    fun validateAndClaim(
        userId: String,
        chatId: String,
        approvalId: String,
        decision: ToolApprovalDecision,
    ): ClaimedApproval {
        val approval = toolApprovalRepository.findById(approvalId)
        when (ToolApprovalGate.checkApproval(approval, chatId, userId)) {
            ToolApprovalGate.Verdict.NOT_FOUND ->
                throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")

            ToolApprovalGate.Verdict.NOT_OWNER ->
                throw NotApprovalOwnerException("승인 입력자가 아닙니다: chatId=$chatId, approvalId=$approvalId")

            ToolApprovalGate.Verdict.OK -> Unit
        }
        requireNotNull(approval)
        if (!agentChatRepository.lockForKeyShare(chatId)) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)

        val approvalTurnId = approval.turnId
        val liveTurnId = approvalTurnId?.let { turnRepository.findLiveByChatId(chatId)?.id }
        val turnId = when (val verdict = ToolApprovalGate.checkTurn(approvalTurnId, liveTurnId)) {
            is ToolApprovalGate.TurnVerdict.Live -> verdict.turnId

            ToolApprovalGate.TurnVerdict.NoTurn ->
                throw ApprovalNotFoundException("되돌아갈 턴이 없는 승인입니다: $approvalId")

            ToolApprovalGate.TurnVerdict.NotLive ->
                throw ApprovalNotFoundException("지금 도는 턴의 승인이 아닙니다: $approvalId")
        }

        if (!toolApprovalRepository.claimForResolution(approvalId, decision)) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        if (!turnRepository.resumeFromApproval(turnId, clock.instant())) {
            throw ApprovalNotFoundException("승인 대기 중인 턴이 아닙니다: $approvalId")
        }

        val question = messageRepository.findUserMessageByTurnId(turnId)
            ?: throw ApprovalNotFoundException("그 턴의 질문을 찾을 수 없습니다: $approvalId")
        hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, chat.workspaceId))
        return ClaimedApproval(
            turnId,
            chat.workspaceId,
            question.content,
            question.scope ?: emptyList(),
            question.noteStates,
            question.createdAt,
        )
    }

    @Transactional
    fun releaseClaim(approvalId: String, turnId: String, userId: String, workspaceId: String) {
        val chatId = turnRepository.findById(turnId)?.chatId ?: return
        if (!agentChatRepository.lockForKeyShare(chatId)) return
        toolApprovalRepository.releaseClaim(approvalId)
        turnRepository.backToApproval(turnId, clock.instant())
        hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, workspaceId))
    }
}
