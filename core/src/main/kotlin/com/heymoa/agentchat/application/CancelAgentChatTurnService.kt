package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class CancelAgentChatTurnService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    private val writer: AgentChatStreamWritePort,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(userId: String, chatId: String, turnId: String) {
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val turn = turnRepository.findById(turnId)
        if (turn == null || turn.chatId != chatId) throw AgentChatTurnNotFoundException()

        if (!settleAgentChatTurnHandler.settle(chatId, turnId, Settler.STOP, Forced.Cancelled)) {
            log.info("턴 중지 무시: chatId={}, turnId={}, reason=already_settled", chatId, turnId)
            return
        }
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
