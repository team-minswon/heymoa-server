package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.project.domain.Project

data class MeetingApprovalBasis(
    val project: Project,
    val review: MeetingReviewSnapshot,
    val relations: MeetingRelationsResult,
)
