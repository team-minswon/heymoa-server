package com.heymoa.diarization.presentation.api.dto

import com.heymoa.diarization.application.dto.SegmentSpeaker

/**
 * 발화 하나의 화자 지정 결과. `GET /transcript` 의 `segments[]` 가 내는
 * `assignedParticipantId` 와 **같은 뜻이다** — 화면이 두 자리를 같은 규칙으로 읽는다.
 */
data class SegmentSpeakerResponse(
    val segmentId: String,
    /** `null` 이면 개별 지정이 없다 — 그 발화는 화자 라벨의 지정을 따른다. */
    val assignedParticipantId: String?,
) {
    companion object {
        fun from(speaker: SegmentSpeaker) = SegmentSpeakerResponse(speaker.segmentId, speaker.assignedParticipantId)
    }
}
