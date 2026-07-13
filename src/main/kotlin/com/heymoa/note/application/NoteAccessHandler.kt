package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.springframework.stereotype.Component

@Component
class NoteAccessHandler(
    private val noteRepository: NoteRepository,
    private val projectRepository: ProjectRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    fun requireProjectMember(userId: String, projectId: String): Project {
        val project = projectRepository.findById(projectId) ?: throw ProjectNotFoundException()
        return requireProjectMember(project, userId)
    }

    fun requireNoteMember(userId: String, noteId: String): Note {
        val note = noteRepository.findById(noteId) ?: throw NoteNotFoundException()
        return requireNoteMember(note, userId)
    }

    fun requireNoteMemberForUpdate(userId: String, noteId: String): Note {
        val note = noteRepository.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        return requireNoteMember(note, userId)
    }

    private fun requireNoteMember(note: Note, userId: String): Note {
        requireProjectMember(userId, note.projectId)
        return note
    }

    private fun requireProjectMember(project: Project, userId: String): Project {
        workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        return project
    }
}
