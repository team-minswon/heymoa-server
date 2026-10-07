package com.heymoa.proposal.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.shared.domain.CitationRole
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

/** 판이 전사 줄을 인용한 것. `originChangeId` 는 인용을 더한 변경이라 판을 만든 변경과 다를 수 있다. */
@Entity
@Table(name = "proposal_citations")
class ProposalCitation private constructor(
    @Embedded
    val key: ProposalCitationKey,
    @Column(name = "origin_change_id", nullable = false, updatable = false)
    val originChangeId: Long,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false, updatable = false)
    val metadata: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    companion object {
        fun of(
            proposal: ProposalKey,
            transcriptSegmentId: String,
            role: CitationRole,
            originChangeId: Long,
            metadata: String,
        ): ProposalCitation =
            ProposalCitation(ProposalCitationKey(proposal, transcriptSegmentId, role), originChangeId, metadata)
    }
}
