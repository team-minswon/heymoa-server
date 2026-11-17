package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Size

data class CreateAgentChatRequest(@field:TrimmedSize(max = AgentChat.MAX_TITLE_LENGTH) val title: String? = null) {
    fun toCommand(): CreateAgentChatCommand = CreateAgentChatCommand(title = title)
}

data class RenameAgentChatRequest(
    @field:NormalizedNotBlank @field:TrimmedSize(max = AgentChat.MAX_NAMED_TITLE_LENGTH) val title: String,
)

data class SendAgentChatMessageRequest(
    @field:NormalizedNotBlank val message: String,
    @field:Size(max = MAX_SCOPE_ITEMS) val noteIds: List<String> = emptyList(),
    @field:Size(max = MAX_SCOPE_ITEMS) val projectIds: List<String> = emptyList(),
) {
    /** Jackson 코틀린 모듈은 `List<String>` 안의 null 원소를 그대로 통과시킵니다. 타입으로 못 막아 검증으로 막습니다(안 막으면 500). */
    @get:AssertTrue(message = "{heymoa.chat.scopeIdBlank}")
    val isScopeIdPresent: Boolean
        @Suppress("SENSELESS_COMPARISON")
        get() = (noteIds + projectIds).all { it != null }

    companion object {
        const val MAX_SCOPE_ITEMS = 20
    }
}
