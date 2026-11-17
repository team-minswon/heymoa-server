package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.ProposalKey
import jakarta.persistence.Column
import jakarta.persistence.Embeddable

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
