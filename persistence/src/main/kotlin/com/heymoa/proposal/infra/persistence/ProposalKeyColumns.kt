package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.ProposalKey
import jakarta.persistence.Column
import jakarta.persistence.Embeddable

/** 판 식별자의 JPA 임베디드 값이다. 도메인 값 타입 [ProposalKey] 와 열 이름·길이만 다르게 읽는 자리(관계 사건의 끝점 등)가 있다. */
@Embeddable
data class ProposalKeyColumns(
    @Column(name = "proposal_id", length = 13, nullable = false)
    val proposalId: String,
    @Column(nullable = false)
    val revision: Long,
) {
    fun toDomain(): ProposalKey = ProposalKey(proposalId, revision)

    companion object {
        fun from(key: ProposalKey): ProposalKeyColumns = ProposalKeyColumns(key.proposalId, key.revision)
    }
}
