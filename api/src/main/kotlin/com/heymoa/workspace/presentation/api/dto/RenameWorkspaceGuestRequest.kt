package com.heymoa.workspace.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.workspace.domain.WorkspaceGuest

/** 임시 참여자의 새 이름. 상한은 도메인 상수를 가리켜 두 층이 갈리지 않게 한다. */
data class RenameWorkspaceGuestRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH)
    val displayName: String,
)
