package com.heymoa.project.application.dto

data class MeetingApprovalRelation(
    val source: MeetingApprovalReference,
    val target: MeetingApprovalReference,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String,
    val conditions: String?,
    val citations: List<String>,
    val approvedEvidence: List<String>,
)
