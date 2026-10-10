package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatMessageApiRequest
import com.heymoa.agentchat.application.dto.ClaimedApproval
import com.heymoa.agentchat.application.dto.ResumeApprovalApiRequest
import com.heymoa.agentchat.application.exception.AgentChatAiBusyException
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.ToolApprovalDecision
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.infra.AgentChatTurnContextProperties
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * ai 에 턴 시작·승인 재개를 넘긴다. 범위는 요청마다 실린다 — 같은 대화에서 질문마다 범위가 다를 수 있다.
 *
 * 크리덴셜은 부를 때마다 새로 꺼낸다. 승인 대기에는 상한이 없어 턴을 열 때 꺼낸 토큰은 재개 때 죽어 있을 수 있다.
 *
 * ai 가 「자리 없음」이나 「내려가는 중」이면 한 번 더 보낸다. 앞단이 요청마다 태스크를 고르니 둘째는 다른
 * 태스크로 갈 수 있다. 둘 다 ai 가 턴을 시작하기 전에 낸 답이라 같은 `turnId` 로 다시 보내도 두 벌이 안 된다.
 */
@Component
class DispatchAgentChatHandler(
    private val agentChatAiClient: AgentChatAiPort,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val userNameHandler: UserNameHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val clock: Clock,
    private val messageRepository: AgentChatMessageRepository,
    private val turnContextProperties: AgentChatTurnContextProperties,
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
        val row = messageRepository.whenContextEnabled()?.findUserMessageByTurnId(turnId)
        val request = AgentChatMessageApiRequest(
            message = question,
            workspaceId = workspaceId,
            noteIds = scope.idsOf(ScopeRefKind.NOTE),
            projectIds = scope.idsOf(ScopeRefKind.PROJECT),
            requestedBy = userNameHandler.requireName(userId),
            requestedByUserId = userId,
            turnId = turnId,
            toolCredentials = credentials,
            noteStates = row?.noteStates,
            requestedAt = row?.createdAt?.let(::seoul),
        )
        val token = onceMoreIfBusy { agentChatAiClient.start(chatId, request) }
        recordHeartbeatToken(turnId, token, observedAt)
    }

    /** ai 가 1차에서 붙들어 둔 것이 없어서, 메시지 요청이 싣는 것을 전부 다시 싣는다. */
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
            requestedBy = userNameHandler.requireName(userId),
            requestedByUserId = userId,
            turnId = claimed.turnId,
            toolCredentials = credentials,
            noteStates = claimed.noteStates.whenContextEnabled(),
            requestedAt = claimed.requestedAt.whenContextEnabled()?.let(::seoul),
        )
        val token = onceMoreIfBusy { agentChatAiClient.resume(chatId, approvalId, request) }
        recordHeartbeatToken(claimed.turnId, token, observedAt)
    }

    private fun recordHeartbeatToken(turnId: String, token: String?, observedAt: Instant?) {
        if (token == null || observedAt == null) return
        // AI는 이미 접수했습니다. 지원 기록 실패는 legacy 창으로 돌아가며 실행을 허위 실패로 굳히지 않습니다.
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

    /** 턴 맥락(`noteStates`·`requestedAt`)은 전송 설정이 켜졌을 때만 싣습니다. 꺼지면 null 이라 키가 빠집니다. */
    private fun <T> T?.whenContextEnabled(): T? = takeIf { turnContextProperties.enabled }

    private fun seoul(at: Instant): String = at.atZone(SERVICE_ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun List<ScopeRef>.idsOf(kind: ScopeRefKind) = filter { it.kind == kind }.map { it.id }
}
