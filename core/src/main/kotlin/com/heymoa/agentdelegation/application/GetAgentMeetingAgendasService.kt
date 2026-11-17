package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentAgendaSection
import com.heymoa.agentdelegation.application.dto.AgentMeetingAgendas
import com.heymoa.agentdelegation.application.dto.AgentSentence
import com.heymoa.note.application.NoteAgendasHandler
import com.heymoa.note.domain.Agenda
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentMeetingAgendasService(
    private val scope: AgentMeetingScopeHandler,
    private val agendas: NoteAgendasHandler,
    private val reviews: AgentMeetingReviewReader,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, meetingId: String): AgentMeetingAgendas {
        scope.requireNote(userId, workspaceId, meetingId)
        val review = reviews.read(meetingId)
        fun sentences(sentences: List<Agenda.Sentence>) =
            sentences.map { AgentSentence(it.text, review.readableItemIdsOfProposals(it.proposalIds)) }

        val sections = agendas.read(meetingId).agendas.map {
            AgentAgendaSection(
                agendaId = it.id,
                title = it.title,
                completed = it.completed,
                summary = it.summary,
                description = sentences(it.description),
                conclusions = sentences(it.conclusions),
                openItems = sentences(it.openItems),
            )
        }
        return AgentMeetingAgendas(review.state, sections)
    }
}
