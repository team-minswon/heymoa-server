package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatScope
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size

data class CreateAgentChatRequest(
    // 계약상 scope는 소문자("workspace"|"note")다. Jackson enum 매핑 대신 String + valueOf로 변환한다
    // (application.yml에 accept-case-insensitive-enums 설정이 없다).
    @field:Pattern(regexp = "workspace|note") val scope: String,
    @field:Size(min = 13, max = 13) val workspaceId: String? = null,
    @field:Size(min = 13, max = 13) val noteId: String? = null,
    @field:Size(max = AgentChat.MAX_TITLE_LENGTH) val title: String? = null,
) {
    @get:AssertTrue(message = "scope와 대상 식별자가 일치해야 합니다.")
    val scopeTargetValid: Boolean
        get() = when (scope) {
            "workspace" -> workspaceId != null && noteId == null

            "note" -> noteId != null && workspaceId == null

            // @Pattern이 이미 거부하므로 여기서 중복 보고하지 않는다.
            else -> true
        }

    fun toCommand(): CreateAgentChatCommand = CreateAgentChatCommand(
        scope = AgentChatScope.valueOf(scope.uppercase()),
        workspaceId = workspaceId,
        noteId = noteId,
        title = title,
    )
}

data class SendAgentChatMessageRequest(@field:NotBlank val message: String)
