package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component

@Component
class ReadProjectKnowledgeHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val dao: ProjectKnowledgeQueryDao,
) {
    /**
     * 접근을 확인하고 승인 판을 고정한다. **전체를 읽지 않는 조회가 이것만 부른다** — 목록·상세·관계
     * 확장은 읽을 범위를 DB 에 걸므로 프로젝트 전체를 메모리에 올릴 이유가 없다.
     */
    fun requireProject(
        userId: String,
        workspaceId: String,
        projectId: String,
        approvalVersion: Long? = null,
    ): Project {
        access.requireMember(workspaceId, userId)
        val project = projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
        if (approvalVersion != null && project.approvalVersion != approvalVersion) {
            throw ProjectKnowledgeConflictException()
        }
        return project
    }

    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        approvalVersion: Long? = null,
    ): ProjectKnowledgeSnapshot {
        val project = requireProject(userId, workspaceId, projectId, approvalVersion)
        return ProjectKnowledgeSnapshot(
            projectId,
            project.description,
            project.descriptionRevision,
            project.approvalVersion,
            dao.items(projectId),
            dao.relations(projectId),
            dao.evidence(projectId),
        )
    }
}
