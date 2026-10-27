package com.heymoa.agentdelegation.presentation.api.dto

import jakarta.validation.constraints.NotBlank

/**
 * [workspaceId] 는 이미 있는 행을 가리켜 형식을 따로 보지 않는다 — 멤버 확인이 곧 검증이다. [allowTaskChanges] 는 할 일 변경
 * 허용이고, 안 보내면 읽기만 허락한다. 에이전트가 `mcp:write` 를 요청하지 않았는데 참이면 400 이다(APP-1461).
 */
data class ApproveAgentOAuthConsentRequest(
    @field:NotBlank
    val state: String,
    @field:NotBlank
    val workspaceId: String,
    val allowTaskChanges: Boolean = false,
)

data class DenyAgentOAuthConsentRequest(
    @field:NotBlank
    val state: String,
)
