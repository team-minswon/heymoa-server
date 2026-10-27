package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.project.domain.ProjectTaskRevision
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.Instant
import java.time.LocalDate

data class ProjectTaskRevisionResult(
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: ResolvedAssignee?,
    val due: LocalDate?,
    val approvalId: String?,
    val changedBy: String?,
    /** 사람·에이전트 채팅·외부 에이전트 가운데 누가 바꿨나. 회의 확정이 만든 판([approvalId] 가 있다)은 null 입니다. */
    val changeSource: ProjectTaskChangeSource?,
    val changedAt: Instant,
) {
    companion object {
        fun from(revision: ProjectTaskRevision, assignees: Map<Assignee, ResolvedAssignee>) = ProjectTaskRevisionResult(
            revision.revision,
            revision.content,
            revision.taskStatus,
            revision.assignee?.let(assignees::get),
            revision.due,
            revision.approvalId,
            revision.changedBy,
            revision.changeSource.takeIf { revision.approvalId == null },
            revision.createdAt,
        )
    }
}
