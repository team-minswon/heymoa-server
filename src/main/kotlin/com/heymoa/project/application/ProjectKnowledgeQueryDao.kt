package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelation

interface ProjectKnowledgeQueryDao {
    fun items(projectId: String): List<ProjectKnowledgeItem>
    fun relations(projectId: String): List<ProjectKnowledgeRelation>
    fun evidence(projectId: String): List<ProjectKnowledgeEvidence>
}
