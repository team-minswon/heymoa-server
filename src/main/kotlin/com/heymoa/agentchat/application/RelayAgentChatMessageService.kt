package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.DispatchAgentChatHandler.Companion.WEB_HEARTBEAT_INTERVAL_SECONDS
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Instant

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
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 스트림을 열기 전 fail-fast: 소유권 + 현재 멤버십 (scope 분기). */
    fun requireOwnedChat(userId: String, chatId: String) {
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
    }

    fun relay(
        userId: String,
        chatId: String,
        message: String,
        isCancelled: () -> Boolean = { false },
        onHeartbeat: () -> Unit = {},
        heartbeatIntervalSeconds: Long = WEB_HEARTBEAT_INTERVAL_SECONDS,
        onEvent: (String, String) -> Unit,
    ) {
        // 이 스트림이 등록한 승인만 만료 대상이다 — 같은 챗에 동시 스트림이 가능하므로(공유와 달리 잠금
        // 없음) chatId 전체를 만료시키면 다른 활성 스트림의 승인까지 죽는다.
        val registeredApprovalIds = mutableSetOf<String>()
        // web 방향 heartbeat 스로틀(스트림 스코프). 승인 대기처럼 이벤트가 없는 구간에서도
        // 계약 간격 안에 comment가 나가야 중간 프록시의 유휴 타임아웃에 끊기지 않는다.
        var lastSentToWebAt = Instant.now()
        try {
            val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
            val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
            val requestedBy = userNameHandler.requireName(userId)
            appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.USER, message)

            // 스트림 스코프 toolCallId→tool 맵. tool_call_result는 toolCallId로만 시작 이벤트와
            // 짝을 이루므로(tool_call_start 또는 tool_approval_request) result tee의 toolName은
            // 이 맵에서 조회한다 — approval row의 "최신 1건" 추정은 조회 도구·다중 도구에서 틀린다.
            val toolCallIdToTool = mutableMapOf<String, String>()
            var terminalEvent: Pair<String, String>? = null
            // 이벤트 전송도 web 방향 트래픽이므로 스로틀을 리셋한다 — 토큰이 흐르는 정상 구간에
            // 불필요한 comment를 섞지 않기 위해서다.
            val emit = { name: String, data: String ->
                onEvent(name, data)
                lastSentToWebAt = Instant.now()
            }
            val finalContent = dispatchAgentChatHandler.stream(
                chatId,
                chat.scope,
                chat.workspaceId,
                chat.noteId,
                requestedBy,
                message,
                credentials.credentials,
                // 취소 확인은 SSE 입력 행마다 한다 — 승인 대기 중에는 이름 있는 이벤트가 없고
                // keepalive comment만 흐르므로 onEvent에만 걸면 끊긴 연결을 영영 감지하지 못한다.
                onLine = {
                    if (isCancelled()) throw AgentChatStreamException("클라이언트 연결이 종료되었습니다.")
                    val now = Instant.now()
                    if (!now.isBefore(lastSentToWebAt.plusSeconds(heartbeatIntervalSeconds))) {
                        onHeartbeat()
                        lastSentToWebAt = now
                    }
                },
            ) { name, data ->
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
                if (name == EVENT_MESSAGE_END) terminalEvent = name to data else emit(name, data)
            }
            if (finalContent != null) {
                appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.ASSISTANT, finalContent)
            }
            terminalEvent?.let { (name, data) -> emit(name, data) }
        } finally {
            // 스트림이 끝나면 이 스트림의 승인은 더 진행될 수 없다 — 잔존 PENDING을 EXPIRED로 정리한다.
            // M2: 여기서 던지면 위에서 이미 성공한(혹은 진행 중이던) 원래 예외/정상 흐름을 삼키므로 감싼다.
            runCatching { toolApprovalEventHandler.expirePending(registeredApprovalIds) }
                .onFailure { log.warn("잔존 PENDING 승인 정리 실패: chatId={}", chatId, it) }
        }
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
    }
}
