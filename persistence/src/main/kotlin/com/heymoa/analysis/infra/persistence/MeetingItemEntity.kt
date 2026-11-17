package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

/** `meeting_items.status`·`origin` 은 매핑하지 않습니다. 매핑하지 않아야 INSERT 에서 빠져 DB 기본값이 들어갑니다. */
@Entity
@Table(name = "meeting_items")
class MeetingItemEntity private constructor(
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
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false, columnDefinition = "TEXT")
    val content: String = content.trim()

    init {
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
        ): MeetingItemEntity = MeetingItemEntity(analysisId, noteId, kind, position, content)
    }
}
