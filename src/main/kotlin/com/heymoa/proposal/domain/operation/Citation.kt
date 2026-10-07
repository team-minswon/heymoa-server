package com.heymoa.proposal.domain.operation

import com.heymoa.shared.domain.CitationRole

data class Citation(val segmentId: String, val role: CitationRole, val metadata: String)
