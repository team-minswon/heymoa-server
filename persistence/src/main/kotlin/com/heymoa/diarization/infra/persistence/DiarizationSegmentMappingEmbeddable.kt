package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.domain.DiarizationSegmentMapping
import jakarta.persistence.Column
import jakarta.persistence.Embeddable

/** 화자 분리 잡의 처리 대상 한 줄(`diarization_segment_mappings`)의 JPA 매핑이다. 도메인의 같은 모양 값과 오간다. */
@Embeddable
data class DiarizationSegmentMappingEmbeddable(
    @Column(name = "segment_id", length = 13, nullable = false) val segmentId: String,
    @Column(name = "speaker_label", columnDefinition = "TEXT") val speakerLabel: String?,
) {
    fun toDomain() = DiarizationSegmentMapping(segmentId, speakerLabel)

    companion object {
        fun from(mapping: DiarizationSegmentMapping) =
            DiarizationSegmentMappingEmbeddable(mapping.segmentId, mapping.speakerLabel)
    }
}
