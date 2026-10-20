package com.heymoa.proposal.application

import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

interface ProposalQueryDao {
    /** 원본 판을 ID·판 순서로 제한 조회합니다. 안건 소속은 철회된 명제를 제외합니다. */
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

    /** 알려진 명제 판만 직접 읽습니다. 다른 노트의 판은 반환하지 않습니다. */
    fun revisionsByKeys(noteId: String, keys: Collection<ProposalKey>): List<Proposal>

    /** 선택한 명제 판의 인용만 ID 순으로 제한 조회합니다. */
    fun citationPage(
        noteId: String,
        key: ProposalKey,
        afterCitationId: String?,
        limit: Int,
    ): List<ProposalCitationRowProjection>

    /** 노트의 명제마다 가장 높은 판. 태어난 줄 순. */
    fun findHeads(noteId: String): List<Proposal>

    fun findOpenHeads(noteId: String): List<Proposal> = findHeads(noteId).filter {
        it.status ==
            ProposalStatus.OPEN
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
