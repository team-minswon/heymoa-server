package com.heymoa.analysis.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.tsid.TSID
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 항목이 나온 전사 세그먼트. 인용문을 복사해 두지 않고 id만 갖는다 — 문장은 조회 시 join으로 채운다.
 * 같은 문장을 두 곳에 두면 어느 쪽이 정본인지 매번 판단해야 한다.
 *
 * `position`은 0~2다. DB의 `CHECK (position BETWEEN 0 AND 2)`와 `UNIQUE (meeting_item_id, position)`이
 * 함께 항목당 3개 상한을 강제한다.
 */
@Entity
@Table(name = "meeting_item_evidence")
class MeetingItemEvidence private constructor(
    @Column(name = "meeting_item_id", length = 13, nullable = false)
    val meetingItemId: String,
    @Column(name = "transcript_segment_id", length = 13, nullable = false)
    val transcriptSegmentId: String,
    @Column(nullable = false)
    val position: Int,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    init {
        require(TSID.isValid(meetingItemId)) { "항목 ID는 13자리여야 합니다." }
        require(TSID.isValid(transcriptSegmentId)) { "전사 세그먼트 ID는 13자리여야 합니다." }
        require(position in 0..MAX_POSITION) { "근거 순서는 0~$MAX_POSITION 이어야 합니다." }
    }

    companion object {
        /** 항목당 근거 상한 3개의 마지막 position. DB CHECK 제약과 같은 값이다. */
        const val MAX_POSITION = 2

        fun create(meetingItemId: String, transcriptSegmentId: String, position: Int): MeetingItemEvidence =
            MeetingItemEvidence(meetingItemId, transcriptSegmentId, position)
    }
}
