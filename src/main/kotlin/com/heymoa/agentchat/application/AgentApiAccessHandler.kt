package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentApprovalInvalidException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 에이전트 내부 경로의 가드. 내부 토큰만으로는 아무 사용자 이름이나 실을 수 있으므로, 읽기는 살아 있는 턴의
 * 주인인지, 쓰기는 그 사람이 승인한 지금 턴의 승인인지를 본다. 그리고 대상이 그 턴에 붙인 카드 범위 안인지를
 * [AgentScopeHandler] 로 본다. 대상 자원의 권한은 서비스가 본다.
 */
@Component
class AgentApiAccessHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatRepository: AgentChatRepository,
    private val agentChatTurnRepository: AgentChatTurnRepository,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val scopeHandler: AgentScopeHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 읽기: [turnId] 가 살아 있고, 그 대화의 주인이 [requestedBy] 이며, 지금도 워크스페이스 멤버다.
     * 없는 턴·끝난 턴·남의 턴은 같은 404 로 접는다 — 갈라 답하면 남의 턴이 있다는 사실이 샌다.
     * 그다음 대상([scope]·[scopeTargetId])이 그 턴의 카드 범위 안이다.
     */
    fun requireLiveTurnOwner(turnId: String?, requestedBy: String?, scope: AgentScopeTarget, scopeTargetId: String?) {
        val turn = turnId?.let(agentChatTurnRepository::findById) ?: rejectRead(turnId, requestedBy, "turn_not_found")
        if (turn.status !in AgentChatTurnStatus.LIVE) rejectRead(turnId, requestedBy, "turn_ended")
        val chat = agentChatRepository.findById(turn.chatId) ?: rejectRead(turnId, requestedBy, "turn_not_found")
        if (requestedBy == null || chat.userId != requestedBy) rejectRead(turnId, requestedBy, "not_owner")
        workspaceAccessHandler.requireMember(chat.workspaceId, requestedBy)
        scopeHandler.require(checkNotNull(turn.id), scope, scopeTargetId, write = false)
    }

    /**
     * 쓰기: spec 의 가드 1~4 를 순서대로 본다.
     *
     * 1. 승인이 있고 쓰기를 허락한다(`RESOLVING` + 승인 decision, 또는 `APPROVED`)
     * 2. 승인한 사람이 [requestedBy] 이고 지금도 그 대화의 워크스페이스 멤버다 — 멤버가 아니면 공개 경로와 같은 오류다
     * 3. 승인의 턴이 그 대화의 지금 살아 있는 턴이다
     * 4. 승인의 도구가 이 경로의 [operation] 과 짝이다. 인자가 승인 카드의 인자와 같은지는 비교하지 않는다
     * 5. 대상([scope]·[scopeTargetId])이 승인한 턴의 카드 범위 안이다. 요청 지문으로 승인을 묶기 전에 본다 — 범위 밖
     *    요청이 승인을 소모하면 같은 승인으로 오는 범위 안 요청이 거절된다. 항목별 일괄 쓰기는 `NONE` 을 넘기고 항목마다 본다
     *
     * 그리고 승인 하나는 요청 하나만 허락한다. 처음 실행되는 요청의 지문([requestHash])으로 승인을 묶고, 같은 승인으로 오는
     * 다른 요청(항목을 더하거나 바꾼 일괄 요청, 다른 대상)은 거절한다. 같은 요청의 재시도만 통과해 저장한 응답을 받는다.
     */
    fun requireApprovedWrite(
        approvalId: String?,
        requestedBy: String?,
        operation: AgentWriteOperation,
        requestHash: String,
        scope: AgentScopeTarget,
        scopeTargetId: String?,
    ): ToolApproval {
        val approval = approvalId?.let(toolApprovalRepository::findById)
            ?: reject(approvalId, requestedBy, "approval_not_found")
        if (!approval.approvedForWrite) reject(approvalId, requestedBy, "not_approved")
        if (requestedBy == null ||
            approval.requestedByUserId != requestedBy
        ) {
            reject(approvalId, requestedBy, "not_owner")
        }
        val chat = agentChatRepository.findById(approval.chatId) ?: reject(approvalId, requestedBy, "chat_not_found")
        workspaceAccessHandler.requireMember(chat.workspaceId, requestedBy)
        val turnId = approval.turnId ?: reject(approvalId, requestedBy, "turn_ended")
        if (turnId != agentChatTurnRepository.findLiveByChatId(approval.chatId)?.id) {
            reject(approvalId, requestedBy, "turn_ended")
        }
        if (approval.tool != operation.toolName) reject(approvalId, requestedBy, "tool_mismatch")
        scopeHandler.require(turnId, scope, scopeTargetId, write = true)
        if (!toolApprovalRepository.bindRequest(approval.id, requestHash)) {
            reject(approvalId, requestedBy, "request_mismatch")
        }
        return approval
    }

    private fun rejectRead(turnId: String?, requestedBy: String?, reason: String): Nothing {
        log.info("에이전트 읽기 거절: turnId={}, userId={}, reason={}", turnId, requestedBy, reason)
        throw AgentChatTurnNotFoundException()
    }

    private fun reject(approvalId: String?, requestedBy: String?, reason: String): Nothing {
        log.info("에이전트 쓰기 거절: approvalId={}, userId={}, reason={}", approvalId, requestedBy, reason)
        throw AgentApprovalInvalidException()
    }
}
