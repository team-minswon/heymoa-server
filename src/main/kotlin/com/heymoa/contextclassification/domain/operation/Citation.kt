package com.heymoa.contextclassification.domain.operation

import com.heymoa.contextclassification.domain.ContextEvidenceRole

data class Citation(val segmentId: String, val role: ContextEvidenceRole, val metadata: String)
