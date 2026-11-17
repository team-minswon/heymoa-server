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
