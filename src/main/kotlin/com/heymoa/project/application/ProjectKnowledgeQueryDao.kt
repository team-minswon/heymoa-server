package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeSnapshot

interface ProjectKnowledgeQueryDao {
    fun items(projectId: String): List<ProjectKnowledgeSnapshot.Item>
    fun relations(projectId: String): List<ProjectKnowledgeSnapshot.Relation>
    fun evidence(projectId: String): List<ProjectKnowledgeSnapshot.Evidence>
}
