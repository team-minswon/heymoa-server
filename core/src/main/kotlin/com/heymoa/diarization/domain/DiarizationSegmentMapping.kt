package com.heymoa.diarization.domain

import jakarta.persistence.Column
import jakarta.persistence.Embeddable

/** 실제 검사한 전사와 그 실행이 찾은 라벨입니다. 미확인 결과도 대상에서 빠뜨리지 않습니다. */
@Embeddable
data class DiarizationSegmentMapping(
    @Column(name = "segment_id", length = 13, nullable = false) val segmentId: String,
    @Column(name = "speaker_label", columnDefinition = "TEXT") val speakerLabel: String?,
)
