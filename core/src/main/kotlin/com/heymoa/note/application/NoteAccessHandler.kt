package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.ProjectView
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component

@Component
class NoteAccessHandler(
    private val noteRepository: NoteRepository,
    private val projectReader: ProjectReader,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    fun requireProjectMember(userId: String, projectId: String): ProjectView {
        val project = projectReader.findById(projectId) ?: throw ProjectNotFoundException()
        return requireProjectMember(project, userId)
    }

    fun requireProjectMemberForNoteCreation(userId: String, projectId: String): ProjectView {
        val project = projectReader.findByIdForShare(projectId) ?: throw ProjectNotFoundException()
        return requireProjectMember(project, userId)
    }

    fun requireNoteMember(userId: String, noteId: String): Note = requireNoteWithProject(userId, noteId).note

    fun requireNoteAdminForDeletion(userId: String, noteId: String): NoteWithProject {
        val initial = requireNoteWithProject(userId, noteId)
        val project = projectReader.findByIdForUpdate(initial.project.id) ?: throw ProjectNotFoundException()
        val note = noteRepository.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        val member = workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        if (member.role != WorkspaceMemberRole.ADMIN) throw WorkspaceAccessDeniedException()
        return NoteWithProject(note, project)
    }

    fun lockNoteForSystemDeletion(noteId: String): NoteWithProject? {
        val note = noteRepository.findById(noteId) ?: return null
        val project = projectReader.findByIdForUpdate(note.projectId) ?: return null
        val locked = noteRepository.findByIdForUpdate(noteId) ?: return null
        return NoteWithProject(locked, project)
    }

    fun requireNoteWithProject(userId: String, noteId: String): NoteWithProject {
        val note = noteRepository.findById(noteId) ?: throw NoteNotFoundException()
        return NoteWithProject(note, requireProjectMember(userId, note.projectId))
    }

    fun requireNoteProjectForUpdate(userId: String, noteId: String): ProjectView =
        requireNoteWithProjectForUpdate(userId, noteId).project

    fun requireNoteMemberForUpdate(userId: String, noteId: String): Note =
        requireNoteWithProjectForUpdate(userId, noteId).note

    fun requireNoteWithProjectForUpdate(userId: String, noteId: String): NoteWithProject {
        val note = noteRepository.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        val project = projectReader.findById(note.projectId) ?: throw ProjectNotFoundException()
        workspaceMemberRepository.findByWorkspaceIdAndUserIdForShare(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        return NoteWithProject(note, project)
    }

    private fun requireProjectMember(project: ProjectView, userId: String): ProjectView {
        workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        return project
    }

    data class NoteWithProject(val note: Note, val project: ProjectView)
}
