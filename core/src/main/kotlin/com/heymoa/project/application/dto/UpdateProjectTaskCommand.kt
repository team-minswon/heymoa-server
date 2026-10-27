package com.heymoa.project.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

data class UpdateProjectTaskCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val taskId: String,
    val expectedRevision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: Assignee?,
    val due: LocalDate?,
    val changeSource: ProjectTaskChangeSource = ProjectTaskChangeSource.MEMBER,
    /** 외부 에이전트([ProjectTaskChangeSource.EXTERNAL_AGENT])가 바꿀 때만 그 위임의 id 입니다. */
    val delegationId: String? = null,
)
