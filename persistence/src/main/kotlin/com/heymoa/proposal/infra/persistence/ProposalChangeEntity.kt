package com.heymoa.proposal.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.proposal.domain.ProposalChange
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/** 명제 변경의 JPA 매핑이다. id 는 DB 시퀀스(IDENTITY)라 저장하면 채워지고, 도메인 모델은 `toDomain()` 으로 받는다. */
@Entity
@Table(name = "proposal_changes")
class ProposalChangeEntity private constructor(
    @Column(name = "note_id", length = 13, nullable = false, updatable = false)
    val noteId: String,
    @Column(name = "run_id", length = 13, nullable = false, updatable = false)
    val runId: String,
    @Column(length = 16, nullable = false, updatable = false)
    val operation: String,
    @Column(name = "source_proposal_id", length = 13, updatable = false)
    val sourceProposalId: String?,
    @Column(name = "source_revision", updatable = false)
    val sourceRevision: Long?,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val metadata: String,
) : AuditableJpaEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false, updatable = false)
    val id: Long? = null

    fun toDomain(): ProposalChange = ProposalChange.restore(
        id = requireNotNull(id) { "저장되지 않은 변경 엔티티는 도메인 모델로 옮길 수 없습니다" },
        noteId = noteId,
        runId = runId,
        operation = operation,
        sourceProposalId = sourceProposalId,
        sourceRevision = sourceRevision,
        metadata = metadata,
    )

    companion object {
        fun from(change: ProposalChange): ProposalChangeEntity = ProposalChangeEntity(
            change.noteId,
            change.runId,
            change.operation,
            change.sourceProposalId,
            change.sourceRevision,
            change.metadata,
        )
    }
}
