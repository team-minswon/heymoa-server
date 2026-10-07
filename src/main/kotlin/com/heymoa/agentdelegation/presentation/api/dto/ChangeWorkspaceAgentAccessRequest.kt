package com.heymoa.agentdelegation.presentation.api.dto

import jakarta.validation.constraints.NotNull

/** 빠뜨리거나 null 이면 400 이다 — 끄기는 되돌릴 수 없어 기본값으로 채우지 않는다. */
data class ChangeWorkspaceAgentAccessRequest(@field:NotNull val allowed: Boolean? = null)
