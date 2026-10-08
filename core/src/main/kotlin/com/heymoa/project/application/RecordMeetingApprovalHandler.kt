package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.Project
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 상위 확정 트랜잭션이 프로젝트·검토본을 잠근 뒤 부릅니다. 프로젝트 판을 올리고 확정 기록을 먼저 만들어 [write] 에
 * 그 ID 를 넘기고(관계·할 일 판·노드 종료가 이 행을 FK 로 가리킵니다), 검토본을 얼려 결과를 조립합니다.
 */
@Component
class RecordMeetingApprovalHandler(
    private val projects: ProjectRepository,
    private val approvals: MeetingApprovalRepository,
    private val reviews: MeetingReviewRepository,
    private val results: MeetingApprovalResultQueryDao,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(
        project: Project,
        review: MeetingReview,
        requestId: String,
        approvedBy: String,
        requestBody: String,
        write: (approvalId: String) -> Unit,
    ): MeetingApprovalResult {
        project.advanceApproval()
        projects.save(project)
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
        write(approval.id)
        review.approve(approval.id)
        // 아래 확정 결과 조회가 검토본의 확정·할 일 연결을 읽으므로 그 앞에 저장한다
        reviews.save(review)
        return requireNotNull(results.find(approval.id))
    }
}
