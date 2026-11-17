package com.heymoa.agentdelegation.application

import com.heymoa.note.application.NoteAccessHandler.NoteWithProject
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.project.application.ProjectRepository
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component

@Component
class AgentMeetingScopeHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val projectViews: ProjectReader,
    private val notes: NoteRepository,
) {
    fun requireNote(userId: String, workspaceId: String, meetingId: String): Note =
        requireNoteWithProject(userId, workspaceId, meetingId).note

    fun requireNoteWithProject(userId: String, workspaceId: String, meetingId: String): NoteWithProject {
        access.requireMember(workspaceId, userId)
        val note = notes.findById(meetingId) ?: throw NoteNotFoundException()
        val project = projectViews.findById(note.projectId)?.takeIf { it.workspaceId == workspaceId }
            ?: throw NoteNotFoundException()
        return NoteWithProject(note, project)
    }

    fun requireProject(userId: String, workspaceId: String, projectId: String) {
        access.requireMember(workspaceId, userId)
        projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
    }
}
