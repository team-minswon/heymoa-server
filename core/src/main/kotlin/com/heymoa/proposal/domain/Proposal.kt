package com.heymoa.proposal.domain

import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

/**
 * 명제의 판 하나. 고치면 다음 판을 새로 넣고 이 행은 바뀌지 않는다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `ProposalEntity` 가 한다(APP-985). [id] 는 저장 전에는 null 이다.
 */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 저장된 내용은 이미 정규화돼 있어 다시 만지지 않는다. */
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
