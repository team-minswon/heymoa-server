package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentLinkEvidence
import com.heymoa.agentdelegation.application.dto.AgentMeetingLink
import com.heymoa.agentdelegation.application.dto.AgentProjectMeetingLinks
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.ProjectMeetingLinksHandler
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 이름이 `GetAgentMeetingLinksService` 가 아닌 것은 같은 단순 이름의 `agentcontext` 서비스와 빈 이름이 겹치기 때문입니다. */
@Service
class GetAgentProjectMeetingLinksService(
    private val scope: AgentMeetingScopeHandler,
    private val notes: NoteRepository,
    private val links: ProjectMeetingLinksHandler,
    private val segments: TranscriptSegmentRepository,
    private val properties: AnalysisProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        meetingId: String?,
    ): AgentProjectMeetingLinks {
        scope.requireProject(userId, workspaceId, projectId)
        if (meetingId != null && notes.findById(meetingId)?.projectId != projectId) throw NoteNotFoundException()
        val found = links.read(projectId, meetingId)

        val all = found.meetingLinks + found.conflicts
        val segmentsBySource = all.mapNotNull { link -> link.source.noteId?.let { it to link.evidenceSequences } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (noteId, sequences) ->
                segments.findAllByNoteIdAndSequenceIn(noteId, sequences.flatten().toSet()).associateBy { it.sequence }
            }
        fun withEvidence(link: ProjectMeetingLinks.MeetingLink): AgentMeetingLink {
            val source = link.source.noteId
            val bySequence = source?.let { segmentsBySource[it] }.orEmpty()
            val evidence = link.evidenceSequences.mapNotNull { sequence ->
                bySequence[sequence]?.let {
                    AgentLinkEvidence(checkNotNull(source), checkNotNull(it.id), it.startedAtMs)
                }
            }
            return AgentMeetingLink(link, evidence)
        }
        return AgentProjectMeetingLinks(
            projectId = projectId,
            recentEndedMeetings = properties.meetingLinkNotes,
            meetings = found.notes,
            links = found.meetingLinks.map(::withEvidence),
            conflicts = found.conflicts.map(::withEvidence),
            agendaLinks = found.agendaLinks,
        )
    }
}
