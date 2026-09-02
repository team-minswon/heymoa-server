package com.heymoa.contextclassification.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.text.Normalizer

/** 명제의 판 하나. 고치면 다음 판을 새로 넣고 이 행은 바뀌지 않는다. */
@Entity
@Table(name = "proposals")
class Proposal private constructor(
    @Embedded
    val key: ProposalKey,
    @Column(name = "origin_change_id", nullable = false, updatable = false)
    val originChangeId: Long,
    @Enumerated(EnumType.STRING)
    @Column(length = 24, nullable = false, updatable = false)
    val kind: ContextCandidateKind,
    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false, updatable = false)
    val status: ContextCandidateStatus,
    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", length = 16, updatable = false)
    val closeReason: ContextCandidateCloseReason?,
    content: String,
    @Column(name = "origin_sequence", nullable = false, updatable = false)
    val originSequence: Long,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val metadata: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 500, nullable = false, updatable = false)
    val content: String = Normalizer.normalize(content, Normalizer.Form.NFC)

    init {
        require(this.content.isNotEmpty()) { "content 가 비어 있습니다." }
        require(
            when (status) {
                ContextCandidateStatus.OPEN -> closeReason == null

                ContextCandidateStatus.CLOSED ->
                    closeReason == ContextCandidateCloseReason.RETRACTED ||
                        (closeReason == ContextCandidateCloseReason.RESOLVED && kind == ContextCandidateKind.QUESTION)
            },
        ) { "status 와 closeReason 의 조합이 맞지 않습니다." }
    }

    fun revise(originChangeId: Long, content: String, metadata: String): Proposal =
        Proposal(key.next(), originChangeId, kind, status, closeReason, content, originSequence, metadata)

    fun close(originChangeId: Long, reason: ContextCandidateCloseReason, metadata: String): Proposal = Proposal(
        key.next(),
        originChangeId,
        kind,
        ContextCandidateStatus.CLOSED,
        reason,
        content,
        originSequence,
        metadata,
    )

    companion object {
        fun first(
            proposalId: String,
            originChangeId: Long,
            kind: ContextCandidateKind,
            content: String,
            originSequence: Long,
            metadata: String,
        ): Proposal = Proposal(
            ProposalKey(proposalId, 1),
            originChangeId,
            kind,
            ContextCandidateStatus.OPEN,
            null,
            content,
            originSequence,
            metadata,
        )
    }
}
