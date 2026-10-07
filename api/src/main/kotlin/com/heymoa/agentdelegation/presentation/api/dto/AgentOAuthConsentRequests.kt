package com.heymoa.agentdelegation.presentation.api.dto

import jakarta.validation.constraints.NotBlank

/** [workspaceId] 는 이미 있는 행을 가리켜 형식을 따로 보지 않는다 — 멤버 확인이 곧 검증이다. */
data class ApproveAgentOAuthConsentRequest(
    @field:NotBlank
    val state: String,
    @field:NotBlank
    val workspaceId: String,
)

data class DenyAgentOAuthConsentRequest(
    @field:NotBlank
    val state: String,
)
