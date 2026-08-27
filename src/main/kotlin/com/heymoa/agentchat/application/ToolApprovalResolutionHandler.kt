package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ClaimedApproval
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.ToolApprovalStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 승인 게이트 넷과 claim·턴 되돌리기를 **한 트랜잭션**으로 묶는다. 재개 중계는 그 밖에서
 * 릴레이가 한다 — 외부 HTTP 를 트랜잭션 안에 넣으면 그 시간만큼 잡고 있게 된다.
 *
 * ```
 * 1) 있고 · 이 대화 것이고 · 아직 안 눌렸나   → 404
 * 2) 부른 사람인가                            → 403
 * 3) 지금도 멤버인가                          → 404
 * 4) 저 턴의 것인가                           → 404
 * ```
 *
 * **1이 2보다 먼저인 것이 요점이다** — 없는 승인에 403 을 주면 존재가 새어 나간다.
 * **3이 「지금도」인 것도 요점이다** — 승인은 스트림 밖 별도 요청이라 승인 요청과 클릭 사이에
 * 워크스페이스에서 빠진 사람이 쓰기 도구를 승인할 수 있다.
 */
@Component
class ToolApprovalResolutionHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val clock: Clock,
) {
    /**
     * 검증과 claim을 **한 트랜잭션** 안에서 끝낸다.
     *
     * 공유 회의 챗봇이 사라지면서 **회의 게이트가 통째로 없어졌다.** 예전에는 노트 행 락으로
     * 회의 종료와 직렬화해야 했는데, 이제 대화가 회의록에 안 매달리므로 지킬 대상이 없다 —
     * 남는 것은 워크스페이스 멤버십 하나이고 그것은 락 없이 읽어도 된다.
     */
    @Transactional
    fun validateAndClaim(userId: String, chatId: String, approvalId: String): ClaimedApproval {
        val approval = toolApprovalRepository.findById(approvalId)
        // 1) 있고 · 이 대화 것이고 · 아직 안 눌렸는가.
        // 404 판정이 403보다 먼저다 — 존재하지 않는 approval에 403을 주면 존재가 새어 나간다.
        // **상한 검사가 없다.** 만료를 안 두므로 오래된 카드도 그대로 눌린다 — 상한을 두면
        // 지난 카드가 「거절」로 기록되고 사용자는 아무것도 안 눌렀는데 거절한 것으로 남는다.
        if (approval == null || approval.chatId != chatId || approval.status != ToolApprovalStatus.PENDING) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        // 2) 부른 사람인가.
        if (approval.requestedByUserId != userId) {
            throw NotApprovalOwnerException("승인 입력자가 아닙니다: chatId=$chatId, approvalId=$approvalId")
        }
        // 3) **지금도** 멤버인가.
        requireCurrentAccess(userId, chatId)

        // 4) **저 턴의 것인가.** 좀비 카드를 막는 두 겹 중 첫째다 — 만료가 없어서 중지된 턴의
        //    PENDING 행은 상태만 보면 영원히 눌러도 되는 것처럼 보인다. `turn_id` 가 비어 있는
        //    옛 행도 여기서 걸린다: 되돌아갈 자리를 모르는 카드다.
        val turnId = approval.turnId
            ?: throw ApprovalNotFoundException("되돌아갈 턴이 없는 승인입니다: $approvalId")
        if (turnRepository.findLiveByChatId(chatId)?.id != turnId) {
            throw ApprovalNotFoundException("지금 도는 턴의 승인이 아닙니다: $approvalId")
        }

        // 위 검사는 읽은 스냅샷이다. 아무 락도 이 row를 지켜 주지 않으므로, 같은 조건을
        // 조건부 UPDATE로 다시 걸어 claim 하고 성공분만 재개한다. 더블 클릭이 여기서 배제된다.
        if (!toolApprovalRepository.claimForResolution(approvalId)) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        // 두 겹 중 둘째 — **「지금 승인 대기였을 때만」**. 없으면 이미 끝난 턴에 도구를 실행시킨다.
        // claim 과 **한 트랜잭션**이라 여기서 걸리면 claim 도 함께 롤백된다 —
        // 「승인은 소비됐는데 턴은 그대로」 같은 반쪽 상태가 안 남는다.
        if (!turnRepository.resumeFromApproval(turnId, clock.instant())) {
            throw ApprovalNotFoundException("승인 대기 중인 턴이 아닙니다: $approvalId")
        }

        // ★ **본문에서 질문과 범위를 안 읽는다.** 그 턴의 USER 행에서 다시 읽는다 — 브라우저가
        // 보낸 값을 믿으면 **승인 한 번으로 다른 질문·다른 범위를 실행시킬 수 있다.**
        val question = messageRepository.findUserMessageByTurnId(turnId)
            ?: throw ApprovalNotFoundException("그 턴의 질문을 찾을 수 없습니다: $approvalId")
        return ClaimedApproval(turnId, question.content, question.scope ?: emptyList(), approval.tool)
    }

    /**
     * 재개할 자리가 없어 되돌린다. **메시지 전송과 반대다** — 그쪽은 굳혀야 무한 스피너를
     * 면하지만 여기서 굳히면 **답을 절반 받은 턴이 죽는다.** 둘을 한 트랜잭션에 둔다.
     */
    @Transactional
    fun releaseClaim(approvalId: String, turnId: String) {
        toolApprovalRepository.releaseClaim(approvalId)
        turnRepository.backToApproval(turnId, clock.instant())
    }

    /**
     * 대화가 하나뿐이라 갈래도 하나다 — 소유권 + 현재 워크스페이스 멤버십.
     *
     * **승인 요청 시점의 권한을 안 믿는다.** 승인은 스트림 밖 별도 요청이라 그 사이에 유저가
     * 워크스페이스에서 빠질 수 있고, 그러면 남의 워크스페이스에 쓰기 도구를 실행시키게 된다.
     */
    private fun requireCurrentAccess(userId: String, chatId: String) {
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
    }
}
