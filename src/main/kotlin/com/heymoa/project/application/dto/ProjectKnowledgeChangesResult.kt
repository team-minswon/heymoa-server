package com.heymoa.project.application.dto

/** [approvalVersion] 은 이 응답이 본 판입니다. 마지막 쪽까지 읽으면 다음 따라잡기의 `since` 가 됩니다. */
data class ProjectKnowledgeChangesResult(
    val approvalVersion: Long,
    val items: List<ProjectKnowledgeItem>,
    val endedItemIds: List<String>,
    val nextAfterId: String?,
)
