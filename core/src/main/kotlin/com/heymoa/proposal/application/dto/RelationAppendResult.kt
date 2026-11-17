package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.RelationAppendStatus
import com.heymoa.proposal.domain.RelationEventRejectReason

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
