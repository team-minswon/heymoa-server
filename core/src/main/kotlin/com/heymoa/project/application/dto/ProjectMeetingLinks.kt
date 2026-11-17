package com.heymoa.project.application.dto

import com.heymoa.analysis.application.ReadMeetingAgendaLinksHandler
import com.heymoa.shared.domain.ProposalKind
import java.time.Instant

data class ProjectMeetingLinks(
    val notes: List<Note>,
    val meetingLinks: List<MeetingLink>,
    val agendaLinks: List<AgendaLink>,
    val conflicts: List<MeetingLink> = emptyList(),
) {
    data class Note(val noteId: String, val title: String, val startedAt: Instant, val agendas: List<Agenda>)

    data class Agenda(val agendaId: String, val title: String, val completed: Boolean, val proposalIds: List<String>)

    data class MeetingLink(
        val kind: String,
        val reason: String,
        val evidenceSequences: List<Long>,
        val source: Endpoint,
        val target: Endpoint,
    )

    data class Endpoint(
        val noteId: String?,
        val proposalId: String?,
        val revision: Long,
        val proposalKind: ProposalKind,
        val content: String,
        val type: String? = null,
        val itemId: String? = null,
    )

    data class AgendaLink(val source: AgendaEnd, val target: AgendaEnd) {
        companion object {
            fun of(link: ReadMeetingAgendaLinksHandler.Link) = AgendaLink(
                AgendaEnd(link.source.noteId, link.source.agendaId),
                AgendaEnd(link.target.noteId, link.target.agendaId),
            )
        }
    }

    data class AgendaEnd(val noteId: String, val agendaId: String)
}
