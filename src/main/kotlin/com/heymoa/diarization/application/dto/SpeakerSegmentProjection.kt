package com.heymoa.diarization.application.dto

import com.querydsl.core.annotations.QueryProjection

/**
 * 화자 패널이 발화에서 쓰는 전부. **엔티티로 읽지 않는 이유가 여기 있다** —
 * `TranscriptSegment` 는 `text`(TEXT) 와 `tokens`(jsonb, 단어별 타이밍)를 같이 들고 오는데
 * 패널은 한 글자도 안 쓴다 (APP-680).
 */
data class SpeakerSegmentProjection @QueryProjection constructor(
    val segmentId: String,
    val speakerLabel: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    val durationMs: Long get() = endedAtMs - startedAtMs
}
