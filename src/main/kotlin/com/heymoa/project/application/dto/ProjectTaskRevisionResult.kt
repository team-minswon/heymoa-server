package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeTaskStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class ProjectTaskRevisionResult @QueryProjection constructor(
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assigneeText: String?,
    val dueText: String?,
    val ended: Boolean,
    val approvalId: String?,
    val changedBy: String?,
    val changedAt: Instant,
)
