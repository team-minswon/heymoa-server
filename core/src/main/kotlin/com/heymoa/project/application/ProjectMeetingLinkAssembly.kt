package com.heymoa.project.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.note.application.dto.AgendaHeaderProjection
import com.heymoa.note.domain.Agenda
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.proposal.domain.Proposal
import com.heymoa.shared.domain.ProposalCloseReason

/**
 * 끝난 노트들과 노트마다의 RELATIONS 결과로 회의 간 연결을 조립합니다. 읽기는 하지 않는 순수 함수입니다. 양 끝이 다
 * 그 노트들 안에 있는(철회되지 않은 명제, 남아 있는 안건) 연결만 내므로 다른 프로젝트나 창 밖을 가리키는 연결은 저절로 빠집니다.
 */
object ProjectMeetingLinkAssembly {
    /** 한 노트의 최근 RELATIONS 요청과 그 결과입니다. 안건 ref 는 그 요청이 쓴 안건 행의 출처로 풉니다. */
    data class Source(val noteId: String, val requestId: String, val links: MeetingRelationsResult)

    fun assemble(meetings: List<EndedMeeting>, sources: List<Source>): ProjectMeetingLinks {
        val heads = meetings.associate { meeting ->
            meeting.noteId to meeting.heads
                .filterNot { it.closeReason == ProposalCloseReason.RETRACTED }
                .associateBy { it.key.proposalId }
        }
        val agendas = meetings.associate { meeting ->
            meeting.noteId to meeting.agendas.map { agenda ->
                AgendaHeaderProjection(requireNotNull(agenda.id), agenda.title, agenda.completed, null, agenda.origin)
            }
        }
        val links =
            connections(meetings.map { it.noteId }, meetings.associate { it.noteId to it.heads }, agendas, sources)
        val notes = meetings.map { meeting ->
            val alive = heads.getValue(meeting.noteId).keys
            ProjectMeetingLinks.Note(
                meeting.noteId,
                meeting.title,
                meeting.startedAt,
                meeting.agendas.map { agenda ->
                    ProjectMeetingLinks.Agenda(
                        requireNotNull(agenda.id),
                        agenda.title,
                        agenda.completed,
                        agenda.proposalIds.filter(alive::contains),
                    )
                },
            )
        }
        return ProjectMeetingLinks(notes, links.meetingLinks, links.agendaLinks)
    }

    data class Connections(
        val meetingLinks: List<ProjectMeetingLinks.MeetingLink>,
        val agendaLinks: List<ProjectMeetingLinks.AgendaLink>,
    )

    /** 선택한 연결의 끝점만 받아 기존 회의 순서·철회·안건 출처 규칙을 적용합니다. */
    fun connections(
        orderedNoteIds: List<String>,
        proposals: Map<String, List<Proposal>>,
        agendas: Map<String, List<AgendaHeaderProjection>>,
        sources: List<Source>,
    ): Connections {
        val heads = proposals.mapValues { (_, values) ->
            values.filterNot { it.closeReason == ProposalCloseReason.RETRACTED }.associateBy { it.key.proposalId }
        }
        // 연결은 앞선 회의로만 향합니다. orderedNoteIds 는 최근 순이라 자리가 뒤일수록 앞선 회의입니다. 자기 회의나 더 나중 회의를 가리키면 뺍니다
        val position = orderedNoteIds.withIndex().associate { (index, noteId) -> noteId to index }
        fun earlier(target: String, source: String) = (position[target] ?: -1) > (position[source] ?: Int.MAX_VALUE)

        fun endpoint(noteId: String, proposalId: String) = heads[noteId]?.get(proposalId)?.let { head ->
            ProjectMeetingLinks.Endpoint(noteId, head.key.proposalId, head.key.revision, head.kind, head.content)
        }

        val meetingLinks = sources.flatMap { source ->
            source.links.meetingLinks.mapNotNull { link ->
                if (!earlier(link.targetNoteId, source.noteId)) return@mapNotNull null
                val from = endpoint(source.noteId, link.source.proposalId) ?: return@mapNotNull null
                val to = endpoint(link.targetNoteId, link.target.proposalId) ?: return@mapNotNull null
                ProjectMeetingLinks.MeetingLink(link.kind, link.reason, link.evidenceSequences, from, to)
            }
        }
        val agendaLinks = sources.flatMap { source ->
            source.links.agendaLinks.mapNotNull { link ->
                if (!earlier(link.targetNoteId, source.noteId)) return@mapNotNull null
                val from = sourceAgenda(agendas[source.noteId].orEmpty(), source.requestId, link)
                    ?: return@mapNotNull null
                if (agendas[link.targetNoteId].orEmpty().none {
                        it.agendaId == link.targetAgendaId
                    }
                ) {
                    return@mapNotNull null
                }
                ProjectMeetingLinks.AgendaLink(
                    ProjectMeetingLinks.AgendaEnd(source.noteId, from),
                    ProjectMeetingLinks.AgendaEnd(link.targetNoteId, link.targetAgendaId),
                )
            }
        }
        return Connections(meetingLinks, agendaLinks)
    }

    /** [noteId] 가 출발이나 도착인 연결과, 그 연결의 양 끝 노트(와 그 노트 자신)만 남깁니다. */
    fun around(all: ProjectMeetingLinks, noteId: String): ProjectMeetingLinks {
        val meetingLinks = all.meetingLinks.filter { it.source.noteId == noteId || it.target.noteId == noteId }
        val agendaLinks = all.agendaLinks.filter { it.source.noteId == noteId || it.target.noteId == noteId }
        val kept = setOf(noteId) +
            meetingLinks.flatMap { listOf(it.source.noteId, it.target.noteId) } +
            agendaLinks.flatMap { listOf(it.source.noteId, it.target.noteId) }
        return ProjectMeetingLinks(all.notes.filter { it.noteId in kept }, meetingLinks, agendaLinks)
    }

    /** 출발 안건. agendaId 와 ref 중 정확히 하나여야 합니다. */
    private fun sourceAgenda(
        agendas: List<AgendaHeaderProjection>,
        requestId: String,
        link: MeetingRelationsResult.AgendaLink,
    ): String? = when {
        (link.sourceAgendaId == null) == (link.sourceRef == null) -> null
        link.sourceAgendaId != null -> link.sourceAgendaId.takeIf { id -> agendas.any { it.agendaId == id } }
        else -> agendas.firstOrNull { it.origin == Agenda.Origin(requestId, checkNotNull(link.sourceRef)) }?.agendaId
    }
}
