package com.heymoa.analysis.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.tsid.TSID
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "meeting_item_source_candidates")
class MeetingItemSourceCandidate private constructor(
    @Column(name = "meeting_item_id", length = 13, nullable = false)
    val meetingItemId: String,
    @Column(name = "candidate_id", length = 13, nullable = false)
    val candidateId: String,
    @Column(name = "candidate_revision", nullable = false)
    val candidateRevision: Long,
    @Column(nullable = false)
    val position: Int,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    init {
        require(TSID.isValid(meetingItemId)) { "회의 항목 ID는 13자리여야 합니다." }
        require(TSID.isValid(candidateId)) { "후보 ID는 13자리여야 합니다." }
        require(candidateRevision > 0) { "후보 revision은 양수여야 합니다." }
        require(position >= 0) { "출처 후보 순서는 음수일 수 없습니다." }
    }

    companion object {
        fun create(meetingItemId: String, candidateId: String, candidateRevision: Long, position: Int) =
            MeetingItemSourceCandidate(meetingItemId, candidateId, candidateRevision, position)
    }
}
