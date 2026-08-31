package com.heymoa.diarization.presentation.api.dto

import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Size

/**
 * 화자 연결 요청 (APP-421 · APP-491).
 *
 * **셋 다 `null` 은 「모르겠다」가 아니라 「참석자 중에 없다」**로 사람이 확정한 것이다.
 * 미결정은 *이 API 를 아직 안 부른 상태*로 표현된다.
 *
 * **열쇠가 셋이고 뜻이 다르다.** 겸용이 아니다 — 가리킬 수 있는 대상이 서로 다르다.
 *
 * | | 무엇을 가리키나 |
 * |---|---|
 * | [participantId] | **이 회의의 참여 기록.** 계정 없는 임시 참여자와 워크스페이스를 떠난 사람은 계정으로 가리킬 수 없어 이것만 쓴다 |
 * | [userId] | **계정.** 이 회의의 참여자가 아니면 **참여자로 넣고** 지정한다 |
 * | [guestId] | **워크스페이스의 임시 참여자.** 위와 같다 |
 *
 * 화자 후보가 「이 회의의 참여자」에서 워크스페이스 사람 전체로 넓어지면서 뒤의 둘이
 * 필요해졌다 — 아직 참여자가 아닌 사람에게는 가리킬 참여 기록이 **없다.**
 */
data class AssignSpeakerRequest(
    @field:Size(min = 13, max = 13) val participantId: String? = null,
    @field:Size(min = 13, max = 13) val userId: String? = null,
    @field:Size(min = 13, max = 13) val guestId: String? = null,
) {
    /**
     * 둘 이상 보내면 거절한다. 서로 다른 사람을 가리키면 어느 쪽이 맞는지 서버가 고를 근거가 없고,
     * 골라 버리면 화면이 본 것과 저장된 것이 조용히 달라진다.
     *
     * **검증 계층에 둔다.** 서비스의 `require` 로 두면 그 층이 목인 DocsTest 에서 안 돌아
     * 500 이 나고, 계약에도 안 실린다. 서비스에도 같은 `require` 가 남아 있지만 그쪽은 코드에서
     * 잘못 부르는 것을 막는 다른 경계다 — 이름 길이를 DTO 와 도메인 양쪽에서 보는 것과 같다.
     */
    @AssertTrue(message = "participantId·userId·guestId 중 하나만 보낼 수 있습니다.")
    fun isTargetExclusive(): Boolean = listOfNotNull(participantId, userId, guestId).size <= 1
}
