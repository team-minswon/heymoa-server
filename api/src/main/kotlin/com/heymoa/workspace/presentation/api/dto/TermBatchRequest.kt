package com.heymoa.workspace.presentation.api.dto

import com.heymoa.shared.domain.RejectedTerm
import com.heymoa.shared.domain.TermRejectReason
import jakarta.validation.constraints.Size

data class TermBatchRequest(
    @field:Size(min = 1, max = MAX_TERMS)
    val terms: List<String>,
) {
    companion object {
        const val MAX_TERMS = 100
    }
}

data class RejectedTermResponse(val term: String, val reason: TermRejectReason) {
    companion object {
        fun from(rejected: RejectedTerm) = RejectedTermResponse(rejected.term, rejected.reason)
    }
}
