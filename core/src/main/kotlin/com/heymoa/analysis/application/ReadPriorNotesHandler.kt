package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.MeetingAssigneeReference
import com.heymoa.analysis.application.dto.PriorNote
import com.heymoa.analysis.application.dto.SegmentSpeaker
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component

/**
 * 같은 프로젝트에서 이 노트보다 먼저 시작해 끝난 노트들을 회의 간 연결의 입력으로 모읍니다. 최근 시작 순입니다.
 * 앞선 노트마다 안건 행과 철회를 뺀 명제 현재 판, 명제당 앞쪽 근거 발화와 그 화자를 싣습니다. 화자는 이번 노트 입력과 같은
 * 꼴(`label:` 라벨과 사람이 지정한 이름)입니다. 안건 행이 없는 옛 노트는 안건이 빕니다. 노트 수와 상관없이 표마다 한 번씩 읽습니다.
 */
@Component
class ReadPriorNotesHandler(
    private val meetings: EndedMeetingQueryDao,
    private val proposals: ProposalQueryDao,
    private val properties: AnalysisProperties,
    private val tasks: MeetingTaskStatusQueryDao,
    private val agendaLinks: PriorAgendaLinksReader,
) {
    /** 설정의 노트 수가 0 이면 아무것도 읽지 않습니다(요청 본문에 칸이 실리지 않습니다). */
    fun read(noteId: String): List<PriorNote> {
        if (properties.priorNotes <= 0) return emptyList()
        val prior = meetings.findBefore(noteId, properties.priorNotes)
        val alive = prior.flatMap { it.heads }.filterNot { it.closeReason == ProposalCloseReason.RETRACTED }
        // 근거는 지금 판의 인용만 씁니다. 고친 명제의 옛 판 인용은 지금 본문의 근거가 아닙니다
        val current = alive.associate { it.key.proposalId to it.key.revision }
        val evidence = proposals.findCitations(alive.map { it.key.proposalId })
            .filter { current[it.proposalId] == it.revision }
            .groupBy { it.proposalId }
            .mapValues { (_, rows) ->
                rows.distinctBy { it.sequence }.sortedBy { it.sequence }.take(properties.priorEvidenceLines)
            }
        val speakers = meetings.findSpeakers(evidence.values.flatten().map { it.segmentId }.toSet())
        val taskStatuses = if (properties.finalSummaryInputs) {
            tasks.findByNoteIds(prior.map { it.noteId })
        } else {
            emptyMap()
        }
        val previous = if (properties.finalSummaryInputs) {
            agendaLinks.read(noteId, prior).groupBy { it.source.noteId }
        } else {
            emptyMap()
        }
        return prior.map { priorNote(it, evidence, speakers, taskStatuses, previous[it.noteId].orEmpty()) }
    }

    private fun priorNote(
        meeting: EndedMeeting,
        evidence: Map<String, List<ProposalCitationRowProjection>>,
        speakers: Map<String, SegmentSpeaker>,
        taskStatuses: Map<String, KnowledgeTaskStatus>,
        previous: List<ReadMeetingAgendaLinksHandler.Link>,
    ): PriorNote {
        val (retracted, heads) = meeting.heads.partition { it.closeReason == ProposalCloseReason.RETRACTED }
        val retractedIds = retracted.map { it.key.proposalId }.toSet()
        val cited = heads.associate { it.key.proposalId to evidence[it.key.proposalId].orEmpty() }
        val noteSpeakers = cited.values.flatten().mapNotNull { speakers[it.segmentId] }.distinctBy { it.label }
        return PriorNote(
            noteId = meeting.noteId,
            startedAt = meeting.startedAt,
            agendas = meeting.agendas.map { it.without(retractedIds) },
            proposals = heads.map { head ->
                PriorNote.Proposal(
                    head.key.proposalId,
                    head.key.revision,
                    head.kind,
                    head.content,
                    head.status,
                    cited.getValue(head.key.proposalId).map { row ->
                        val speakerId = speakers[row.segmentId]?.let {
                            MeetingAssigneeReference.LABEL_PREFIX + it.label
                        }
                        PriorNote.Evidence(row.sequence, speakerId, row.text)
                    },
                    taskStatus = taskStatuses[head.key.proposalId].takeIf { head.kind == ProposalKind.ACTION_ITEM },
                )
            },
            speakers = noteSpeakers.sortedBy { it.label }.map {
                PriorNote.Speaker(MeetingAssigneeReference.LABEL_PREFIX + it.label, it.name)
            },
            // 옛 단일 previous 계약에서는 다중 선행을 임의 선택하지 않습니다. 전용 재연결은 배열을 사용합니다.
            previousAgendas = previous.groupBy { it.source.agendaId }.mapNotNull { (source, links) ->
                links.singleOrNull()?.let { source to it.target }
            }.toMap(),
        )
    }
}
