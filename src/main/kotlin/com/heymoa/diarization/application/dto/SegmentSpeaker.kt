package com.heymoa.diarization.application.dto

/**
 * 발화 하나의 화자 지정 결과.
 *
 * **화자 목록 전체를 안 준다.** 라벨 지정(`AssignNoteSpeakerService`)은 응답이 목록 전체인데,
 * 그쪽은 예전에 다른 화자가 딸려 바뀌었기 때문이다. 발화 하나는 그런 파급이 없어, 바뀐 것을
 * 그대로 주는 편이 사실에 가깝다.
 */
data class SegmentSpeaker(
    val segmentId: String,
    /** `null` 이면 개별 지정이 없다 — 그 발화는 화자 라벨의 지정을 따른다. */
    val assignedParticipantId: String?,
)
