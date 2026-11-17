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

@Component
class ReadPriorNotesHandler(
    private val meetings: EndedMeetingQueryDao,
    private val proposals: ProposalQueryDao,
    private val properties: AnalysisProperties,
    private val tasks: MeetingTaskStatusQueryDao,
    private val agendaLinks: PriorAgendaLinksReader,
) {
    fun read(noteId: String): List<PriorNote> {
        if (properties.priorNotes <= 0) return emptyList()
        val prior = meetings.findBefore(noteId, properties.priorNotes)
        val alive = prior.flatMap { it.heads }.filterNot { it.closeReason == ProposalCloseReason.RETRACTED }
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
            previousAgendas = previous.groupBy { it.source.agendaId }.mapNotNull { (source, links) ->
                links.singleOrNull()?.let { source to it.target }
            }.toMap(),
        )
    }
}
