package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.RelationAppendStatus
import com.heymoa.proposal.domain.RelationEventRejectReason

/** 덧붙이기로 보낸 사건 하나의 결과입니다. 보낸 순서대로 하나씩 놓입니다. */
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
