package com.heymoa.diarization.presentation.api.dto

import jakarta.validation.constraints.Size

/**
 * 화자 연결 요청 (APP-421).
 *
 * **`userId: null` 은 「모르겠다」가 아니라 「참석자 중에 없다」**로 사람이 확정한 것이다.
 * 미결정은 *이 API 를 아직 안 부른 상태*로 표현된다.
 */
data class AssignSpeakerRequest(@field:Size(min = 13, max = 13) val userId: String?)
