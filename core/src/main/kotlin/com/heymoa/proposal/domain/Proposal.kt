package com.heymoa.proposal.domain

import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

class Proposal private constructor(
    val id: String?,
    val key: ProposalKey,
    val originChangeId: Long,
    val kind: ProposalKind,
    val status: ProposalStatus,
    val closeReason: ProposalCloseReason?,
    val content: String,
    val originSequence: Long,
    val metadata: String,
) {
    init {
        require(
            when (status) {
                ProposalStatus.OPEN -> closeReason == null

                ProposalStatus.CLOSED ->
                    closeReason == ProposalCloseReason.RETRACTED ||
                        (closeReason == ProposalCloseReason.RESOLVED && kind == ProposalKind.QUESTION)
            },
        ) { "status 와 closeReason 의 조합이 맞지 않습니다." }
    }

    fun revise(originChangeId: Long, content: String, metadata: String): Proposal = Proposal(
        null,
        key.next(),
        originChangeId,
        kind,
        status,
        closeReason,
        ProposalContent.normalize(content),
        originSequence,
        metadata,
    )

    fun close(originChangeId: Long, reason: ProposalCloseReason, metadata: String): Proposal = Proposal(
        null,
        key.next(),
        originChangeId,
        kind,
        ProposalStatus.CLOSED,
        reason,
        content,
        originSequence,
        metadata,
    )

    companion object {
        fun first(
            proposalId: String,
            originChangeId: Long,
            kind: ProposalKind,
            content: String,
            originSequence: Long,
            metadata: String,
        ): Proposal = Proposal(
            null,
            ProposalKey(proposalId, 1),
            originChangeId,
            kind,
            ProposalStatus.OPEN,
            null,
            ProposalContent.normalize(content),
            originSequence,
            metadata,
        )

        fun restore(
            id: String,
            key: ProposalKey,
            originChangeId: Long,
            kind: ProposalKind,
            status: ProposalStatus,
            closeReason: ProposalCloseReason?,
            content: String,
            originSequence: Long,
            metadata: String,
        ): Proposal = Proposal(id, key, originChangeId, kind, status, closeReason, content, originSequence, metadata)
    }
}
