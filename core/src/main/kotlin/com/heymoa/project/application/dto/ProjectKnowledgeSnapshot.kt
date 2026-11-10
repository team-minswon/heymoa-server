package com.heymoa.project.application.dto

data class ProjectKnowledgeSnapshot(
    val projectId: String,
    val description: String?,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val items: List<ProjectKnowledgeItem>,
    val relations: List<ProjectKnowledgeRelation>,
    val evidence: List<ProjectKnowledgeEvidence>,
)
