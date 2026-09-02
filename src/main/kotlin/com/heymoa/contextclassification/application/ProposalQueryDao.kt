package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ProposalCitationRowProjection
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.Proposal
import com.heymoa.contextclassification.domain.ProposalChange

interface ProposalQueryDao {
    /** 노트의 명제마다 가장 높은 판. 태어난 줄 순. */
    fun findHeads(noteId: String): List<Proposal>

    fun findOpenHeads(noteId: String): List<Proposal> = findHeads(noteId).filter {
        it.status ==
            ContextCandidateStatus.OPEN
    }

    fun findAllByProposalId(noteId: String, proposalId: String): List<Proposal>

    fun findByOriginChangeId(changeId: Long): List<Proposal>

    fun findChangesByIds(changeIds: Collection<Long>): List<ProposalChange>

    /** run 이 만든 변경의 id. 저장 순. */
    fun findChangeIdsByRunId(runId: String): List<Long>

    /** 판들의 인용을 전사 줄과 함께. 줄 순서. */
    fun findCitations(proposalIds: Collection<String>): List<ProposalCitationRowProjection>

    /** 명제가 어느 판에서든 인용한 가장 뒤의 전사 줄. 인용이 없는 명제는 빠진다. */
    fun findLastCitedSequences(proposalIds: Collection<String>): Map<String, Long>
}
