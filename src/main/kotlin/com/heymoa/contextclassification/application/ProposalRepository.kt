package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.Proposal
import com.heymoa.contextclassification.domain.ProposalChange
import com.heymoa.contextclassification.domain.ProposalCitation

interface ProposalRepository {
    fun saveChange(change: ProposalChange): ProposalChange

    fun saveProposal(proposal: Proposal): Proposal

    /** 같은 판·줄·role 이 이미 있으면 넣지 않고 false 다. */
    fun saveCitationIfAbsent(citation: ProposalCitation): Boolean
}
