package com.heymoa.project.application.dto

import com.heymoa.project.domain.MeetingApprovedItem

data class MeetingApprovalResult(
    val approvalVersion: Long,
    val items: List<MeetingApprovedItem>,
    val relationIds: List<String>,
    val evidenceIds: List<String>,
)
