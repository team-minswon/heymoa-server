package com.heymoa.diarization.presentation.api.dto

import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Size

/**
 * 발화 하나의 화자 지정 요청.
 *
 * **셋 다 `null` 이면 개별 지정 해제다.** 라벨 지정([AssignSpeakerRequest])의 「셋 다 null」은
 * 「참석자 중에 없다」로 사람이 확정한 값이지만, 발화 단위에는 그 개념이 없다 — 여기서는
 * 「이 발화는 다시 화자 라벨의 지정을 따른다」는 뜻이다.
 *
 * 열쇠 셋의 뜻은 라벨 지정과 같다 — [participantId]는 이 회의의 참여 기록이고,
 * [userId]와 [guestId]는 각각 계정과 임시 참여자로 **참여자가 아니면 참여자로 넣는다.**
 */
data class AssignSegmentSpeakerRequest(
    @field:Size(min = 13, max = 13) val participantId: String? = null,
    @field:Size(min = 13, max = 13) val userId: String? = null,
    @field:Size(min = 13, max = 13) val guestId: String? = null,
) {
    /** 둘 이상 보내면 거절한다. 서로 다른 사람을 가리키면 서버가 고를 근거가 없다. */
    @AssertTrue(message = "participantId·userId·guestId 중 하나만 보낼 수 있습니다.")
    fun isTargetExclusive(): Boolean = listOfNotNull(participantId, userId, guestId).size <= 1
}
