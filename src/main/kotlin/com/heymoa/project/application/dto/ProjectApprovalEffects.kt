package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ReviewTextChange
import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus

data class ProjectApprovalEffects(
    val updates: List<ProjectApprovalUpdate>,
    val additions: List<ProjectApprovalAddition>,
)

data class ProjectApprovalSupport(val review: KnowledgeReference, val citations: List<String>)

data class ProjectApprovalUpdate(
    val target: KnowledgeReference,
    val support: List<ProjectApprovalSupport>,
    val content: String?,
    val current: Boolean?,
    val taskStatus: KnowledgeTaskStatus?,
    /** 부재는 미변경, value null 은 승인한 해제. 검토본 편집과 같은 값 객체다. */
    val assignee: ReviewTextChange?,
    val due: ReviewTextChange?,
)

data class ProjectApprovalAddition(val source: ProjectApprovalSupport, val assigneeText: String?, val dueText: String?)
