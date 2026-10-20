package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.KnowledgeReference

data class AgentCandidateRefsRequest(
    val candidateIds: List<String> = emptyList(),
    val candidateRevisions: List<Long> = emptyList(),
    val afterCandidateIndex: Int = 0,
) {
    fun proposalKeys(): List<ProposalKey> {
        requirePaired()
        return candidateIds.mapIndexed { index, id -> ProposalKey(id, candidateRevisions[index]) }
    }

    fun knowledgeReferences(): List<KnowledgeReference> {
        requirePaired()
        return candidateIds.mapIndexed { index, id -> KnowledgeReference(id, candidateRevisions[index]) }
    }

    private fun requirePaired() {
        if (candidateIds.size != candidateRevisions.size ||
            candidateRevisions.any { it < 1 }
        ) {
            throw AgentQueryInvalidException()
        }
    }
}
