package com.heymoa.analysis.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "meeting_item_evidence")
class MeetingItemEvidenceEntity private constructor(
    @Column(name = "meeting_item_id", length = 13, nullable = false)
    val meetingItemId: String,
    @Column(name = "transcript_segment_id", length = 13, nullable = false)
    val transcriptSegmentId: String,
    @Column(nullable = false)
    val position: Int,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    init {
        require(position in 0..MAX_POSITION) { "근거 순서는 0~$MAX_POSITION 이어야 합니다." }
    }

    companion object {
        const val MAX_POSITION = 2

        fun create(meetingItemId: String, transcriptSegmentId: String, position: Int): MeetingItemEvidenceEntity =
            MeetingItemEvidenceEntity(meetingItemId, transcriptSegmentId, position)
    }
}
