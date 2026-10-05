package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.SettleAgentChatTurnHandler.Forced
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.application.exception.AgentChatBusyException
import com.heymoa.agentchat.application.exception.AgentChatDispatchException
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatMetrics
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.net.SocketTimeoutException

/**
 * 질문 하나를 접수한다 — 검증 · 턴 행 · ai 에 `202` — 하고 턴 id 를 돌려준다.
 *
 * ai 호출이 실패해도 던지지 않는다. 턴 행은 이미 서 있으므로 실패로 굳혀야 화면이 스피너에서
 * 빠져나온다. 정산이 `turn_failed` 를 쓰고, 브라우저는 그것을 스트림의 첫 프레임으로 받는다.
 *
 * 하나만 던진다 — ai 가 턴을 시작하기 전에 거절한 것(자리 없음 429 `CAPACITY` · 내려가는 중 503 `DRAINING`).
 * 그때는 행을 지우고 `202` 대신 「잠시 뒤」를 돌려준다. 받아 놓고 실패로 알리면 사용자는 더 늦게, 더 모호한 실패를 본다.
 */
@Service
class SendAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val scopeAccessHandler: ScopeAccessHandler,
    private val startAgentChatTurnHandler: StartAgentChatTurnHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
    private val settleAgentChatTurnHandler: SettleAgentChatTurnHandler,
    private val streamWriter: AgentChatStreamWriter,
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
        // 소유권(404) · 범위 경계(400) · 도는 턴(409) 순서다. 턴 행이 서기 전에 끝난다.
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val scope = scopeAccessHandler.resolveWithin(chat.workspaceId, noteIds, projectIds)
        val turnId = startAgentChatTurnHandler.start(userId, chatId, message, scope)
        try {
            dispatchAgentChatHandler.start(chatId, chat.workspaceId, turnId, userId, message, scope)
        } catch (e: AgentChatAiBusyException) {
            // 지워야 대화가 풀린다(대화당 도는 턴 하나). 질문 행도 같이 가야 히스토리에 답 없는 질문이 안 남는다.
            // 못 지우면 굳혀서 푼다 — 그대로 두면 워치독이 걷을 때까지 그 대화에 새 질문이 409 다.
            runCatching { startAgentChatTurnHandler.discard(turnId) }.onFailure {
                // 삭제 실패로 실패 정산으로 넘어간다. 스택은 DB 예외라 붙이지 않는다.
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

                // 회로가 열리면 애스펙트가 메서드 앞에서 끊어서 클라이언트 예외가 아니라 이 타입이 온다.
                // 놓치면 upstream 장애가 재시도 불가(INTERNAL_ERROR)로 굳는다.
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
            // 시간 초과는 ai 가 받았는지 모르는 실패다. 받았다면 아무도 안 보는 턴이 자리를 쥐고 끝까지 돈다.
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
