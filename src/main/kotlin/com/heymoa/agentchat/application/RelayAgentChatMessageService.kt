package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.infra.AgentChatMetrics
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Duration

/**
 * agent 채팅 메시지 중계: 소유·멤버십 검증 → 크리덴셜 → 유저 메시지 tee → AI SSE passthrough →
 * 정상 종료 시 assistant tee. 검증·크리덴셜이 tee보다 먼저다(탈퇴자 메시지가 히스토리에 남지 않게).
 */
@Service
class RelayAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val userNameHandler: UserNameHandler,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
    private val scopeAccessHandler: ScopeAccessHandler,
    private val metrics: AgentChatMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * ★ **스트림을 열기 전 fail-fast.** 소유권 + 현재 멤버십 + **범위 경계**를 여기서 본다.
     *
     * 헤더를 쓴 뒤에는 상태 코드로 못 알린다 — 남의 회의록을 물어봐도 반쯤 열린 SSE 로
     * 답하게 된다. 그래서 이 검사가 [relay] 밖에 따로 서 있다.
     *
     * 통과하면 **제목까지 채운** 범위를 돌려준다. 턴이 제목을 다시 안 당긴다.
     */
    fun requireOwnedChatWithScope(
        userId: String,
        chatId: String,
        noteIds: List<String>,
        projectIds: List<String>,
    ): List<ScopeRef> {
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        return scopeAccessHandler.resolveWithin(chat.workspaceId, noteIds, projectIds)
    }

    fun relay(
        userId: String,
        chatId: String,
        message: String,
        scope: List<ScopeRef>,
        isCancelled: () -> Boolean = { false },
        onEvent: (String, String) -> Unit,
    ) {
        // 이 스트림이 등록한 승인만 만료 대상이다 — 같은 챗에 동시 스트림이 가능하므로(공유와 달리 잠금
        // 없음) chatId 전체를 만료시키면 다른 활성 스트림의 승인까지 죽는다.
        val registeredApprovalIds = mutableSetOf<String>()
        val startedAt = System.nanoTime()
        var eventCount = 0
        // 기본값을 실패로 둔다. 성공 경로가 끝까지 갔을 때만 덮어쓰므로, 중간 어디서 예외가
        // 나든 finally가 그것을 실패로 기록한다 — 잊어서 성공으로 남는 경로가 없다.
        var outcome = AgentChatMetrics.OUTCOME_FAILED
        var failure: Exception? = null
        try {
            val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
            val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
            val requestedBy = userNameHandler.requireName(userId)
            // **이 질문에 붙인 범위를 USER 행에 굳힌다.** 히스토리가 「그때 무엇을 붙였나」를
            // 그대로 들고 있어야 지난 질문의 칩이 그려진다.
            appendAgentChatMessageHandler.appendUser(chatId, message, scope)

            // 스트림 스코프 toolCallId→tool 맵. tool_call_result는 toolCallId로만 시작 이벤트와
            // 짝을 이루므로(tool_call_start 또는 tool_approval_request) result tee의 toolName은
            // 이 맵에서 조회한다 — approval row의 "최신 1건" 추정은 조회 도구·다중 도구에서 틀린다.
            val toolCallIdToTool = mutableMapOf<String, String>()
            var terminalEvent: Pair<String, String>? = null
            val finalContent = dispatchAgentChatHandler.stream(
                chatId,
                chat.workspaceId,
                scope,
                requestedBy,
                message,
                credentials.credentials,
                // 취소 확인은 SSE 입력 행마다 한다 — 승인 대기 중에는 이름 있는 이벤트가 없고
                // keepalive comment만 흐르므로 onEvent에만 걸면 끊긴 연결을 영영 감지하지 못한다.
                onLine = {
                    if (isCancelled()) {
                        // **취소 판정은 여기서만 한다.** finally에서 isCancelled()를 다시 읽으면 그것은
                        // "지금 연결이 끊겼나"이지 "왜 멈췄나"가 아니다 — upstream 실패로 emitter가
                        // 에러로 닫히는 경합에서 진짜 실패가 취소로 둔갑하고, 그러면 그 실패가
                        // 로그에서도 지표에서도 사라진다.
                        outcome = AgentChatMetrics.OUTCOME_CANCELLED
                        throw AgentChatStreamException("클라이언트 연결이 종료되었습니다.")
                    }
                },
            ) { name, data ->
                eventCount++
                if (name in ToolApprovalEventHandler.TOOL_CALL_ID_SOURCE_EVENTS) {
                    toolApprovalEventHandler.extractToolCallId(name, data)
                        ?.let { (toolCallId, tool) -> toolCallIdToTool[toolCallId] = tool }
                }
                // 승인 3종은 등록·확정·TOOL tee를 태우되 passthrough도 유지한다(터미널 아님).
                if (name in ToolApprovalEventHandler.APPROVAL_EVENTS) {
                    toolApprovalEventHandler.handle(chatId, userId, requestedBy, name, data, toolCallIdToTool) {
                            content,
                            toolName,
                            decision,
                            status,
                            url,
                        ->
                        appendAgentChatMessageHandler.appendTool(chatId, content, toolName, decision, status, url)
                    }?.let { registeredApprovalIds += it }
                }
                if (name == EVENT_MESSAGE_END) terminalEvent = name to data else onEvent(name, data)
            }
            if (finalContent != null) {
                // **`refs` 는 아직 안 채운다.** 「실제로 본 것」을 ai 가 말해 주는 자리가
                // `message_end.refs` 인데, 그 프레임을 읽어 굳히는 것은 APP-482 가 ai 쪽 계약을
                // 세운 뒤다. 지금은 빈 목록이라 컬럼이 null 로 남는다.
                appendAgentChatMessageHandler.appendAssistant(chatId, finalContent, emptyList())
            }
            terminalEvent?.let { (name, data) -> onEvent(name, data) }
            // finalContent가 null인 것은 AI가 error 이벤트로 끝냈다는 뜻이다(중계 자체는 정상).
            // 이 둘을 하나로 묶으면 "우리가 깨진 것"과 "AI가 깨진 것"이 지표에서 구분되지 않는다.
            outcome = if (finalContent != null) {
                AgentChatMetrics.OUTCOME_COMPLETED
            } else {
                AgentChatMetrics.OUTCOME_UPSTREAM_ERROR
            }
        } catch (exception: Exception) {
            // 실패의 정체를 finally가 알 수 있게 잡아 두고 그대로 다시 던진다. 흐름은 바꾸지 않는다.
            failure = exception
            throw exception
        } finally {
            val elapsed = Duration.ofNanos(System.nanoTime() - startedAt)
            metrics.relayFinished(outcome, elapsed)
            // **성공도 남긴다.** 지금까지 agent 채팅은 실패 로그만 있어서 실패율의 분모가 없었고,
            // 7일치 로그에 WARN 6줄이 전부였다. 시작 로그를 따로 두지 않는 것은
            // OutboundHttpLoggingInterceptor가 같은 순간에 이미 "외부 호출 시작"을 남기기 때문이고,
            // 끝나지 않고 매달린 중계는 agentchat.stream.active 게이지가 보여준다.
            if (outcome == AgentChatMetrics.OUTCOME_FAILED) {
                log.warn(
                    "agent 채팅 중계 실패: chatId={}, scopeCount={}, durationMs={}, eventCount={}, reason={}",
                    chatId,
                    scope.size,
                    elapsed.toMillis(),
                    eventCount,
                    failure?.message,
                )
            } else {
                log.info(
                    "agent 채팅 중계 종료: chatId={}, scopeCount={}, outcome={}, durationMs={}, eventCount={}",
                    chatId,
                    scope.size,
                    outcome,
                    elapsed.toMillis(),
                    eventCount,
                )
            }
            // 스트림이 끝나면 이 스트림의 승인은 더 진행될 수 없다 — 잔존 PENDING을 EXPIRED로 정리한다.
            // M2: 여기서 던지면 위에서 이미 성공한(혹은 진행 중이던) 원래 예외/정상 흐름을 삼키므로 감싼다.
            runCatching { toolApprovalEventHandler.expirePending(registeredApprovalIds) }
                .onSuccess { metrics.approvalExpired(AgentChatMetrics.EXPIRY_SOURCE_STREAM, it) }
                .onFailure { log.warn("잔존 PENDING 승인 정리 실패: chatId={}", chatId, it) }
        }
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
    }
}
