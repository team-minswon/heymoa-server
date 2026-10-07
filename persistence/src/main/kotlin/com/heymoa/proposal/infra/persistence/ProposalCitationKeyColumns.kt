package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.ProposalCitationKey
import com.heymoa.shared.domain.CitationRole
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated

/** 인용 식별자의 JPA 임베디드 값이다. */
@Embeddable
data class ProposalCitationKeyColumns(
    @Embedded
    val proposal: ProposalKeyColumns,
    @Column(name = "transcript_segment_id", length = 13, nullable = false)
    val transcriptSegmentId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    val role: CitationRole,
) {
    fun toDomain(): ProposalCitationKey = ProposalCitationKey(proposal.toDomain(), transcriptSegmentId, role)

    companion object {
        fun from(key: ProposalCitationKey): ProposalCitationKeyColumns =
            ProposalCitationKeyColumns(ProposalKeyColumns.from(key.proposal), key.transcriptSegmentId, key.role)
    }
}
