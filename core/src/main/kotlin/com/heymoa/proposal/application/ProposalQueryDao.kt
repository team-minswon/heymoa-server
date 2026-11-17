package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

interface ProposalQueryDao {
    fun page(
        noteId: String,
        currentOnly: Boolean,
        kind: ProposalKind?,
        status: ProposalStatus?,
        after: ProposalKey?,
        limit: Int,
        agendaId: String? = null,
        proposalIds: Collection<String>? = null,
    ): List<Proposal>

    fun ranked(
        noteId: String,
        keys: List<ProposalKey>,
        currentOnly: Boolean,
        kind: ProposalKind?,
        status: ProposalStatus?,
        agendaId: String?,
        limit: Int,
    ): List<Proposal>

    fun revisionsByKeys(noteId: String, keys: Collection<ProposalKey>): List<Proposal>

    fun citationPage(
        noteId: String,
        key: ProposalKey,
        afterCitationId: String?,
        limit: Int,
    ): List<ProposalCitationRowProjection>

    fun findHeads(noteId: String): List<Proposal>

    fun findOpenHeads(noteId: String): List<Proposal> = findHeads(noteId).filter {
        it.status ==
            ProposalStatus.OPEN
    }

    fun findAllByProposalId(noteId: String, proposalId: String): List<Proposal>

    fun findByOriginChangeId(changeId: Long): List<Proposal>

    fun findChangesByIds(changeIds: Collection<Long>): List<ProposalChange>

    fun findChangeIdsByRunId(runId: String): List<Long>

    fun findCitations(proposalIds: Collection<String>): List<ProposalCitationRowProjection>

    fun findLastCitedSequences(proposalIds: Collection<String>): Map<String, Long>
}
