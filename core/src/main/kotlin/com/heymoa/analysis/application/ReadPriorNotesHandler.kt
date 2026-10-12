package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.PriorNote
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component

/**
 * 같은 프로젝트에서 이 노트보다 먼저 시작해 끝난 노트들을 회의 간 연결의 입력으로 모읍니다. 최근 시작 순입니다.
 * 앞선 노트마다 안건 행과 철회를 뺀 명제 현재 판, 명제당 앞쪽 근거 발화를 싣습니다. 안건 행이 없는 옛 노트는 안건이 빕니다.
 */
@Component
class ReadPriorNotesHandler(
    private val notes: NoteRepository,
    private val noteQuery: NoteQueryDao,
    private val agendas: AgendaRepository,
    private val proposals: ProposalQueryDao,
    private val properties: AnalysisProperties,
) {
    fun read(noteId: String): List<PriorNote> {
        notes.findById(noteId) ?: throw NoteNotFoundException()
        return noteQuery.findEndedBefore(noteId, properties.priorNotes).map { prior ->
            val (retractedHeads, heads) = proposals.findHeads(prior.noteId)
                .partition { it.closeReason == ProposalCloseReason.RETRACTED }
            val retracted = retractedHeads.map { it.key.proposalId }.toSet()
            val evidence = proposals.findCitations(heads.map { it.key.proposalId })
                .groupBy { it.proposalId }
                .mapValues { (_, rows) ->
                    rows.distinctBy { it.sequence }
                        .sortedBy { it.sequence }
                        .take(properties.priorEvidenceLines)
                        .map { PriorNote.Evidence(it.sequence, it.text) }
                }
            PriorNote(
                noteId = prior.noteId,
                startedAt = prior.startedAt,
                agendas = agendas.findAllByNoteId(prior.noteId).map { it.without(retracted) },
                proposals = heads.map { head ->
                    PriorNote.Proposal(
                        head.key.proposalId,
                        head.key.revision,
                        head.kind,
                        head.content,
                        head.status,
                        evidence[head.key.proposalId].orEmpty(),
                    )
                },
            )
        }
    }
}
