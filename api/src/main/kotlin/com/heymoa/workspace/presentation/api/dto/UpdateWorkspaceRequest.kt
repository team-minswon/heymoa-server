package com.heymoa.workspace.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.workspace.domain.Workspace

/** 상한과 공백 판정의 근거는 [CreateWorkspaceRequest] 와 같습니다. */
data class UpdateWorkspaceRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = Workspace.MAX_NAME_LENGTH)
    val name: String,
    @field:TrimmedSize(max = Workspace.MAX_DESCRIPTION_LENGTH)
    val description: String?,
)
