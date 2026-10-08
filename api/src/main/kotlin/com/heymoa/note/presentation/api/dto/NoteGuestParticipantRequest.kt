package com.heymoa.note.presentation.api.dto

import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import com.heymoa.workspace.domain.WorkspaceGuest

/**
 * 이름 상한을 도메인 상수에서 가져옵니다. 여기 100을 다시 적으면 한쪽만 바뀌었을 때 400과
 * `IllegalArgumentException`(500 아님, handler가 400으로 받지만 메시지가 다름) 중 어느 쪽이
 * 나올지가 값에 따라 갈립니다.
 *
 * 이 검증은 신뢰 경계의 첫 관문이고, 정규화(제어문자 접기)와 최종 판정은 도메인이 합니다.
 */
data class NoteGuestParticipantRequest(
    @field:NormalizedNotBlank
    @field:TrimmedSize(max = WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH)
    val displayName: String,
)
