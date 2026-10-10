package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentApprovalInvalidException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 에이전트 내부 경로의 가드. 내부 토큰만으로는 아무 사용자 이름이나 실을 수 있으므로, 읽기는 살아 있는 턴의
 * 주인인지, 쓰기는 그 사람이 승인한 지금 턴의 승인인지를 봅니다. 그리고 대상이 그 대화의 워크스페이스 안이고 그 턴에 붙인
 * 카드 범위 안인지를 [AgentScopeHandler] 로 봅니다. 대상 자원의 권한은 서비스가 봅니다.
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
     * 읽기: [turnId] 가 살아 있고, 그 대화의 주인이 [requestedBy] 이며, 지금도 워크스페이스 멤버인지 봅니다.
     * 없는 턴·끝난 턴·남의 턴은 같은 404 로 접습니다 — 갈라 답하면 남의 턴이 있다는 사실이 샙니다.
     * 그다음 대상([scope]·[scopeTargetId])이 그 대화의 워크스페이스 안이고 그 턴의 카드 범위 안인지 봅니다.
     */
    fun requireLiveTurnOwner(turnId: String?, requestedBy: String?, scope: AgentScopeTarget, scopeTargetId: String?) {
        val turn = turnId?.let(agentChatTurnRepository::findById)
            ?: rejectRead(turnId, requestedBy, RejectReason.TURN_NOT_FOUND)
        if (turn.status !in AgentChatTurnStatus.LIVE) rejectRead(turnId, requestedBy, RejectReason.TURN_ENDED)
        val chat = agentChatRepository.findById(turn.chatId)
            ?: rejectRead(turnId, requestedBy, RejectReason.TURN_NOT_FOUND)
        if (requestedBy == null || chat.userId != requestedBy) rejectRead(turnId, requestedBy, RejectReason.NOT_OWNER)
        workspaceAccessHandler.requireMember(chat.workspaceId, requestedBy)
        scopeHandler.require(checkNotNull(turn.id), chat.workspaceId, scope, scopeTargetId, write = false)
    }

    /**
     * 쓰기: 가드 1~5 를 순서대로 봅니다.
     *
     * 1. 승인이 있고 쓰기를 허락합니다(`RESOLVING` + 승인 decision, 또는 `APPROVED`)
     * 2. 승인한 사람이 [requestedBy] 이고 지금도 그 대화의 워크스페이스 멤버입니다 — 멤버가 아니면 공개 경로와 같은 오류입니다
     * 3. 승인의 턴이 그 대화의 지금 살아 있는 턴입니다
     * 4. 승인의 도구가 이 경로의 [operation] 과 짝입니다. 인자가 승인 카드의 인자와 같은지는 비교하지 않습니다
     * 5. 대상([scope]·[scopeTargetId])이 그 대화의 워크스페이스 안이고 승인한 턴의 카드 범위 안입니다. 요청 지문으로 승인을
     *    묶기 전에 봅니다 — 범위 밖 요청이 승인을 소모하면 같은 승인으로 오는 범위 안 요청이 거절됩니다. 항목별 일괄 쓰기는 경로의
     *    워크스페이스(없으면 `NONE`)만 넘기고 항목은 항목마다 봅니다
     *
     * 그리고 승인 하나는 요청 하나만 허락합니다. 처음 실행되는 요청의 지문([requestHash])으로 승인을 묶고, 같은 승인으로 오는
     * 다른 요청(항목을 더하거나 바꾼 일괄 요청, 다른 대상)은 거절합니다. 같은 요청의 재시도만 통과해 저장한 응답을 받습니다.
     */
    fun requireApprovedWrite(
        approvalId: String?,
        requestedBy: String?,
        operation: AgentWriteOperation,
        requestHash: String,
        scope: AgentScopeTarget,
        scopeTargetId: String?,
    ): AgentWriteGrant {
        val approval = approvalId?.let(toolApprovalRepository::findById)
            ?: reject(approvalId, requestedBy, RejectReason.APPROVAL_NOT_FOUND)
        if (!approval.approvedForWrite) reject(approvalId, requestedBy, RejectReason.NOT_APPROVED)
        if (requestedBy == null || approval.requestedByUserId != requestedBy) {
            reject(approvalId, requestedBy, RejectReason.NOT_OWNER)
        }
        val chat = agentChatRepository.findById(approval.chatId)
            ?: reject(approvalId, requestedBy, RejectReason.CHAT_NOT_FOUND)
        workspaceAccessHandler.requireMember(chat.workspaceId, requestedBy)
        val turnId = approval.turnId ?: reject(approvalId, requestedBy, RejectReason.TURN_ENDED)
        if (turnId != agentChatTurnRepository.findLiveByChatId(approval.chatId)?.id) {
            reject(approvalId, requestedBy, RejectReason.TURN_ENDED)
        }
        if (approval.tool != operation.toolName) reject(approvalId, requestedBy, RejectReason.TOOL_MISMATCH)
        scopeHandler.require(turnId, chat.workspaceId, scope, scopeTargetId, write = true)
        if (!toolApprovalRepository.bindRequest(approval.id, requestHash)) {
            reject(approvalId, requestedBy, RejectReason.REQUEST_MISMATCH)
        }
        return AgentWriteGrant(approval.id, turnId, chat.workspaceId)
    }

    private fun rejectRead(turnId: String?, requestedBy: String?, reason: RejectReason): Nothing {
        log.info("에이전트 읽기 거절: turnId={}, userId={}, reason={}", turnId, requestedBy, reason.code)
        throw AgentChatTurnNotFoundException()
    }

    private fun reject(approvalId: String?, requestedBy: String?, reason: RejectReason): Nothing {
        log.info("에이전트 쓰기 거절: approvalId={}, userId={}, reason={}", approvalId, requestedBy, reason.code)
        throw AgentApprovalInvalidException()
    }

    /** 가드 거절 로그의 `reason` 값입니다. 로그에는 소문자 이름(`turn_not_found`)으로 남습니다. */
    private enum class RejectReason {
        TURN_NOT_FOUND,
        TURN_ENDED,
        NOT_OWNER,
        CHAT_NOT_FOUND,
        APPROVAL_NOT_FOUND,
        NOT_APPROVED,
        TOOL_MISMATCH,
        REQUEST_MISMATCH,
        ;

        val code: String get() = name.lowercase()
    }
}

/** 가드를 지난 쓰기입니다. 항목별 쓰기가 항목마다 같은 대화 워크스페이스·턴으로 판정합니다. */
data class AgentWriteGrant(val approvalId: String, val turnId: String, val workspaceId: String)
