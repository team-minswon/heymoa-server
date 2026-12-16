package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectDecisionLink
import com.heymoa.project.application.dto.ProjectDecisionResult
import com.heymoa.project.application.dto.ProjectDecisionRevisionResult
import com.heymoa.project.application.dto.ProjectKnowledgeItem

interface ProjectDecisionQueryDao {
    fun describe(projectId: String, items: List<ProjectKnowledgeItem>): List<ProjectDecisionResult>

    fun supersededBy(projectId: String, decisionId: String): List<ProjectDecisionLink>

    fun revisions(decisionId: String): List<ProjectDecisionRevisionResult>
}
