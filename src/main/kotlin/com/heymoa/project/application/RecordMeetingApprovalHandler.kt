package com.heymoa.project.application

import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.project.domain.Project
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 상위 승인 트랜잭션이 프로젝트·검토본을 잠근 뒤 부릅니다. 승인 행을 먼저 만들어 [write] 에 그 ID 를 넘기고
 * (관계·근거·항목 판이 이 행을 FK 로 가리킵니다), 돌아온 대응을 적은 뒤 검토본을 얼려 결과를 조립합니다.
 */
@Component
class RecordMeetingApprovalHandler(
    private val approvals: MeetingApprovalRepository,
    private val results: MeetingApprovalResultQueryDao,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(
        project: Project,
        review: MeetingReview,
        expectedApprovalVersion: Long,
        requestId: String,
        approvedBy: String,
        requestBody: String,
        write: (approvalId: String) -> List<MeetingApprovedItem>,
    ): MeetingApprovalResult {
        project.advanceApproval(expectedApprovalVersion)
        val approval = approvals.save(
            MeetingApproval.create(
                requestId,
                requireNotNull(project.id),
                review.noteId,
                approvedBy,
                requestBody,
                project.approvalVersion,
            ),
        )
        approval.record(write(approval.id))
        review.approve(approval.id)
        return requireNotNull(results.find(approval.id))
    }
}
