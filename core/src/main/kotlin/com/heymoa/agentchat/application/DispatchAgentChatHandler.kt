package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.application.dto.ClaimedApproval
import com.heymoa.agentchat.application.dto.ResumeApprovalApiRequest
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter

@Component
class DispatchAgentChatHandler(
    private val agentChatAiClient: AgentChatAiPort,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val memberNames: WorkspaceMemberNameHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val clock: Clock,
    private val messageRepository: AgentChatMessageRepository,
    private val chats: AgentChatRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun start(
        chatId: String,
        workspaceId: String,
        turnId: String,
        userId: String,
        question: String,
        scope: List<ScopeRef>,
    ) {
        val observedAt = turnRepository.findById(turnId)?.updatedAt
        val credentials = toolCredentialsHandler.buildForWorkspace(workspaceId).credentials
        val row = messageRepository.findUserMessageByTurnId(turnId)
        val request = AgentChatMessageApiRequest(
            message = question,
            workspaceId = workspaceId,
            noteIds = scope.idsOf(ScopeRefKind.NOTE),
            projectIds = scope.idsOf(ScopeRefKind.PROJECT),
            requestedBy = memberNames.requireName(workspaceId, userId),
            requestedByUserId = userId,
            language = languageOf(chatId),
            turnId = turnId,
            toolCredentials = credentials,
            noteStates = row?.noteStates,
            requestedAt = row?.createdAt?.let(::seoul),
        )
        val token = onceMoreIfBusy { agentChatAiClient.start(chatId, request) }
        recordHeartbeatToken(turnId, token, observedAt)
    }

    fun resume(
        chatId: String,
        approvalId: String,
        decision: ToolApprovalDecision,
        userId: String,
        claimed: ClaimedApproval,
    ) {
        val observedAt = turnRepository.findById(claimed.turnId)?.updatedAt
        val credentials = toolCredentialsHandler.buildForWorkspace(claimed.workspaceId).credentials
        val request = ResumeApprovalApiRequest(
            decision = decision.name,
            message = claimed.message,
            workspaceId = claimed.workspaceId,
            noteIds = claimed.scope.idsOf(ScopeRefKind.NOTE),
            projectIds = claimed.scope.idsOf(ScopeRefKind.PROJECT),
            requestedBy = memberNames.requireName(claimed.workspaceId, userId),
            requestedByUserId = userId,
            language = languageOf(chatId),
            turnId = claimed.turnId,
            toolCredentials = credentials,
            noteStates = claimed.noteStates,
            requestedAt = claimed.requestedAt?.let(::seoul),
        )
        val token = onceMoreIfBusy { agentChatAiClient.resume(chatId, approvalId, request) }
        recordHeartbeatToken(claimed.turnId, token, observedAt)
    }

    private fun recordHeartbeatToken(turnId: String, token: String?, observedAt: Instant?) {
        if (token == null || observedAt == null) return
        runCatching { turnRepository.recordHeartbeatToken(turnId, token, observedAt, clock.instant()) }
            .onFailure {
                log.warn("AI 생존 지원 기록 실패: turnId={}, exception={}", turnId, it.javaClass.simpleName)
            }
    }

    private fun onceMoreIfBusy(call: () -> String?) = try {
        call()
    } catch (_: AgentChatAiBusyException) {
        call()
    }

    private fun languageOf(chatId: String) = chats.findById(chatId)?.language?.code ?: "ko"

    private fun seoul(at: Instant): String = at.atZone(SERVICE_ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun List<ScopeRef>.idsOf(kind: ScopeRefKind) = filter { it.kind == kind }.map { it.id }
}
