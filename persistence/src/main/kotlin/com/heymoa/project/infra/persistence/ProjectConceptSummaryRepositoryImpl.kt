package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectConceptSummaryRepository
import com.heymoa.project.domain.ProjectConceptSummary
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

interface ProjectConceptSummaryJpaRepository : JpaRepository<ProjectConceptSummaryEntity, String>

@Repository
class ProjectConceptSummaryRepositoryImpl(private val jpa: ProjectConceptSummaryJpaRepository) :
    ProjectConceptSummaryRepository {
    override fun findByProjectId(projectId: String): ProjectConceptSummary? = jpa.findByIdOrNull(projectId)?.toDomain()

    /** id 는 프로젝트 ID 로 부르는 쪽이 정한다. 저장된 행이 있으면 읽어 바뀐 값을 반영하고 없으면 새 행이다. */
    override fun save(summary: ProjectConceptSummary): ProjectConceptSummary {
        val entity = jpa.findByIdOrNull(summary.projectId)?.also { it.reflect(summary) }
            ?: ProjectConceptSummaryEntity.from(summary)
        return jpa.save(entity).toDomain()
    }
}
