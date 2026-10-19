package com.heymoa.project.application

import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput.Group
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.shared.domain.ProposalCloseReason
import org.springframework.stereotype.Component
import java.security.MessageDigest

@Component
class NoteDeletionReconnectionInputsHandler(
    private val meetings: EndedMeetingQueryDao,
    private val proposals: ProposalQueryDao,
    private val requests: MeetingAnalysisRequestRepository,
    private val codec: NoteDeletionReconnectionCodec,
) {
    fun build(requestId: String, projectId: String, groups: List<Group>): NoteDeletionReconnectionInput? {
        val scopes = groups.flatMap { it.predecessors + it.successors }.groupBy { it.noteId }
        val current = meetings.findReconnectionInputs(projectId, scopes.keys).associateBy { it.noteId }
        val facts = scopes.toSortedMap().map { (noteId, ranges) ->
            val meeting = current[noteId] ?: return null
            val agendaIds = ranges.flatMap { it.agendaIds }.toSet()
            val selectedAgendas = meeting.agendas.withIndex().filter { it.value.id in agendaIds }
            if (selectedAgendas.size != agendaIds.size) return null
            val proposalIds = ranges.flatMap { it.proposalIds }.toSet() +
                selectedAgendas.flatMap { it.value.proposalIds }
            val heads = meeting.heads.filter {
                it.key.proposalId in proposalIds && it.closeReason != ProposalCloseReason.RETRACTED
            }.sortedBy { it.key.proposalId }
            if (!heads.map { it.key.proposalId }.containsAll(ranges.flatMap { it.proposalIds })) return null
            val citations = proposals.findCitations(heads.map { it.key.proposalId })
            NoteDeletionReconnectionInput.Meeting(
                noteId,
                meeting.startedAt,
                requests.findLatestByNoteId(noteId)?.id,
                heads.map { head ->
                    NoteDeletionReconnectionInput.Proposition(
                        head.key.proposalId,
                        head.key.revision,
                        head.kind,
                        head.content,
                        head.status,
                        citations.filter { it.proposalId == head.key.proposalId && it.revision == head.key.revision }
                            .distinctBy { it.sequence }.sortedBy { it.sequence }
                            .map { NoteDeletionReconnectionInput.Evidence(it.sequence, it.text) },
                    )
                },
                selectedAgendas.map { (ordinal, agenda) ->
                    NoteDeletionReconnectionInput.Agenda(
                        requireNotNull(agenda.id),
                        ordinal,
                        agenda.title,
                        agenda.proposalIds.filter { id -> heads.any { it.key.proposalId == id } },
                    )
                },
            )
        }
        val body = NoteDeletionReconnectionInput(requestId, projectId, "", groups, facts)
        val digest = MessageDigest.getInstance("SHA-256").digest(codec.writeInput(body).toByteArray())
            .joinToString("") { "%02x".format(it) }
        return body.copy(inputVersion = digest)
    }
}
