package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectSummaryStatementRepository
import com.heymoa.project.domain.ProjectSummaryContent
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface ProjectSummaryStatementJpaRepository : JpaRepository<ProjectSummaryStatementEntity, String> {
    fun findAllByRequestIdOrderByIdAsc(requestId: String): List<ProjectSummaryStatementEntity>
}

@Repository
class ProjectSummaryStatementRepositoryImpl(private val jpa: ProjectSummaryStatementJpaRepository) :
    ProjectSummaryStatementRepository {
    override fun saveAll(requestId: String, statements: List<ProjectSummaryContent.Statement>) {
        jpa.saveAll(statements.map { ProjectSummaryStatementEntity.from(requestId, it) })
    }
}
