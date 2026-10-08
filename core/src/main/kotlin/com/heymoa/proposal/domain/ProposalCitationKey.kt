package com.heymoa.proposal.domain

import com.heymoa.shared.domain.CitationRole

data class ProposalCitationKey(val proposal: ProposalKey, val transcriptSegmentId: String, val role: CitationRole)
