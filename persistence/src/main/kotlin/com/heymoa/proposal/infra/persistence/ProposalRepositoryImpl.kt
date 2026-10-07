package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.ProposalRepository
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalCitation
import org.springframework.stereotype.Repository

@Repository
class ProposalRepositoryImpl(
    private val changeJpaRepository: ProposalChangeJpaRepository,
    private val proposalJpaRepository: ProposalJpaRepository,
    private val citationJpaRepository: ProposalCitationJpaRepository,
) : ProposalRepository {
    override fun saveChange(change: ProposalChange): ProposalChange = changeJpaRepository.saveAndFlush(change)

    override fun saveProposal(proposal: Proposal): Proposal = proposalJpaRepository.save(proposal)

    override fun saveCitationIfAbsent(citation: ProposalCitation): Boolean {
        if (citationJpaRepository.existsByKey(citation.key)) return false
        citationJpaRepository.save(citation)
        return true
    }
}
