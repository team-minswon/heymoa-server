package com.heymoa.project.domain

data class MeetingApprovalResult(
    val approvalVersion: Long,
    val items: List<MeetingApprovedItem>,
    val relationIds: List<String>,
    val evidenceIds: List<String>,
)

data class MeetingApprovedItem(val review: KnowledgeReference, val approved: KnowledgeReference)
