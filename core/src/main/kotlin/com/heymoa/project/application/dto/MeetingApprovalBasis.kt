package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.project.domain.Project

/** 같은 확정 트랜잭션에서 잠근 프로젝트·검토본과, 최신 분석 요청의 성공한 회의 안 관계 결과입니다. */
data class MeetingApprovalBasis(
    val project: Project,
    val review: MeetingReviewSnapshot,
    val relations: MeetingRelationsResult,
)
