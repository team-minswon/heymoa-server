package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectKnowledgeChangesResult

/** [hasMore] 면 [nextCursor] 로 다음 쪽을 읽습니다. 마지막 쪽의 [approvalVersion] 이 다음 따라잡기의 `since` 입니다. */
data class ProjectKnowledgeChangesResponse(
    val approvalVersion: Long,
    val items: List<ProjectKnowledgeItemResponse>,
    val endedItemIds: List<String>,
    val hasMore: Boolean,
    val nextCursor: String?,
) {
    companion object {
        fun from(result: ProjectKnowledgeChangesResult) = ProjectKnowledgeChangesResponse(
            result.approvalVersion,
            result.items.map(ProjectKnowledgeItemResponse::from),
            result.endedItemIds,
            result.nextAfterId != null,
            result.nextAfterId?.let { ProjectKnowledgeChangeCursorCodec.encode(result.approvalVersion, it) },
        )
    }
}
