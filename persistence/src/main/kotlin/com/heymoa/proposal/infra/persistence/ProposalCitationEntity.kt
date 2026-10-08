package com.heymoa.proposal.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.proposal.domain.ProposalCitation
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/** 판의 인용의 JPA 매핑이다. 한 번 넣으면 바뀌지 않아 `reflect` 가 없다. */
@Entity
@Table(name = "proposal_citations")
class ProposalCitationEntity private constructor(
    @Embedded
    val key: ProposalCitationKeyColumns,
    @Column(name = "origin_change_id", nullable = false, updatable = false)
    val originChangeId: Long,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val metadata: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): ProposalCitation = ProposalCitation.restore(
        id = requireNotNull(id) { "저장되지 않은 인용 엔티티는 도메인 모델로 옮길 수 없습니다" },
        key = key.toDomain(),
        originChangeId = originChangeId,
        metadata = metadata,
    )

    companion object {
        fun from(citation: ProposalCitation): ProposalCitationEntity = ProposalCitationEntity(
            ProposalCitationKeyColumns.from(citation.key),
            citation.originChangeId,
            citation.metadata,
        )
    }
}
