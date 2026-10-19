package com.heymoa.project.application

import com.heymoa.analysis.application.EndedMeetingQueryDao
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.ReadMeetingAgendaLinksHandler
import com.heymoa.project.application.dto.ProjectMeetingLinks
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 프로젝트의 회의 간 연결을 모읍니다. 최근 끝난 노트 N 개를 읽고, 노트마다 RELATIONS 가 성공한 가장 최근 요청에서 연결을 꺼내
 * [ProjectMeetingLinkAssembly] 로 조립합니다. 연결은 따로 저장하지 않으므로 성공한 재분석이 곧 교체입니다(0건이면 0건으로) —
 * 재분석이 대기 중이거나 실패하면 직전 성공분이 그대로 보입니다. 연결은 되돌리기 없이 재분석으로만 고치기 때문입니다.
 */
@Component
class ProjectMeetingLinksHandler(
    private val projects: ProjectReader,
    private val meetings: EndedMeetingQueryDao,
    private val relations: MeetingRelationsResultReader,
    private val properties: AnalysisProperties,
    private val agendaLinks: ReadMeetingAgendaLinksHandler,
    private val targets: ProjectMeetingLinkTargetQueryDao,
    private val reconnections: ReadNoteDeletionReconnectionsHandler? = null,
) {
    /**
     * [noteId] 를 주면 그 노트 둘레만 남깁니다. 채팅 도구가 한 회의 둘레만 묻거나 웹이 옛 회의에 「이후 회의에서 바뀜」을 보일 때
     * 씁니다. 응답 모양은 같습니다.
     */
    @Transactional(readOnly = true)
    fun read(projectId: String, noteId: String? = null): ProjectMeetingLinks {
        val all = readLinks(projectId, properties.meetingLinkNotes)
        return noteId?.let { ProjectMeetingLinkAssembly.around(all, it) } ?: all
    }

    fun readForDeletion(projectId: String, noteId: String): ProjectMeetingLinks =
        readLinks(projectId, Int.MAX_VALUE, meetings.findLinkSourceNoteIds(projectId, noteId))

    private fun readLinks(projectId: String, limit: Int, sourceNoteIds: List<String>? = null): ProjectMeetingLinks {
        projects.findById(projectId) ?: throw ProjectNotFoundException()
        val ended = meetings.findInProject(projectId, limit)
        // 재분석의 RELATIONS 가 아직 대기 중이거나 실패했으면 그 앞의 성공한 결과를 씁니다
        val sources = meetings.findLinkCallbacks(sourceNoteIds ?: ended.map { it.noteId }).groupBy { it.noteId }
            .mapNotNull { (noteId, callbacks) ->
                callbacks.firstNotNullOfOrNull { callback ->
                    relations.relations(callback.body)
                        ?.let { ProjectMeetingLinkAssembly.Source(noteId, callback.requestId, it) }
                }
            }
        val approvedReferences = sources.flatMap { it.links.meetingLinks + it.links.conflicts }
            .mapNotNull { it.approvedTarget }.toSet()
        val approved = targets.find(projectId, approvedReferences)
        val references = sources.flatMap { it.links.meetingLinks + it.links.conflicts }
            .flatMap { listOfNotNull(it.source, it.target) }
        val revisions = meetings.findProposalRevisions(ended.map { it.noteId }, references)
        val relationSources = sources.associate {
            it.noteId to ReadMeetingAgendaLinksHandler.Source(it.requestId, it.links.agendaLinks)
        }
        val agendas = agendaLinks.read(ended, relationSources, sourceNoteIds?.toSet()).map {
            ProjectMeetingLinks.AgendaLink(
                ProjectMeetingLinks.AgendaEnd(it.source.noteId, it.source.agendaId),
                ProjectMeetingLinks.AgendaEnd(it.target.noteId, it.target.agendaId),
            )
        }
        val all = ProjectMeetingLinkAssembly.assemble(ended, sources, approved, revisions, agendas)
        return reconnections?.apply(projectId, all, ended) ?: all
    }
}
