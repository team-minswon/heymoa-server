package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTermResult
import com.heymoa.project.application.dto.ProjectTermsResult
import com.heymoa.project.domain.ProjectTerm
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceTermRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectTermsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
    private val projectTermRepository: ProjectTermRepository,
    private val workspaceTermRepository: WorkspaceTermRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, projectId: String): ProjectTermsResult {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        projectRepository.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        val workspaceKeys = workspaceTermRepository.findAllByWorkspaceId(workspaceId).map { it.key }.toSet()
        val terms = projectTermRepository.findAllByProjectId(projectId)
            .map { ProjectTermResult.from(it, inWorkspace = it.key in workspaceKeys) }
        return ProjectTermsResult(terms, ProjectTerm.MAX_COUNT)
    }
}
