package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectSummaryStatementRepository
import com.heymoa.project.domain.ProjectSummaryStatement
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface ProjectSummaryStatementJpaRepository : JpaRepository<ProjectSummaryStatement, String> {
    fun findAllByRequestIdOrderByIdAsc(requestId: String): List<ProjectSummaryStatement>
}

@Repository
class ProjectSummaryStatementRepositoryImpl(private val jpa: ProjectSummaryStatementJpaRepository) :
    ProjectSummaryStatementRepository {
    override fun saveAll(statements: List<ProjectSummaryStatement>): List<ProjectSummaryStatement> =
        jpa.saveAll(statements)
}
