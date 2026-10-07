package com.heymoa.proposal.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus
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
    val kind: ProposalKind,
    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false, updatable = false)
    val status: ProposalStatus,
    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", length = 16, updatable = false)
    val closeReason: ProposalCloseReason?,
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

    @Column(length = ProposalContent.MAX_CODE_POINTS, nullable = false, updatable = false)
    val content: String = ProposalContent.normalize(content)

    init {
        require(
            when (status) {
                ProposalStatus.OPEN -> closeReason == null

                ProposalStatus.CLOSED ->
                    closeReason == ProposalCloseReason.RETRACTED ||
                        (closeReason == ProposalCloseReason.RESOLVED && kind == ProposalKind.QUESTION)
            },
        ) { "status 와 closeReason 의 조합이 맞지 않습니다." }
    }

    fun revise(originChangeId: Long, content: String, metadata: String): Proposal =
        Proposal(key.next(), originChangeId, kind, status, closeReason, content, originSequence, metadata)

    fun close(originChangeId: Long, reason: ProposalCloseReason, metadata: String): Proposal = Proposal(
        key.next(),
        originChangeId,
        kind,
        ProposalStatus.CLOSED,
        reason,
        content,
        originSequence,
        metadata,
    )

    companion object {
        fun first(
            proposalId: String,
            originChangeId: Long,
            kind: ProposalKind,
            content: String,
            originSequence: Long,
            metadata: String,
        ): Proposal = Proposal(
            ProposalKey(proposalId, 1),
            originChangeId,
            kind,
            ProposalStatus.OPEN,
            null,
            content,
            originSequence,
            metadata,
        )
    }
}
