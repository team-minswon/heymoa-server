package com.heymoa.proposal.domain

import com.heymoa.shared.domain.CitationRole

class ProposalCitation private constructor(
    val id: String?,
    val key: ProposalCitationKey,
    val originChangeId: Long,
    val metadata: String,
) {
    companion object {
        fun of(
            proposal: ProposalKey,
            transcriptSegmentId: String,
            role: CitationRole,
            originChangeId: Long,
            metadata: String,
        ): ProposalCitation = ProposalCitation(
            null,
            ProposalCitationKey(proposal, transcriptSegmentId, role),
            originChangeId,
            metadata,
        )

        fun restore(id: String, key: ProposalCitationKey, originChangeId: Long, metadata: String): ProposalCitation =
            ProposalCitation(id, key, originChangeId, metadata)
    }
}
