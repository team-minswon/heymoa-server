package com.heymoa.contextclassification.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.contextclassification.domain.operation.CreateOperation
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/** 명제에 일어난 변경 하나. id 는 DB 시퀀스라 저장 순서가 곧 순서이고 피드 커서로 쓴다. */
@Entity
@Table(name = "proposal_changes")
class ProposalChange private constructor(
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
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(nullable = false, updatable = false)
    val id: Long? = null

    init {
        require((sourceProposalId == null) == (sourceRevision == null)) { "변경 전 명제와 판은 함께 있어야 합니다." }
    }

    companion object {
        fun create(noteId: String, runId: String, metadata: String): ProposalChange =
            ProposalChange(noteId, runId, CreateOperation.name, null, null, metadata)

        fun of(
            noteId: String,
            runId: String,
            operation: String,
            source: ProposalKey,
            metadata: String,
        ): ProposalChange = ProposalChange(noteId, runId, operation, source.proposalId, source.revision, metadata)
    }
}
