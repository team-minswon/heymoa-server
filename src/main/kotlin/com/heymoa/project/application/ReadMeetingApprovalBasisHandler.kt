package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingReviewAccessHandler
import com.heymoa.analysis.application.ReadMeetingAnalysisSourceHandler
import com.heymoa.analysis.application.ReadMeetingReviewSnapshotHandler
import com.heymoa.project.application.dto.MeetingApprovalBasis
import com.heymoa.project.application.dto.MeetingApprovalBasisCommand
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.infra.ai.ProjectComparisonApprovalReader
import com.heymoa.project.infra.ai.ProjectComparisonRequestReader
import com.heymoa.project.infra.ai.ProjectComparisonRequestWriter
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class ReadMeetingApprovalBasisHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val meetingAccess: MeetingReviewAccessHandler,
    private val meetings: ReadMeetingAnalysisSourceHandler,
    private val reviews: ReadMeetingReviewSnapshotHandler,
    private val requests: ProjectAnalysisRequestRepository,
    private val knowledge: ReadProjectKnowledgeHandler,
    private val inputs: ProjectComparisonRequestReader,
    private val writer: ProjectComparisonRequestWriter,
    private val results: ProjectComparisonApprovalReader,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    operator fun invoke(command: MeetingApprovalBasisCommand): MeetingApprovalBasis {
        access.requireMember(command.workspaceId, command.requestedBy)
        val project = projects.findByIdAndWorkspaceIdForUpdate(command.projectId, command.workspaceId)
            ?: throw ProjectNotFoundException()
        if (project.descriptionRevision != command.descriptionRevision ||
            project.approvalVersion != command.approvalVersion
        ) {
            throw ProjectKnowledgeConflictException()
        }
        meetingAccess.lockNote(command.requestedBy, command.noteId)
        val source = meetings(command.requestedBy, command.noteId)
        if (source.projectId != command.projectId) throw ProjectKnowledgeConflictException()
        val review = reviews(command.noteId, command.reviewRevision, source)
        if (review.id != command.reviewId) throw ProjectKnowledgeConflictException()
        val request =
            requests.findByIdForUpdate(command.comparisonRequestId) ?: throw ProjectKnowledgeConflictException()
        if (request.purpose != ProjectAnalysisPurpose.COMPARISON || request.projectId != command.projectId ||
            request.noteId != command.noteId || request.reviewId != command.reviewId ||
            request.reviewRevision != command.reviewRevision ||
            request.descriptionRevision != command.descriptionRevision ||
            request.approvalVersion != command.approvalVersion || request.runId != command.comparisonRunId
        ) {
            throw ProjectKnowledgeConflictException()
        }
        val result = request.callbackBody?.let(results::read) ?: throw ProjectKnowledgeConflictException()
        if (result.runId != request.runId || result.inputVersion != request.inputVersion ||
            result.resultVersion != command.comparisonResultVersion
        ) {
            throw ProjectKnowledgeConflictException()
        }
        val snapshot = knowledge(command.requestedBy, command.workspaceId, command.projectId, command.approvalVersion)
        val currentBody = writer.write(request.id, snapshot, source, review)
        if (!inputs.sameInputs(request.requestBody, currentBody)) throw ProjectKnowledgeConflictException()
        return MeetingApprovalBasis(project, source, review, request)
    }
}
