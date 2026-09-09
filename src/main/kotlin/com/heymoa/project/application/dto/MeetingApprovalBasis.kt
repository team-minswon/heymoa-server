package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.project.domain.Project
import com.heymoa.project.domain.ProjectAnalysisRequest

/** 같은 승인 트랜잭션에서 잠근 원본입니다. 검토 완료나 승인 적용을 뜻하지 않습니다. */
data class MeetingApprovalBasis(
    val project: Project,
    val source: MeetingAnalysisSource,
    val review: MeetingReviewSnapshot,
    val comparison: ProjectAnalysisRequest,
)
