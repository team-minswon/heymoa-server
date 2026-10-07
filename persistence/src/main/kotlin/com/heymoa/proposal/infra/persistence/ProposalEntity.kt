package com.heymoa.proposal.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalContent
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

/** 명제 판의 JPA 매핑이다. 규칙은 도메인 모델 [Proposal] 이 갖는다. 판은 한 번 넣으면 바뀌지 않아 `reflect` 가 없다. */
@Entity
@Table(name = "proposals")
class ProposalEntity private constructor(
    @Embedded
    val key: ProposalKeyColumns,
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
    @Column(length = ProposalContent.MAX_CODE_POINTS, nullable = false, updatable = false)
    val content: String,
    @Column(name = "origin_sequence", nullable = false, updatable = false)
    val originSequence: Long,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val metadata: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): Proposal = Proposal.restore(
        id = requireNotNull(id) { "저장되지 않은 명제 엔티티는 도메인 모델로 옮길 수 없습니다" },
        key = key.toDomain(),
        originChangeId = originChangeId,
        kind = kind,
        status = status,
        closeReason = closeReason,
        content = content,
        originSequence = originSequence,
        metadata = metadata,
    )

    companion object {
        fun from(proposal: Proposal): ProposalEntity = ProposalEntity(
            ProposalKeyColumns.from(proposal.key),
            proposal.originChangeId,
            proposal.kind,
            proposal.status,
            proposal.closeReason,
            proposal.content,
            proposal.originSequence,
            proposal.metadata,
        )
    }
}
