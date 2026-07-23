package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.user.application.UserNameHandler
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * agent 채팅 메시지 중계: 소유·멤버십 검증 → 크리덴셜 → 유저 메시지 tee → AI SSE passthrough →
 * 정상 종료 시 assistant tee. 검증·크리덴셜이 tee보다 먼저다(탈퇴자 메시지가 히스토리에 남지 않게).
 */
@Service
class RelayAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val noteAccessHandler: NoteAccessHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val userNameHandler: UserNameHandler,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 스트림을 열기 전 fail-fast: 소유권 + 현재 멤버십 (scope 분기). */
    fun requireOwnedChat(userId: String, chatId: String) {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        requireCurrentMembership(userId, chat)
    }

    fun relay(userId: String, chatId: String, message: String, onEvent: (String, String) -> Unit) {
        try {
            val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
            requireCurrentMembership(userId, chat)
            val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
            val requestedBy = userNameHandler.requireName(userId)
            appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.USER, message)

            // 스트림 스코프 toolCallId→tool 맵. tool_call_result는 toolCallId로만 시작 이벤트와
            // 짝을 이루므로(tool_call_start 또는 tool_approval_request) result tee의 toolName은
            // 이 맵에서 조회한다 — approval row의 "최신 1건" 추정은 조회 도구·다중 도구에서 틀린다.
            val toolCallIdToTool = mutableMapOf<String, String>()
            var terminalEvent: Pair<String, String>? = null
            val finalContent = dispatchAgentChatHandler.stream(
                chatId,
                chat.scope,
                chat.workspaceId,
                chat.noteId,
                requestedBy,
                message,
                credentials.credentials,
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
                    }
                }
                if (name == EVENT_MESSAGE_END) terminalEvent = name to data else onEvent(name, data)
            }
            if (finalContent != null) {
                appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.ASSISTANT, finalContent)
            }
            terminalEvent?.let { (name, data) -> onEvent(name, data) }
        } finally {
            // 스트림이 끝나면 승인은 더 진행될 수 없다 — 잔존 PENDING을 EXPIRED로 정리한다.
            // M2: 여기서 던지면 위에서 이미 성공한(혹은 진행 중이던) 원래 예외/정상 흐름을 삼키므로 감싼다.
            runCatching { toolApprovalEventHandler.expirePending(chatId) }
                .onFailure { log.warn("잔존 PENDING 승인 정리 실패: chatId={}", chatId, it) }
        }
    }

    private fun requireCurrentMembership(userId: String, chat: AgentChat) {
        when (chat.scope) {
            AgentChatScope.NOTE -> noteAccessHandler.requireNoteMember(userId, requireNotNull(chat.noteId))
            AgentChatScope.WORKSPACE -> workspaceAccessHandler.requireMember(chat.workspaceId, userId)
        }
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
    }
}
