package com.heymoa.workspace.presentation.api.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/** 임시 참여자를 이 계정과 잇는다. 미리보기와 실행이 **같은 요청 모양**이다. */
data class LinkWorkspaceGuestRequest(
    @field:NotBlank
    @field:Size(min = 13, max = 13)
    val targetUserId: String,
)
