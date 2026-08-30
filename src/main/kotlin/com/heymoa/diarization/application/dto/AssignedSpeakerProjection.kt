package com.heymoa.diarization.application.dto

import com.querydsl.core.annotations.QueryProjection

/**
 * 사람이 붙인 화자 하나 (APP-421 · APP-491).
 *
 * **계약의 주 열쇠는 [participantId]다.** 연결의 대상은 계정이 아니라 이 회의의 참여 기록이고,
 * 계정 없는 임시 참여자는 [userId]가 없어 그것으로는 가리킬 수가 없다.
 *
 * [userId]는 web이 전환할 때까지의 겸용이다 (APP-496이 뗀다). 임시 참여자면 `null`이므로
 * **이 값만 보고 「붙은 사람이 없다」로 읽으면 안 된다** — 그 판정은 [participantId]가 한다.
 */
data class AssignedSpeakerProjection @QueryProjection constructor(
    val speakerLabel: String,
    /** `null` 이면 「참석자 중에 없다」로 사람이 확정한 것이다. 미결정은 행이 아예 없다. */
    val participantId: String?,
    /** 겸용. 계정 참여자면 채워지고 임시 참여자면 `null`이다. */
    val userId: String?,
    /** 계정 이름이거나 임시 참여자 이름. 붙은 사람이 없으면 `null`이다. */
    val name: String?,
)
