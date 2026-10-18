package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.domain.ProposalKind
import java.time.Instant

/** 프로젝트 회의 간 연결. 웹 프로젝트 화면과 채팅 도구가 같은 모양으로 읽습니다. */
data class ProjectMeetingLinksResponse(
    val notes: List<NoteResponse>,
    val meetingLinks: List<MeetingLinkResponse>,
    val agendaLinks: List<AgendaLinkResponse>,
    val conflicts: List<MeetingLinkResponse> = emptyList(),
) {
    data class NoteResponse(
        val noteId: String,
        val title: String,
        val startedAt: Instant,
        val agendas: List<AgendaResponse>,
    )

    data class AgendaResponse(
        val agendaId: String,
        val title: String,
        val completed: Boolean,
        val proposalIds: List<String>,
    )

    data class MeetingLinkResponse(
        val kind: String,
        val reason: String,
        val evidenceSequences: List<Long>,
        val source: EndpointResponse,
        val target: EndpointResponse,
    )

    @JsonInclude(JsonInclude.Include.NON_NULL)
    data class EndpointResponse(
        val noteId: String?,
        val proposalId: String?,
        val revision: Long,
        val proposalKind: ProposalKind,
        val content: String,
        val type: String? = null,
        val itemId: String? = null,
    )

    data class AgendaLinkResponse(val source: AgendaEndResponse, val target: AgendaEndResponse)

    data class AgendaEndResponse(val noteId: String, val agendaId: String)

    companion object {
        fun from(links: ProjectMeetingLinks) = ProjectMeetingLinksResponse(
            links.notes.map { note ->
                NoteResponse(
                    note.noteId,
                    note.title,
                    note.startedAt,
                    note.agendas.map { AgendaResponse(it.agendaId, it.title, it.completed, it.proposalIds) },
                )
            },
            links.meetingLinks.map {
                MeetingLinkResponse(it.kind, it.reason, it.evidenceSequences, endpoint(it.source), endpoint(it.target))
            },
            links.agendaLinks.map {
                AgendaLinkResponse(
                    AgendaEndResponse(it.source.noteId, it.source.agendaId),
                    AgendaEndResponse(it.target.noteId, it.target.agendaId),
                )
            },
            links.conflicts.map {
                MeetingLinkResponse(it.kind, it.reason, it.evidenceSequences, endpoint(it.source), endpoint(it.target))
            },
        )

        private fun endpoint(endpoint: ProjectMeetingLinks.Endpoint) = EndpointResponse(
            endpoint.noteId,
            endpoint.proposalId,
            endpoint.revision,
            endpoint.proposalKind,
            endpoint.content,
            endpoint.type,
            endpoint.itemId,
        )
    }
}
