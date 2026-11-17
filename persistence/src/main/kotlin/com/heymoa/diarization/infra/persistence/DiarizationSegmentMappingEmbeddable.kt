package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.domain.DiarizationSegmentMapping
import jakarta.persistence.Column
import jakarta.persistence.Embeddable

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
