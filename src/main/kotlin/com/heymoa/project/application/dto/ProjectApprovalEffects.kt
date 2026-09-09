package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus

data class ProjectApprovalEffects(
    val updates: List<ProjectApprovalUpdate>,
    val additions: List<ProjectApprovalAddition>,
)

data class ProjectApprovalSupport(val review: KnowledgeReference, val citations: List<String>)

/** 객체 부재는 미변경이며 value null은 승인한 해제입니다. */
data class ProjectApprovalTextChange(val value: String?)

data class ProjectApprovalUpdate(
    val target: KnowledgeReference,
    val support: List<ProjectApprovalSupport>,
    val content: String?,
    val current: Boolean?,
    val taskStatus: KnowledgeTaskStatus?,
    val assignee: ProjectApprovalTextChange?,
    val due: ProjectApprovalTextChange?,
)

data class ProjectApprovalAddition(val source: ProjectApprovalSupport, val assigneeText: String?, val dueText: String?)
