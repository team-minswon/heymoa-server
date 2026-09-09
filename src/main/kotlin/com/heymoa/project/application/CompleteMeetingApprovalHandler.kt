package com.heymoa.project.application

import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.MeetingApprovalResult
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.project.domain.Project
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 상위 승인 트랜잭션이 항목·근거·관계 적용을 마친 뒤 잠근 프로젝트와 검토본으로 호출합니다. */
@Component
class CompleteMeetingApprovalHandler(private val approvals: MeetingApprovalRepository) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(
        project: Project,
        review: MeetingReview,
        expectedApprovalVersion: Long,
        requestId: String,
        approvedBy: String,
        requestBody: String,
        items: List<MeetingApprovedItem>,
        relationIds: List<String>,
        evidenceIds: List<String>,
    ): MeetingApprovalResult {
        project.advanceApproval(expectedApprovalVersion)
        val result =
            MeetingApprovalResult(project.approvalVersion, items.toList(), relationIds.toList(), evidenceIds.toList())
        approvals.save(
            MeetingApproval.create(
                requestId,
                requireNotNull(project.id),
                review.noteId,
                approvedBy,
                requestBody,
                result,
            ),
        )
        review.approve(requestId)
        return result
    }
}
