package com.heymoa.agentdelegation.presentation.api.dto

import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import jakarta.validation.constraints.NotBlank

data class CreateAgentDelegationRequest(
    @field:NotBlank
    val workspaceId: String,
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = AgentDelegation.MAX_NAME_LENGTH)
    val name: String,
    val allowTaskChanges: Boolean = false,
)
