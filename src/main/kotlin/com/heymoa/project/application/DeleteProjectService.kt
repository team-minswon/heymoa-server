package com.heymoa.project.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeleteProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
    private val noteRepository: NoteRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, projectId: String) {
        workspaceAccessHandler.requireManager(workspaceId, userId)
        val project = projectRepository.findByIdAndWorkspaceId(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        if (noteRepository.existsByProjectId(projectId)) {
            throw ProjectHasNotesException()
        }
        projectRepository.delete(project)
        log.info(
            "프로젝트 삭제 완료: userId={}, workspaceId={}, projectId={}",
            userId,
            workspaceId,
            projectId,
        )
    }
}
