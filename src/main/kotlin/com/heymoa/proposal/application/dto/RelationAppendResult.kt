package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.RelationAppendStatus
import com.heymoa.proposal.domain.RelationEventRejectReason

/** 덧붙이기에 보낸 사건 하나의 결과. 보낸 순서와 같은 자리에 하나씩이다. */
data class RelationAppendResult(
    val status: RelationAppendStatus,
    val sequence: Long?,
    val reason: RelationEventRejectReason?,
) {
    companion object {
        fun applied(sequence: Long) = RelationAppendResult(RelationAppendStatus.APPLIED, sequence, null)

        fun rejected(reason: RelationEventRejectReason) =
            RelationAppendResult(RelationAppendStatus.REJECTED, null, reason)
    }
}
