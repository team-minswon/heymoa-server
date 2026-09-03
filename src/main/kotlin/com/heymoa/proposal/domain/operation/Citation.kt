package com.heymoa.proposal.domain.operation

import com.heymoa.proposal.domain.CitationRole

data class Citation(val segmentId: String, val role: CitationRole, val metadata: String)
