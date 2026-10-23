package com.heymoa.workspace.presentation.api.dto

import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

/**
 * 워크스페이스 삭제·나가기의 확인(PRO-69). [workspaceName] 은 지금 워크스페이스 이름과 앞뒤 공백만 걷고 정확히 같아야 한다 — 다르면 400
 * `WORKSPACE_NAME_MISMATCH`.
 */
data class WorkspaceNameConfirmationRequest(@field:NotNull @field:Size(max = 200) val workspaceName: String?)
