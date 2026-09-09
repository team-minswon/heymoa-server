package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewAccessHandler
import com.heymoa.project.application.dto.MeetingApprovalBasisCommand
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.MeetingApprovalResult
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class ReadMeetingApprovalReplayHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val meetingAccess: MeetingReviewAccessHandler,
    private val approvals: MeetingApprovalRepository,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(
        command: MeetingApprovalBasisCommand,
        requestId: String,
        requestBody: String,
    ): MeetingApprovalResult? {
        access.requireMember(command.workspaceId, command.requestedBy)
        projects.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        meetingAccess.lockNote(command.requestedBy, command.noteId)
        val existing = approvals.findByNoteId(command.noteId) ?: approvals.findById(requestId) ?: return null
        return existing.replay(requestId, command.projectId, command.noteId, command.requestedBy, requestBody)
    }
}
