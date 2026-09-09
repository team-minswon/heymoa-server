package com.heymoa.project.application.dto

data class CaptureProjectComparisonCommand(
    val requestedBy: String,
    val workspaceId: String,
    val projectId: String,
    val requestId: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val noteId: String,
    val reviewId: String,
    val reviewRevision: Long,
)
