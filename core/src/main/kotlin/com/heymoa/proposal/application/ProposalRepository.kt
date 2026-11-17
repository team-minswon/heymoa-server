package com.heymoa.proposal.application

import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalCitation

interface ProposalRepository {
    fun saveChange(change: ProposalChange): ProposalChange

    fun saveProposal(proposal: Proposal): Proposal

    /** 같은 판·줄·role 이 이미 있으면 넣지 않고 false 입니다. */
    fun saveCitationIfAbsent(citation: ProposalCitation): Boolean
}
