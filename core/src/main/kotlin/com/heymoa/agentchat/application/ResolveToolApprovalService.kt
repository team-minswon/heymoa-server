package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.application.exception.AgentChatBusyException
import com.heymoa.agentchat.application.exception.AgentChatUpstreamRejectedException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.domain.ToolApprovalDecision
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 승인 카드에 답한다 — 게이트 넷 + claim → ai 에 재개 `202` — 하고 턴 id 를 돌려준다.
 *
 * ai 가 못 받으면 claim 을 되돌린다. 여기서 턴을 실패로 굳히면 답을 절반 받은 턴이 죽는다.
 * 카드는 살아 있고 사용자는 잠시 뒤 다시 누른다.
 */
@Service
class ResolveToolApprovalService(
    private val toolApprovalResolutionHandler: ToolApprovalResolutionHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
    private val metrics: AgentChatMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(userId: String, chatId: String, approvalId: String, decision: ToolApprovalDecision): String {
        val claimed = toolApprovalResolutionHandler.validateAndClaim(userId, chatId, approvalId, decision)
        try {
            dispatchAgentChatHandler.resume(chatId, approvalId, decision, userId, claimed)
        } catch (e: AgentChatUpstreamRejectedException) {
            toolApprovalResolutionHandler.releaseClaim(approvalId, claimed.turnId, userId, claimed.workspaceId)
            throw ApprovalNotFoundException("heymoa-ai 가 멈춰 선 자리가 이 승인이 아닙니다: $approvalId", e)
        } catch (e: AgentChatAiBusyException) {
            toolApprovalResolutionHandler.releaseClaim(approvalId, claimed.turnId, userId, claimed.workspaceId)
            metrics.sendRejected(AgentChatMetrics.REJECTED_AI_BUSY, metrics.trafficOf { claimed.workspaceId })
            throw AgentChatBusyException(e.retryAfterSeconds)
        } catch (e: Exception) {
            toolApprovalResolutionHandler.releaseClaim(approvalId, claimed.turnId, userId, claimed.workspaceId)
            // claim 은 되돌렸다. 던지는 예외는 전역 핸들러가 로그하고 여기는 승인 id 를 잇는 한 줄만 남긴다.
            log.warn(
                "승인 재개 전달 실패: chatId={}, approvalId={}, exception={}",
                chatId,
                approvalId,
                e.javaClass.simpleName,
            )
            throw e
        }
        return claimed.turnId
    }
}
