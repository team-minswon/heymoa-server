package com.heymoa.project.infra.persistence

import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.domain.ProjectView
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component

@Component
class ProjectReaderImpl(private val projectJpaRepository: ProjectJpaRepository) : ProjectReader {
    override fun findById(id: String): ProjectView? = projectJpaRepository.findByIdOrNull(id)?.let {
        ProjectView(
            id = requireNotNull(it.id) { "저장된 프로젝트 ID가 없습니다." },
            workspaceId = it.workspaceId,
            name = it.name,
            approvalVersion = it.approvalVersion,
        )
    }
}
