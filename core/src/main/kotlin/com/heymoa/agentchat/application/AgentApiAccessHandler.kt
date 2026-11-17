package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentApprovalInvalidException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class AgentApiAccessHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatRepository: AgentChatRepository,
    private val agentChatTurnRepository: AgentChatTurnRepository,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val scopeHandler: AgentScopeHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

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

data class AgentWriteGrant(val approvalId: String, val turnId: String, val workspaceId: String)
