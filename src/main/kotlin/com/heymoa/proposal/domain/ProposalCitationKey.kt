package com.heymoa.proposal.domain

import com.heymoa.shared.domain.CitationRole
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated

@Embeddable
data class ProposalCitationKey(
    @Embedded
    val proposal: ProposalKey,
    @Column(name = "transcript_segment_id", length = 13, nullable = false)
    val transcriptSegmentId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    val role: CitationRole,
)
