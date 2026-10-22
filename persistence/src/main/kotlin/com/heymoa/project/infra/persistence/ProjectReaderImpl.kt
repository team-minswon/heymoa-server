package com.heymoa.project.infra.persistence

import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.domain.ProjectView
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component

@Component
class ProjectReaderImpl(private val projectJpaRepository: ProjectJpaRepository) : ProjectReader {
    override fun findById(id: String): ProjectView? = projectJpaRepository.findByIdOrNull(id)?.view()

    override fun findByIdForUpdate(id: String): ProjectView? {
        val project = projectJpaRepository.findByIdOrNull(id) ?: return null
        return projectJpaRepository.findByIdAndWorkspaceIdForUpdate(id, project.workspaceId)?.view()
    }

    override fun findByIdForShare(id: String): ProjectView? = projectJpaRepository.findByIdForShare(id)?.view()

    private fun ProjectEntity.view() = ProjectView(
        id = requireNotNull(id) { "저장된 프로젝트 ID가 없습니다." },
        workspaceId = workspaceId,
        name = name,
        approvalVersion = approvalVersion,
    )
}
