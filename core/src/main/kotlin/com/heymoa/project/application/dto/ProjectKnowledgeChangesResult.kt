package com.heymoa.project.application.dto

data class ProjectKnowledgeChangesResult(
    val approvalVersion: Long,
    val items: List<ProjectKnowledgeItem>,
    val endedItemIds: List<String>,
    val nextAfterId: String?,
)
