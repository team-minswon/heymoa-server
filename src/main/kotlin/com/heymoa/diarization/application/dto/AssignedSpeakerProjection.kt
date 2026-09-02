package com.heymoa.diarization.application.dto

import com.querydsl.core.annotations.QueryProjection

/**
 * 사람이 붙인 화자 하나 (APP-421 · APP-491 · APP-496).
 *
 * **대상은 계정이 아니라 이 회의의 참여 기록이다.** 계정 없는 임시 참여자는 계정 식별자가
 * 없어 그것으로는 가리킬 수가 없다. 겸용으로 두었던 계정 식별자는 web 전환이 배포된 뒤
 * APP-496 이 뗐다.
 */
data class AssignedSpeakerProjection @QueryProjection constructor(
    val speakerLabel: String,
    /** `null` 이면 「참석자 중에 없다」로 사람이 확정한 것이다. 미결정은 행이 아예 없다. */
    val participantId: String?,
    /** 계정 이름이거나 임시 참여자 이름. 붙은 사람이 없으면 `null`이다. */
    val name: String?,
)
