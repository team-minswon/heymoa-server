package com.heymoa.workspace.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.workspace.domain.WorkspaceGuest

data class CreateWorkspaceGuestRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH)
    val displayName: String,
)
