package com.heymoa.agentchat.domain

import java.time.Instant

class AgentChatMessage private constructor(
    val id: String?,
    val chatId: String,
    val turnId: String?,
    val role: AgentChatMessageRole,
    val content: String,
    val scope: List<ScopeRef>?,
    val refs: List<ScopeRef>?,
    val toolName: String?,
    val toolDecision: String?,
    val toolStatus: String?,
    val toolUrl: String?,
    val noteStates: List<NoteState>?,
    val createdAt: Instant,
    val toolCard: ApprovalCard? = null,
) {
    init {
        require(content.isNotBlank()) { "메시지 내용은 비어 있을 수 없습니다." }
        when (role) {
            AgentChatMessageRole.TOOL -> {
                require(!toolName.isNullOrBlank()) { "TOOL 메시지는 toolName이 필수입니다." }
                require(scope == null) { "TOOL 메시지는 사용자가 붙인 범위를 가질 수 없습니다." }
            }

            AgentChatMessageRole.USER -> {
                requireNoToolFields()
                require(refs == null) { "USER 메시지는 refs를 가질 수 없습니다." }
            }

            AgentChatMessageRole.ASSISTANT -> {
                requireNoToolFields()
                require(scope == null) { "ASSISTANT 메시지는 scope를 가질 수 없습니다." }
            }

            AgentChatMessageRole.THINKING -> {
                requireNoToolFields()
                require(scope == null && refs == null) { "THINKING 메시지는 스코프를 가질 수 없습니다." }
            }
        }
    }

    private fun requireNoToolFields() {
        require(toolName == null && toolDecision == null && toolStatus == null && toolUrl == null) {
            "TOOL이 아닌 메시지는 tool* 필드를 가질 수 없습니다."
        }
    }

    companion object {
        fun createUser(
            chatId: String,
            turnId: String?,
            content: String,
            scope: List<ScopeRef>,
            noteStates: List<NoteState> = emptyList(),
        ): AgentChatMessage = AgentChatMessage(
            null,
            chatId,
            turnId,
            AgentChatMessageRole.USER,
            content,
            scope.map { it.copy(title = null) }.ifEmpty { null },
            null,
            null,
            null,
            null,
            null,
            noteStates.ifEmpty { null },
            Instant.EPOCH,
        )

        fun createThinking(chatId: String, turnId: String?, content: String): AgentChatMessage = AgentChatMessage(
            null,
            chatId,
            turnId,
            AgentChatMessageRole.THINKING,
            content,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            Instant.EPOCH,
        )

        fun createAssistant(chatId: String, turnId: String?, content: String, refs: List<ScopeRef>): AgentChatMessage =
            AgentChatMessage(
                null,
                chatId,
                turnId,
                AgentChatMessageRole.ASSISTANT,
                content,
                null,
                refs.ifEmpty { null },
                null,
                null,
                null,
                null,
                null,
                Instant.EPOCH,
            )

        fun createTool(
            chatId: String,
            turnId: String?,
            content: String,
            toolName: String,
            toolDecision: String?,
            toolStatus: String?,
            toolUrl: String?,
            refs: List<ScopeRef>? = null,
            toolCard: ApprovalCard? = null,
        ): AgentChatMessage = AgentChatMessage(
            null,
            chatId,
            turnId,
            AgentChatMessageRole.TOOL,
            content,
            null,
            refs?.map { it.copy(title = null) }?.ifEmpty { null },
            toolName,
            toolDecision,
            toolStatus,
            toolUrl,
            null,
            Instant.EPOCH,
            toolCard,
        )

        @Suppress("LongParameterList")
        fun restore(
            id: String,
            chatId: String,
            turnId: String?,
            role: AgentChatMessageRole,
            content: String,
            scope: List<ScopeRef>?,
            refs: List<ScopeRef>?,
            toolName: String?,
            toolDecision: String?,
            toolStatus: String?,
            toolUrl: String?,
            noteStates: List<NoteState>?,
            createdAt: Instant,
            toolCard: ApprovalCard? = null,
        ): AgentChatMessage = AgentChatMessage(
            id,
            chatId,
            turnId,
            role,
            content,
            scope,
            refs,
            toolName,
            toolDecision,
            toolStatus,
            toolUrl,
            noteStates,
            createdAt,
            toolCard,
        )
    }
}
