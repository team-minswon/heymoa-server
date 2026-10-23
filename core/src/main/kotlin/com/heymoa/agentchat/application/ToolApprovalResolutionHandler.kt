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

/**
 * 승인 게이트 넷과 claim·턴 되돌리기를 한 트랜잭션으로 묶는다. ai 재개 호출은 그 밖에서 한다 —
 * 외부 HTTP 를 트랜잭션 안에 넣으면 그 시간만큼 커넥션을 쥔다.
 *
 * ```
 * 1) 있고 · 이 대화 것이고 · 아직 안 눌렸나   → 404
 * 2) 부른 사람인가                            → 403
 * 3) 지금도 멤버인가                          → 404
 * 4) 저 턴의 것인가                           → 404
 * ```
 *
 * 1이 2보다 먼저인 것이 요점이다 — 없는 승인에 403 을 주면 존재가 새어 나간다.
 * 3이 「지금도」인 것도 요점이다 — 승인은 스트림 밖 별도 요청이라 승인 요청과 클릭 사이에
 * 워크스페이스에서 빠진 사람이 쓰기 도구를 승인할 수 있다.
 */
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
    /**
     * 검증과 claim을 한 트랜잭션 안에서 끝낸다. 대화는 회의록에 매달리지 않으므로 노트 행을 잠글
     * 필요가 없다 — 멤버십은 락 없이 읽는다.
     */
    @Transactional
    fun validateAndClaim(
        userId: String,
        chatId: String,
        approvalId: String,
        decision: ToolApprovalDecision,
    ): ClaimedApproval {
        val approval = toolApprovalRepository.findById(approvalId)
        // 1) 있고 · 이 대화 것이고 · 아직 안 눌렸는가. 2) 부른 사람인가.
        // 404 판정이 403보다 먼저다 — 존재하지 않는 approval에 403을 주면 존재가 새어 나간다.
        when (ToolApprovalGate.checkApproval(approval, chatId, userId)) {
            ToolApprovalGate.Verdict.NOT_FOUND ->
                throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")

            ToolApprovalGate.Verdict.NOT_OWNER ->
                throw NotApprovalOwnerException("승인 입력자가 아닙니다: chatId=$chatId, approvalId=$approvalId")

            ToolApprovalGate.Verdict.OK -> Unit
        }
        requireNotNull(approval)
        // 대화 → 승인·턴 순서다. 대화가 그 사이 지워졌으면 승인도 함께 사라졌다(APP-1409).
        if (!agentChatRepository.lockForKeyShare(chatId)) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        // 3) 지금도 멤버인가. 승인은 스트림 밖 별도 요청이라 그 사이 워크스페이스에서 빠졌을 수 있다.
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)

        // 4) 저 턴의 것인가. 중지된 턴의 PENDING 행(좀비 카드)을 막는 두 겹 중 첫째다.
        //    `turn_id` 가 비어 있는 옛 행도 여기서 걸린다: 되돌아갈 자리를 모르는 카드다.
        val approvalTurnId = approval.turnId
        val liveTurnId = approvalTurnId?.let { turnRepository.findLiveByChatId(chatId)?.id }
        val turnId = when (val verdict = ToolApprovalGate.checkTurn(approvalTurnId, liveTurnId)) {
            is ToolApprovalGate.TurnVerdict.Live -> verdict.turnId

            ToolApprovalGate.TurnVerdict.NoTurn ->
                throw ApprovalNotFoundException("되돌아갈 턴이 없는 승인입니다: $approvalId")

            ToolApprovalGate.TurnVerdict.NotLive ->
                throw ApprovalNotFoundException("지금 도는 턴의 승인이 아닙니다: $approvalId")
        }

        // 위 검사는 읽은 스냅샷이다. 아무 락도 이 row를 지켜 주지 않으므로, 같은 조건을
        // 조건부 UPDATE로 다시 걸어 claim 하고 성공분만 재개한다. 더블 클릭이 여기서 배제된다.
        if (!toolApprovalRepository.claimForResolution(approvalId, decision)) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        // 두 겹 중 둘째 — 「지금 승인 대기였을 때만」. 없으면 이미 끝난 턴에 도구를 실행시킨다.
        // claim 과 한 트랜잭션이라 여기서 걸리면 claim 도 함께 롤백된다 —
        // 「승인은 소비됐는데 턴은 그대로」 같은 반쪽 상태가 안 남는다.
        if (!turnRepository.resumeFromApproval(turnId, clock.instant())) {
            throw ApprovalNotFoundException("승인 대기 중인 턴이 아닙니다: $approvalId")
        }

        // 본문에서 질문과 범위를 안 읽는다. 그 턴의 USER 행에서 다시 읽는다 — 브라우저가
        // 보낸 값을 믿으면 승인 한 번으로 다른 질문·다른 범위를 실행시킬 수 있다.
        val question = messageRepository.findUserMessageByTurnId(turnId)
            ?: throw ApprovalNotFoundException("그 턴의 질문을 찾을 수 없습니다: $approvalId")
        // 승인 대기 → 진행. 롤백되면(위 거절) 나가지 않는다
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

    /**
     * 재개할 자리가 없어 되돌린다. 메시지 전송과 반대다 — 그쪽은 굳혀야 무한 스피너를
     * 면하지만 여기서 굳히면 답을 절반 받은 턴이 죽는다. 둘을 한 트랜잭션에 둔다.
     */
    @Transactional
    fun releaseClaim(approvalId: String, turnId: String, userId: String, workspaceId: String) {
        val chatId = turnRepository.findById(turnId)?.chatId ?: return
        if (!agentChatRepository.lockForKeyShare(chatId)) return
        toolApprovalRepository.releaseClaim(approvalId)
        turnRepository.backToApproval(turnId, clock.instant())
        hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, workspaceId))
    }
}
