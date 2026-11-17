package com.heymoa.workspace.presentation.api.dto

import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.workspace.domain.WorkspaceMember

/** null·빈 값은 계정 이름으로 되돌린다는 뜻이라 막지 않습니다. */
data class RenameWorkspaceMemberRequest(
    @field:TrimmedSize(max = WorkspaceMember.MAX_DISPLAY_NAME_LENGTH)
    val displayName: String?,
)
