package com.heymoa.analysis.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.tsid.TSID
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/**
 * 분석이 뽑아낸 항목 하나. 분석 잡에 매달리므로 재분석하면 새 잡 아래 새 항목이 생긴다.
 *
 * `meeting_items.status`·`origin`은 매핑하지 않는다 — V23이 칼럼과 기본값(`PROPOSED`·`AI`)만
 * 선반영했고 애플리케이션 로직은 아직 없다(S-007). 매핑하지 않으면 INSERT에서 빠져 DB 기본값이
 * 그대로 들어간다. 항목 확정·편집(F8-2)이 오는 시점에 매핑을 추가한다.
 */
@Entity
@Table(name = "meeting_items")
class MeetingItem private constructor(
    @Column(name = "analysis_id", length = 13, nullable = false)
    val analysisId: String,
    @Column(name = "note_id", length = 13, nullable = false)
    val noteId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val kind: MeetingItemKind,
    @Column(nullable = false)
    val position: Int,
    content: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false, columnDefinition = "TEXT")
    val content: String = content.trim()

    init {
        require(TSID.isValid(analysisId)) { "분석 잡 ID는 13자리여야 합니다." }
        require(TSID.isValid(noteId)) { "노트 ID는 13자리여야 합니다." }
        require(position >= 0) { "항목 순서는 음수일 수 없습니다." }
        require(this.content.isNotEmpty()) { "항목 본문은 비어 있을 수 없습니다." }
    }

    companion object {
        fun create(
            analysisId: String,
            noteId: String,
            kind: MeetingItemKind,
            position: Int,
            content: String,
        ): MeetingItem = MeetingItem(analysisId, noteId, kind, position, content)
    }
}
