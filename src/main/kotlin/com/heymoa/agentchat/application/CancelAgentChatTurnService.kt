package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 「중지」. 정산(취소)이 부분 답을 남기고 `turn_cancelled` 를 쓴다. 여기서 더하는 것은 ai 가 보는 취소 키 하나다.
 *
 * 멱등이다. 이미 끝난 턴에 눌러도 성공이다 — 답이 막 끝난 순간에 누른 것은 경합이지 오류가 아니다.
 * `DELETE` 로 쓰지 않는다. 턴 행은 `CANCELLED` 로 남고 `lastTurn` 이 그것을 읽는다.
 */
@Service
class CancelAgentChatTurnService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    private val writer: AgentChatStreamWriter,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(userId: String, chatId: String, turnId: String) {
        // 소유권 판정이 먼저다. 뒤집으면 남의 대화의 턴 존재가 404 와 다른 응답으로 샌다.
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val turn = turnRepository.findById(turnId)
        if (turn == null || turn.chatId != chatId) throw AgentChatTurnNotFoundException()

        if (!settleAgentChatTurnHandler.settle(chatId, turnId, Settler.STOP, Forced.Cancelled)) {
            log.info("턴 중지 무시: chatId={}, turnId={}, reason=already_settled", chatId, turnId)
            return
        }
        // 정산이 커밋된 뒤다. 실패해도 DB 는 굳었고 리더는 turn_cancelled 로 닫힌다 — ai 만 몇 프레임 더 쓴다.
        runCatching { writer.markCancelled(turnId) }
            .onFailure {
                log.warn(
                    "취소 키 설정 실패: chatId={}, turnId={}, reason=user_cancel, exception={}",
                    chatId,
                    turnId,
                    it.javaClass.simpleName,
                )
            }
    }
}
