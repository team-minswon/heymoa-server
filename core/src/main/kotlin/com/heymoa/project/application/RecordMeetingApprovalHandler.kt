package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewRepository
import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.Project
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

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
        reviews.save(review)
        return requireNotNull(results.find(approval.id))
    }
}
