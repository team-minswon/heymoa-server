package com.heymoa.project.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeleteProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
    private val noteRepository: NoteRepository,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String, projectId: String) {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        val project = projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        if (noteRepository.existsByProjectId(projectId)) {
            throw ProjectHasNotesException()
        }
        projectRepository.delete(project)
    }
}
