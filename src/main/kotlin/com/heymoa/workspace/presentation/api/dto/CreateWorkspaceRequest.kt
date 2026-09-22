package com.heymoa.workspace.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.workspace.domain.Workspace

/**
 * 상한은 도메인 상수를 가리킵니다. 여기 숫자를 다시 적으면 한쪽만 바뀌었을 때 두 층의 판정이
 * 갈립니다. `@NotBlank` 대신 [NormalizedNotBlank] 를 쓰는 이유는 그 애노테이션의 KDoc 에 있습니다.
 */
data class CreateWorkspaceRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = Workspace.MAX_NAME_LENGTH)
    val name: String,
    @field:TrimmedSize(max = Workspace.MAX_DESCRIPTION_LENGTH)
    val description: String? = null,
)
