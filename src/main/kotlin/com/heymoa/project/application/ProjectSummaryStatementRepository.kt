package com.heymoa.project.application

import com.heymoa.project.domain.ProjectSummaryStatement

interface ProjectSummaryStatementRepository {
    fun saveAll(statements: List<ProjectSummaryStatement>): List<ProjectSummaryStatement>
}
