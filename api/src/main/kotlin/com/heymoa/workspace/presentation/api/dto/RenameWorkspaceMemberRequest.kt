package com.heymoa.workspace.presentation.api.dto

import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.workspace.domain.WorkspaceMember

/** 멤버의 새 표시 이름. null·빈 값은 계정 이름으로 되돌린다는 뜻이라 막지 않는다. 상한은 도메인 상수를 가리킨다. */
data class RenameWorkspaceMemberRequest(
    @field:TrimmedSize(max = WorkspaceMember.MAX_DISPLAY_NAME_LENGTH)
    val displayName: String?,
)
