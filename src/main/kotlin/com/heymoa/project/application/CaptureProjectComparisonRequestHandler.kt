package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewAccessHandler
import com.heymoa.analysis.application.ReadMeetingAnalysisSourceHandler
import com.heymoa.analysis.application.ReadMeetingReviewSnapshotHandler
import com.heymoa.project.application.dto.CaptureProjectComparisonCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
import com.heymoa.project.infra.ProjectAnalysisLifecycleLog
import com.heymoa.project.infra.ai.ProjectComparisonRequestWriter
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class CaptureProjectComparisonRequestHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val requests: ProjectAnalysisRequestRepository,
    private val meetingAccess: MeetingReviewAccessHandler,
    private val meetings: ReadMeetingAnalysisSourceHandler,
    private val reviews: ReadMeetingReviewSnapshotHandler,
    private val knowledge: ReadProjectKnowledgeHandler,
    private val writer: ProjectComparisonRequestWriter,
    private val lifecycle: ProjectAnalysisLifecycleLog,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(command: CaptureProjectComparisonCommand): String {
        access.requireMember(command.workspaceId, command.requestedBy)
        val project = projects.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        meetingAccess.lockNote(command.requestedBy, command.noteId)
        requests.findById(command.requestId)?.let {
            if (it.purpose != ProjectAnalysisPurpose.COMPARISON || it.projectId != command.projectId ||
                it.requestedBy != command.requestedBy || it.noteId != command.noteId ||
                it.reviewId != command.reviewId ||
                it.reviewRevision != command.reviewRevision ||
                it.descriptionRevision != command.descriptionRevision ||
                it.approvalVersion != command.approvalVersion
            ) {
                throw ProjectKnowledgeConflictException()
            }
            return it.requestBody
        }
        if (project.descriptionRevision != command.descriptionRevision ||
            project.approvalVersion != command.approvalVersion
        ) {
            throw ProjectKnowledgeConflictException()
        }
        val source = meetings(command.requestedBy, command.noteId)
        if (source.projectId != command.projectId) throw ProjectKnowledgeConflictException()
        val review = reviews(command.noteId, command.reviewRevision, source)
        if (review.id != command.reviewId) throw ProjectKnowledgeConflictException()
        val snapshot = knowledge(command.requestedBy, command.workspaceId, command.projectId, command.approvalVersion)
        val body = writer.write(command.requestId, snapshot, source, review)
        requests.save(
            ProjectAnalysisRequest.create(
                command.requestId, command.projectId, command.requestedBy,
                ProjectAnalysisPurpose.COMPARISON, command.descriptionRevision, command.approvalVersion, body,
                command.noteId, command.reviewId, command.reviewRevision,
            ),
        )
        lifecycle.captured(command.requestId, command.projectId, ProjectAnalysisPurpose.COMPARISON)
        return body
    }
}
