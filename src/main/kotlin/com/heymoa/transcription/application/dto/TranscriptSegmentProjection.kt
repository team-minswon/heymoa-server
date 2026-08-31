package com.heymoa.transcription.application.dto

import com.querydsl.core.annotations.QueryProjection

data class TranscriptSegmentProjection @QueryProjection constructor(
    val segmentId: String,
    val transcriptionSessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    /** PRO-32 가 회의 뒤에 채운다. 겹침이 0이면 `null`. */
    val speakerLabel: String?,
    /**
     * **이 발화에만** 사람이 붙인 참여 기록. `null` 이면 [speakerLabel] 의 지정을 따른다.
     *
     * 라벨은 맞는데 그 줄 하나만 남의 말로 붙은 경우를 위한 값이다. 값이 있으면 화면은
     * 라벨의 이름 대신 이쪽을 쓴다 — 더 좁은 범위를 사람이 나중에 골랐다는 뜻이라서다.
     */
    val assignedParticipantId: String?,
)
