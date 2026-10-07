package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.RelationAppendResult
import com.heymoa.proposal.domain.RelationAppendStatus
import com.heymoa.proposal.domain.RelationEventRejectReason

/** 보낸 사건과 같은 순서로 하나씩 놓입니다. */
data class RelationAppendResultsResponse(val results: List<Item>) {
    data class Item(val status: RelationAppendStatus, val sequence: Long?, val reason: RelationEventRejectReason?)

    companion object {
        fun from(results: List<RelationAppendResult>) =
            RelationAppendResultsResponse(results.map { Item(it.status, it.sequence, it.reason) })
    }
}
