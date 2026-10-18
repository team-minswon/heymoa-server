package com.heymoa.workspace.presentation.api.dto

import com.heymoa.shared.domain.RejectedTerm
import com.heymoa.shared.domain.TermRejectReason
import jakarta.validation.constraints.Size

/** 워크스페이스·프로젝트 용어 사전이 같이 쓰는 일괄 추가 요청이다. 항목별 길이는 요청을 막지 않고 응답의 `rejected` 로 알린다. */
data class TermBatchRequest(
    @field:Size(min = 1, max = MAX_TERMS)
    val terms: List<String>,
) {
    companion object {
        const val MAX_TERMS = 100
    }
}

/** 일괄 추가에서 들어가지 못한 용어와 이유. */
data class RejectedTermResponse(val term: String, val reason: TermRejectReason) {
    companion object {
        fun from(rejected: RejectedTerm) = RejectedTermResponse(rejected.term, rejected.reason)
    }
}
