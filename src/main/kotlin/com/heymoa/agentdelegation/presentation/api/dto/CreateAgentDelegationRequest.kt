package com.heymoa.agentdelegation.presentation.api.dto

import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import jakarta.validation.constraints.NotBlank

/**
 * [workspaceId] 는 이미 있는 행을 가리켜 형식을 따로 보지 않는다 — 조회가 곧 검증이다(`@Tsid` KDoc).
 * [name] 상한은 도메인 상수를 가리킨다.
 */
data class CreateAgentDelegationRequest(
    @field:NotBlank
    val workspaceId: String,
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = AgentDelegation.MAX_NAME_LENGTH)
    val name: String,
)
