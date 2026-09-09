package com.heymoa.project.application

import com.heymoa.analysis.domain.MeetingReview
import com.heymoa.project.application.dto.MeetingApprovalResult
import com.heymoa.project.domain.MeetingApproval
import com.heymoa.project.domain.MeetingApprovedItem
import com.heymoa.project.domain.Project
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class RecordMeetingApprovalHandler(
    private val approvals: MeetingApprovalRepository,
    private val results: MeetingApprovalResultQueryDao,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun open(
        project: Project,
        expectedApprovalVersion: Long,
        requestId: String,
        noteId: String,
        approvedBy: String,
        requestBody: String,
    ): MeetingApproval {
        project.advanceApproval(expectedApprovalVersion)
        return approvals.save(
            MeetingApproval.create(
                requestId,
                requireNotNull(project.id),
                noteId,
                approvedBy,
                requestBody,
                project.approvalVersion,
            ),
        )
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun close(
        approval: MeetingApproval,
        review: MeetingReview,
        items: List<MeetingApprovedItem>,
    ): MeetingApprovalResult {
        approval.record(items)
        review.approve(approval.id)
        return requireNotNull(results.find(approval.id))
    }
}
