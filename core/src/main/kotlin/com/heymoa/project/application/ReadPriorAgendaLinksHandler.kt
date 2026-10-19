package com.heymoa.project.application

import com.heymoa.analysis.application.PriorAgendaLinksReader
import com.heymoa.analysis.application.ReadMeetingAgendaLinksHandler
import com.heymoa.analysis.application.dto.EndedMeeting
import com.heymoa.analysis.application.dto.PriorNote.AgendaReference
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.dto.ProjectMeetingLinks
import org.springframework.stereotype.Component

@Component
class ReadPriorAgendaLinksHandler(
    private val notes: NoteRepository,
    private val agendas: ReadMeetingAgendaLinksHandler,
    private val reconnections: ReadNoteDeletionReconnectionsHandler,
) : PriorAgendaLinksReader {
    override fun read(noteId: String, prior: List<EndedMeeting>): List<ReadMeetingAgendaLinksHandler.Link> {
        if (prior.isEmpty()) return emptyList()
        val projectId = notes.findById(noteId)?.projectId ?: throw NoteNotFoundException()
        val original = ProjectMeetingLinks(
            prior.map { ProjectMeetingLinks.Note(it.noteId, it.title, it.startedAt, emptyList()) },
            emptyList(),
            agendas.read(prior).map {
                ProjectMeetingLinks.AgendaLink(
                    ProjectMeetingLinks.AgendaEnd(it.source.noteId, it.source.agendaId),
                    ProjectMeetingLinks.AgendaEnd(it.target.noteId, it.target.agendaId),
                )
            },
        )
        return reconnections.apply(projectId, original, prior, singleAgendaPredecessor = true).agendaLinks.map {
            ReadMeetingAgendaLinksHandler.Link(
                AgendaReference(it.source.noteId, it.source.agendaId),
                AgendaReference(it.target.noteId, it.target.agendaId),
            )
        }
    }
}
