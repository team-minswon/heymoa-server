package com.heymoa.agentdelegation.presentation.api.dto

import jakarta.validation.constraints.NotBlank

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
