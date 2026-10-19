package com.heymoa.project.application

import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.EndedMeetingHeader
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.shared.domain.ProposalCloseReason

/**
 * 끝난 노트들과 노트마다의 RELATIONS 결과로 회의 간 연결을 조립합니다. 읽기는 하지 않는 순수 함수입니다. 양 끝이 다
 * 그 노트들 안에 있는(철회되지 않은 명제, 남아 있는 안건) 연결만 내므로 다른 프로젝트나 창 밖을 가리키는 연결은 저절로 빠집니다.
 */
object ProjectMeetingLinkAssembly {
    /** 한 노트의 최근 성공 RELATIONS입니다. 요청 id는 옛 안건 연결의 ref를 푸는 출처입니다. */
    data class Source(val noteId: String, val requestId: String, val links: MeetingRelationsResult)

    fun assemble(
        meetings: List<EndedMeeting>,
        sources: List<Source>,
        approved: List<ProjectKnowledgeItem>,
        revisions: Map<String, List<Proposal>>,
        agendaLinks: List<ProjectMeetingLinks.AgendaLink>,
    ): ProjectMeetingLinks {
        val heads = meetings.associate { it.noteId to it.heads }
        val connections = connections(
            meetings.map { EndedMeetingHeader(it.noteId, it.title, it.startedAt) },
            heads,
            sources,
            approved,
            revisions,
        )
        val notes = meetings.map { meeting ->
            val alive = heads.getValue(meeting.noteId).filterNot {
                it.closeReason == ProposalCloseReason.RETRACTED
            }.map { it.key.proposalId }.toSet()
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
        return ProjectMeetingLinks(notes, connections.meetingLinks, agendaLinks, connections.conflicts)
    }

    data class Connections(
        val meetingLinks: List<ProjectMeetingLinks.MeetingLink>,
        val conflicts: List<ProjectMeetingLinks.MeetingLink>,
    )

    /** 선택한 끝점만으로 정본과 같은 판·철회·시간 규칙을 적용합니다. */
    fun connections(
        meetings: List<EndedMeetingHeader>,
        proposals: Map<String, List<Proposal>>,
        sources: List<Source>,
        approved: List<ProjectKnowledgeItem>,
        revisions: Map<String, List<Proposal>>,
    ): Connections {
        val heads = proposals.mapValues { (_, values) ->
            values
                .filterNot { it.closeReason == ProposalCloseReason.RETRACTED }
                .associateBy { it.key.proposalId }
        }

        // meetings 는 최근 순입니다. 같은 회의와 앞선 회의의 명제, 같은 프로젝트의 승격 항목을 허용합니다.
        val position = meetings.withIndex().associate { (index, meeting) -> meeting.noteId to index }
        val starts = meetings.associate { it.noteId to it.startedAt }
        fun earlier(target: String, source: String) = (position[target] ?: -1) > (position[source] ?: Int.MAX_VALUE) &&
            starts[target]?.let { it.isBefore(starts.getValue(source)) } == true

        val exact = proposals.mapValues { (noteId, values) ->
            (values + revisions[noteId].orEmpty()).associateBy { it.key }
        }
        fun endpoint(noteId: String, reference: MeetingAnalysisReference): ProjectMeetingLinks.Endpoint? {
            if (reference.revision < 1 || reference.proposalId !in heads[noteId].orEmpty()) return null
            val proposal = exact[noteId]?.get(ProposalKey(reference.proposalId, reference.revision))
                ?: return null
            return ProjectMeetingLinks.Endpoint(
                noteId,
                reference.proposalId,
                reference.revision,
                proposal.kind,
                proposal.content,
            )
        }

        val approvedByReference = approved.associateBy { it.reference }
        fun linkOf(source: Source, link: MeetingRelationsResult.MeetingLink): ProjectMeetingLinks.MeetingLink? {
            val from = endpoint(source.noteId, link.source) ?: return null
            val to = if (link.approvedTarget != null) {
                val reference = link.approvedTarget
                val item = approvedByReference[reference]
                    ?: return null
                ProjectMeetingLinks.Endpoint(
                    null,
                    null,
                    reference.revision,
                    item.kind,
                    item.content,
                    "APPROVED",
                    reference.itemId,
                )
            } else {
                val targetNoteId = link.targetNoteId ?: return null
                val target = link.target ?: return null
                if (targetNoteId != source.noteId && !earlier(targetNoteId, source.noteId)) return null
                if (targetNoteId == source.noteId && target.proposalId == link.source.proposalId) return null
                endpoint(targetNoteId, target) ?: return null
            }
            // 저장된 AI 선택의 판과 종류를 보존합니다. 최신 판으로 대상을 바꾸지 않습니다.
            return ProjectMeetingLinks.MeetingLink(
                link.kind,
                link.reason,
                link.evidenceSequences,
                from,
                to,
            )
        }
        val meetingLinks = sources.flatMap { source -> source.links.meetingLinks.mapNotNull { linkOf(source, it) } }
        val conflicts = sources.flatMap { source -> source.links.conflicts.mapNotNull { linkOf(source, it) } }
        return Connections(meetingLinks, conflicts)
    }

    /** [noteId] 가 출발이나 도착인 연결과, 그 연결의 양 끝 노트(와 그 노트 자신)만 남깁니다. */
    fun around(all: ProjectMeetingLinks, noteId: String): ProjectMeetingLinks {
        val meetingLinks = all.meetingLinks.filter { it.source.noteId == noteId || it.target.noteId == noteId }
        val conflicts = all.conflicts.filter { it.source.noteId == noteId || it.target.noteId == noteId }
        val agendaLinks = all.agendaLinks.filter { it.source.noteId == noteId || it.target.noteId == noteId }
        val kept = setOf(noteId) +
            (meetingLinks + conflicts).flatMap { listOfNotNull(it.source.noteId, it.target.noteId) } +
            agendaLinks.flatMap { listOf(it.source.noteId, it.target.noteId) }
        return ProjectMeetingLinks(all.notes.filter { it.noteId in kept }, meetingLinks, agendaLinks, conflicts)
    }
}
