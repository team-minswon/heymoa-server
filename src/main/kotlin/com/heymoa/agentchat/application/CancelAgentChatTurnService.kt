package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 「중지」. **연결을 끊는 것과 그만두는 것을 가른다** — 둘이 같은 신호이면 와이파이가 끊긴 것과
 * 사용자가 멈춘 것을 구별할 방법이 없다.
 *
 * **`DELETE`로 쓰지 않는다.** 턴 행은 `CANCELLED`로 **남고** `lastTurn`이 그것을 읽는다 —
 * 지웠다고 말하는 것은 거짓말이다. 이 저장소는 상태 전이를 마지막 세그먼트에 적는다.
 *
 * **멱등이다.** 이미 끝난 턴에 눌러도 성공으로 답한다. 답이 막 끝난 순간에 누른 것은 경합이지
 * 오류라, 오류로 내면 화면이 「중지가 실패했다」를 그려야 한다.
 */
@Service
class CancelAgentChatTurnService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val eventBuffer: AgentChatEventBuffer,
    private val seqAllocator: AgentChatSeqAllocator,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(userId: String, chatId: String, turnId: String) {
        // 소유권 판정이 **먼저**다. 뒤집으면 남의 대화의 턴 존재가 404 와 다른 응답으로 샌다.
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)

        val turn = turnRepository.findById(turnId)
        // **대화 없음으로 안 접는다.** 접으면 화면이 대화를 통째로 다시 연다 — 대화는 멀쩡하고
        // 턴 id 만 낡은 것이다. 소유권을 이미 봤으므로 여기서 존재가 새지 않는다.
        if (turn == null || turn.chatId != chatId) throw AgentChatTurnNotFoundException()

        // **굳힌 뒤에 쏜다.** 순서가 뒤집히면 릴레이가 먼저 굳힌 경우 실패와 취소가 둘 다 뜨고,
        // 굳히기가 롤백돼도 이벤트는 이미 나가 있다.
        if (!turnRepository.settle(turnId, AgentChatTurnStatus.CANCELLED, null, clock.instant())) {
            // 0행 = 남이 먼저 굳혔다. 그쪽이 자기 프레임을 이미 쐈으므로 여기서는 아무것도 안 쏜다.
            log.info("이미 확정된 턴에 중지가 들어왔습니다: chatId={}, turnId={}", chatId, turnId)
            return
        }
        eventBuffer.publish(
            AgentChatEvent(chatId, seqAllocator.next(chatId), EVENT_TURN_CANCELLED, """{"turnId":"$turnId"}"""),
        )
    }

    companion object {
        /**
         * **취소 요청만 쏜다.** 릴레이는 취소를 알아채고 스스로 나갈 뿐 이 이벤트를 안 쏜다 —
         * 그러면 두 벌이 된다.
         */
        private const val EVENT_TURN_CANCELLED = "turn_cancelled"
    }
}
