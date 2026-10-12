package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAssigneeReference
import com.heymoa.analysis.application.dto.PriorNote
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * 같은 프로젝트에서 이 노트보다 먼저 시작해 끝난 노트들을 회의 간 연결의 입력으로 모읍니다. 최근 시작 순입니다.
 * 앞선 노트마다 안건 행과 철회를 뺀 명제 현재 판, 명제당 앞쪽 근거 발화와 그 화자를 싣습니다. 화자는 이번 노트 입력과 같은
 * 꼴(`label:` 라벨과 사람이 지정한 이름)입니다. 안건 행이 없는 옛 노트는 안건이 빕니다.
 */
@Component
class ReadPriorNotesHandler(
    private val notes: NoteRepository,
    private val noteQuery: NoteQueryDao,
    private val agendas: AgendaRepository,
    private val proposals: ProposalQueryDao,
    private val segments: TranscriptSegmentRepository,
    private val speakerAssignments: SpeakerAssignmentRepository,
    private val properties: AnalysisProperties,
) {
    /** 설정의 노트 수가 0 이면 아무것도 읽지 않습니다(요청 본문에 칸이 실리지 않습니다). */
    fun read(noteId: String): List<PriorNote> {
        if (properties.priorNotes <= 0) return emptyList()
        notes.findById(noteId) ?: throw NoteNotFoundException()
        return noteQuery.findEndedBefore(noteId, properties.priorNotes).map { prior ->
            read(prior.noteId, prior.startedAt)
        }
    }

    private fun read(noteId: String, startedAt: Instant): PriorNote {
        val (retractedHeads, heads) = proposals.findHeads(noteId)
            .partition { it.closeReason == ProposalCloseReason.RETRACTED }
        val retracted = retractedHeads.map { it.key.proposalId }.toSet()
        val cited = proposals.findCitations(heads.map { it.key.proposalId })
            .groupBy { it.proposalId }
            .mapValues { (_, rows) ->
                rows.distinctBy { it.sequence }.sortedBy { it.sequence }.take(properties.priorEvidenceLines)
            }
        val labels = segments.findAllByNoteIdAndIdIn(noteId, cited.values.flatten().map { it.segmentId }.toSet())
            .associate { requireNotNull(it.id) to it.speakerLabel }
        val names = speakerAssignments.findAssignedByNoteId(noteId).associate { it.speakerLabel to it.name }
        fun speakerId(segmentId: String) = labels[segmentId]?.let { MeetingAssigneeReference.LABEL_PREFIX + it }
        return PriorNote(
            noteId = noteId,
            startedAt = startedAt,
            agendas = agendas.findAllByNoteId(noteId).map { it.without(retracted) },
            proposals = heads.map { head ->
                PriorNote.Proposal(
                    head.key.proposalId,
                    head.key.revision,
                    head.kind,
                    head.content,
                    head.status,
                    cited[head.key.proposalId].orEmpty().map {
                        PriorNote.Evidence(it.sequence, speakerId(it.segmentId), it.text)
                    },
                )
            },
            speakers = labels.values.filterNotNull().distinct().sorted().map {
                PriorNote.Speaker(MeetingAssigneeReference.LABEL_PREFIX + it, names[it])
            },
        )
    }
}
