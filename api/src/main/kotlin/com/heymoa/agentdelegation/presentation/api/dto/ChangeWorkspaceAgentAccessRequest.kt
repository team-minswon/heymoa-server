package com.heymoa.agentdelegation.presentation.api.dto

import jakarta.validation.constraints.NotNull

data class ChangeWorkspaceAgentAccessRequest(@field:NotNull val allowed: Boolean? = null)
