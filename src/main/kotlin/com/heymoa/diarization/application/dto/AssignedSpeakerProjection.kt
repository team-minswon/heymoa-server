package com.heymoa.diarization.application.dto

import com.querydsl.core.annotations.QueryProjection

/**
 * 사람이 붙인 화자 하나 (APP-421).
 *
 * **계약은 `userId` 로 말한다.** 저장은 `participant_id` 로 하지만 web 이 `participants[]` 와
 * 이을 열쇠가 `userId` 뿐이라, 그것을 안 내보내면 「이미 화자 B 인 사람」 표시가 원리적으로
 * 불가능하다.
 */
data class AssignedSpeakerProjection @QueryProjection constructor(
    val speakerLabel: String,
    /** `null` 이면 「참석자 중에 없다」로 사람이 확정한 것이다. 미결정은 행이 아예 없다. */
    val userId: String?,
    val name: String?,
)
