package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.application.exception.AgentChatBusyException
import com.heymoa.agentchat.application.exception.AgentChatDispatchException
import com.heymoa.agentchat.domain.TurnFailureCode
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.net.SocketTimeoutException

@Service
class SendAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val scopeAccessHandler: ScopeAccessHandler,
    private val startAgentChatTurnHandler: StartAgentChatTurnHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    private val streamWriter: AgentChatStreamWritePort,
    private val metrics: AgentChatMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(
        userId: String,
        chatId: String,
        message: String,
        noteIds: List<String>,
        projectIds: List<String>,
    ): String {
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val scope = scopeAccessHandler.resolveWithin(chat.workspaceId, noteIds, projectIds)
        val turnId = startAgentChatTurnHandler.start(userId, chatId, message, scope)
        try {
            dispatchAgentChatHandler.start(chatId, chat.workspaceId, turnId, userId, message, scope)
        } catch (e: AgentChatAiBusyException) {
            runCatching { startAgentChatTurnHandler.discard(turnId) }.onFailure {
                log.warn("턴 삭제 실패: chatId={}, turnId={}, exception={}", chatId, turnId, it.javaClass.simpleName)
                settleAgentChatTurnHandler.settle(
                    chatId,
                    turnId,
                    Settler.SEND,
                    Forced.Failed(TurnFailureCode.UPSTREAM_ERROR),
                )
                return turnId
            }
            metrics.sendRejected(AgentChatMetrics.REJECTED_AI_BUSY, metrics.trafficOf { chat.workspaceId })
            log.info("턴 접수 거절: chatId={}, turnId={}, reason=ai_busy", chatId, turnId)
            throw AgentChatBusyException(e.retryAfterSeconds)
        } catch (e: Exception) {
            val code = when (e) {
                is AgentChatDispatchException -> e.failureCode

                // 회로가 열리면 resilience4j 애스펙트가 메서드 앞에서 끊어 클라이언트 예외가 아니라 이 타입이 옵니다
                is CallNotPermittedException -> TurnFailureCode.UPSTREAM_ERROR

                else -> TurnFailureCode.INTERNAL_ERROR
            }
            log.warn(
                "agent 채팅 턴 시작 실패: chatId={}, turnId={}, code={}, exception={}",
                chatId,
                turnId,
                code,
                e.javaClass.simpleName,
            )
            settleAgentChatTurnHandler.settle(chatId, turnId, Settler.SEND, Forced.Failed(code))
            if (e.timedOut()) cancelOnAi(chatId, turnId)
        }
        return turnId
    }

    private fun Throwable.timedOut() = generateSequence(this) { it.cause }.any { it is SocketTimeoutException }

    private fun cancelOnAi(chatId: String, turnId: String) = runCatching { streamWriter.markCancelled(turnId) }
        .onFailure {
            log.warn(
                "취소 키 설정 실패: chatId={}, turnId={}, reason=send_timeout, exception={}",
                chatId,
                turnId,
                it.javaClass.simpleName,
            )
        }
}
