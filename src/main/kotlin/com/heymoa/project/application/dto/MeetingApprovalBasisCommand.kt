package com.heymoa.project.application.dto

data class MeetingApprovalBasisCommand(
    val requestedBy: String,
    val workspaceId: String,
    val projectId: String,
    val noteId: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val reviewId: String,
    val reviewRevision: Long,
    val comparisonRequestId: String,
    val comparisonRunId: String,
    val comparisonResultVersion: String,
)
